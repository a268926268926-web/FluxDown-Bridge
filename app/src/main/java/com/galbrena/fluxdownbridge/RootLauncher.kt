package com.galbrena.fluxdownbridge

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

private val FAILURE_MARKERS = listOf(
    "Permission denied",
    "not allowed",
    "does not exist",
    "Error:",
    "Exception",
)
private const val READ_BUFFER_BYTES = 4096
private const val CLEANUP_WAIT_MILLIS = 200L

internal object RootLauncher {
    private val gate = LaunchGate()
    const val PACKAGE = "com.fluxdown.app"
    const val ACTIVITY_CLASS = "$PACKAGE.ExternalDownloadActivity"
    internal const val MAX_OUTPUT_BYTES = 64 * 1024
    private const val ACTIVITY = "$PACKAGE/$ACTIVITY_CLASS"

    fun testRoot(): Result {
        val result = run(listOf("su", "-c", "id -u"), timeoutSeconds = 20)
        return if (result.ok() && result.output.trim() != "0") Result(1, "not root") else result
    }

    fun openFluxDown(protocolUrl: String): Result = gate.launch { wait ->
        val safeUrl = protocolUrl.replace("'", "%27")
        val options = if (wait) "-W " else ""
        val command = "am start ${options}--user current " +
            "-a android.intent.action.VIEW " +
            "-n $ACTIVITY " +
            "-d '$safeUrl'"
        run(listOf("su", "-c", command), timeoutSeconds = 20)
    }

    // All entry points share one fair, interruptible gate. Android's launch
    // state is a pacing hint, not an acknowledgement from FluxDown.
    internal class LaunchGate(
        private val now: () -> Long = System::nanoTime,
        private val sleep: (Long) -> Unit = TimeUnit.NANOSECONDS::sleep,
    ) {
        private val lock = ReentrantLock(true)
        private val coldGap = TimeUnit.SECONDS.toNanos(3)
        private val normalGap = TimeUnit.MILLISECONDS.toNanos(250)
        private var lastSuccess: Long? = null
        private var gap = normalGap

        fun launch(start: (Boolean) -> Result): Result {
            try {
                lock.lockInterruptibly()
                try {
                    val elapsed = lastSuccess?.let { now() - it }
                    if (elapsed != null && elapsed < gap) sleep(gap - elapsed)
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val wait = elapsed == null || elapsed >= coldGap
                    val result = start(wait)
                    val isTimeout = if (result.streamParsed) result.statusTimeout
                        else result.statusTimeout || result.output.lineSequence().any { it == "Status: timeout" }
                    if (wait && isTimeout) {
                        return Result(124, "activity start timed out", statusTimeout = true, streamParsed = result.streamParsed)
                    }
                    if (result.ok()) {
                        lastSuccess = now()
                        // A cold sheet can still be composing after the first frame.
                        val isCold = if (result.streamParsed) result.launchStateCold
                            else result.launchStateCold || result.output.lineSequence().any { it == "LaunchState: COLD" }
                        gap = if (isCold) coldGap else normalGap
                    }
                    return result
                } finally {
                    lock.unlock()
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return Result(-1, "interrupted")
            }
        }
    }

    internal fun run(command: List<String>, timeoutSeconds: Int): Result {
        val readFailure = AtomicReference<Exception?>()
        var process: Process? = null
        var input: InputStream? = null
        var reader: Thread? = null
        return try {
            val started = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            process = started
            val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds.toLong())
            val stream = started.inputStream
            input = stream
            val drain = OutputDrain()
            val drainThread = Thread({
                try {
                    stream.use { drain.consume(it) }
                } catch (error: Exception) {
                    readFailure.compareAndSet(null, error)
                    started.destroyForcibly()
                }
            }, "RootLauncher-output").apply { isDaemon = true }
            reader = drainThread
            drainThread.start()

            if (!waitForProcess(started, deadlineNanos) || !waitForReader(drainThread, deadlineNanos)) {
                terminate(started, stream, drainThread)
                return Result(124, "root request timed out")
            }
            readFailure.get()?.let { error ->
                return Result(-1, "${error.javaClass.simpleName}: ${error.message}")
            }
            val output = drain.text().trim()
            val code = started.exitValue()
            Result(
                code = code,
                output = if (code == 0 && output.isEmpty()) "OK" else output,
                failureMarkerFound = drain.hasFailureMarker,
                statusTimeout = drain.hasStatusTimeout,
                launchStateCold = drain.hasLaunchStateCold,
                streamParsed = true,
            )
        } catch (error: Exception) {
            val interrupted = error is InterruptedException
            try {
                terminate(process, input, reader)
            } finally {
                if (interrupted) Thread.currentThread().interrupt()
            }
            Result(-1, "${error.javaClass.simpleName}: ${error.message}")
        }
    }

    private fun waitForProcess(process: Process, deadlineNanos: Long): Boolean {
        if (!process.isAlive) return true
        val remaining = deadlineNanos - System.nanoTime()
        if (remaining <= 0L) return false
        return process.waitFor(remaining, TimeUnit.NANOSECONDS)
    }

    internal fun waitForReader(reader: Thread, deadlineNanos: Long): Boolean {
        while (reader.isAlive) {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0L) return false
            TimeUnit.NANOSECONDS.timedJoin(reader, remaining)
        }
        return true
    }

    private fun terminate(process: Process?, input: InputStream?, reader: Thread?) {
        process?.destroyForcibly()
        try {
            input?.close()
        } catch (_: IOException) {
        }
        reader?.interrupt()
        try {
            process?.waitFor(CLEANUP_WAIT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (reader != null && reader !== Thread.currentThread()) {
            try {
                reader.join(CLEANUP_WAIT_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    data class Result(
        val code: Int,
        val output: String,
        val failureMarkerFound: Boolean = false,
        val statusTimeout: Boolean = false,
        val launchStateCold: Boolean = false,
        val streamParsed: Boolean = false,
    ) {
        fun ok(): Boolean = code == 0 && !failureMarkerFound && !statusTimeout && FAILURE_MARKERS.none { output.contains(it) }
    }
}

private class OutputDrain {
    private val output = ByteArrayOutputStream()
    private val lineBytes = ByteArray(MAX_STATUS_LINE_BYTES)
    private var lineLength = 0
    private var lineOverflow = false
    var hasFailureMarker = false
        private set
    var hasStatusTimeout = false
        private set
    var hasLaunchStateCold = false
        private set

    fun consume(input: InputStream) {
        // Preserve exactly enough overlap for a marker split across arbitrary short reads.
        val bytes = ByteArray(READ_BUFFER_BYTES + OVERLAP)
        var retained = 0
        while (true) {
            val count = input.read(bytes, retained, READ_BUFFER_BYTES)
            if (count < 0) {
                finishLine()
                return
            }
            val remaining = RootLauncher.MAX_OUTPUT_BYTES - output.size()
            if (remaining > 0) output.write(bytes, retained, minOf(count, remaining))
            scanLines(bytes, retained, count)
            val end = retained + count
            if (!hasFailureMarker) {
                hasFailureMarker = MARKERS.any { marker ->
                    positions@ for (start in 0..end - marker.size) {
                        for (i in marker.indices) if (bytes[start + i] != marker[i]) continue@positions
                        return@any true
                    }
                    false
                }
            }
            retained = minOf(OVERLAP, end)
            bytes.copyInto(bytes, 0, end - retained, end)
        }
    }

    private fun scanLines(bytes: ByteArray, offset: Int, count: Int) {
        if (hasStatusTimeout && hasLaunchStateCold) return
        for (index in offset until offset + count) {
            val value = bytes[index]
            if (value == '\n'.code.toByte()) {
                finishLine()
                if (hasStatusTimeout && hasLaunchStateCold) return
            } else if (!lineOverflow) {
                if (lineLength < lineBytes.size) lineBytes[lineLength++] = value
                else lineOverflow = true
            }
        }
    }

    private fun finishLine() {
        if (!lineOverflow && lineLength > 0) {
            val effectiveLength = if (lineBytes[lineLength - 1] == '\r'.code.toByte()) lineLength - 1 else lineLength
            if (effectiveLength == STATUS_TIMEOUT_LINE.size && matches(STATUS_TIMEOUT_LINE, effectiveLength)) {
                hasStatusTimeout = true
            } else if (effectiveLength == LAUNCH_STATE_COLD_LINE.size && matches(LAUNCH_STATE_COLD_LINE, effectiveLength)) {
                hasLaunchStateCold = true
            }
        }
        lineLength = 0
        lineOverflow = false
    }

    private fun matches(target: ByteArray, length: Int): Boolean {
        for (i in 0 until length) if (lineBytes[i] != target[i]) return false
        return true
    }

    fun text(): String = output.toString(StandardCharsets.UTF_8.name())

    private companion object {
        val MARKERS = FAILURE_MARKERS.map { it.toByteArray(StandardCharsets.US_ASCII) }
        val OVERLAP = MARKERS.maxOf { it.size } - 1
        val STATUS_TIMEOUT_LINE = "Status: timeout".toByteArray(StandardCharsets.US_ASCII)
        val LAUNCH_STATE_COLD_LINE = "LaunchState: COLD".toByteArray(StandardCharsets.US_ASCII)
        const val MAX_STATUS_LINE_BYTES = 32
    }
}
