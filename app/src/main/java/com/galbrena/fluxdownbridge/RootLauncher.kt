package com.galbrena.fluxdownbridge

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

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
    private val LOCK = Any()
    const val PACKAGE = "com.fluxdown.app"
    const val ACTIVITY_CLASS = "$PACKAGE.ExternalDownloadActivity"
    internal const val MAX_OUTPUT_BYTES = 64 * 1024
    private const val ACTIVITY = "$PACKAGE/$ACTIVITY_CLASS"

    fun testRoot(): Result {
        val result = run(listOf("su", "-c", "id -u"), timeoutSeconds = 20)
        return if (result.ok() && result.output.trim() != "0") Result(1, "not root") else result
    }

    fun openFluxDown(protocolUrl: String): Result {
        val safeUrl = protocolUrl.replace("'", "%27")
        val command = "am start --user current " +
            "-a android.intent.action.VIEW " +
            "-n $ACTIVITY " +
            "-d '$safeUrl'"
        return synchronized(LOCK) {
            // A stopped worker can have spent the entire cancellation waiting for LOCK.
            if (Thread.currentThread().isInterrupted) Result(-1, "interrupted")
            else run(listOf("su", "-c", command), timeoutSeconds = 20)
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
    ) {
        fun ok(): Boolean = code == 0 && !failureMarkerFound && FAILURE_MARKERS.none { output.contains(it) }
    }
}

private class OutputDrain {
    private val output = ByteArrayOutputStream()
    var hasFailureMarker = false
        private set

    fun consume(input: InputStream) {
        // Preserve exactly enough overlap for a marker split across arbitrary short reads.
        val bytes = ByteArray(READ_BUFFER_BYTES + OVERLAP)
        var retained = 0
        while (true) {
            val count = input.read(bytes, retained, READ_BUFFER_BYTES)
            if (count < 0) return
            val remaining = RootLauncher.MAX_OUTPUT_BYTES - output.size()
            if (remaining > 0) output.write(bytes, retained, minOf(count, remaining))
            if (hasFailureMarker) continue
            val end = retained + count
            hasFailureMarker = MARKERS.any { marker ->
                positions@ for (start in 0..end - marker.size) {
                    for (i in marker.indices) if (bytes[start + i] != marker[i]) continue@positions
                    return@any true
                }
                false
            }
            retained = minOf(OVERLAP, end)
            bytes.copyInto(bytes, 0, end - retained, end)
        }
    }

    fun text(): String = output.toString(StandardCharsets.UTF_8.name())

    private companion object {
        val MARKERS = FAILURE_MARKERS.map { it.toByteArray(StandardCharsets.US_ASCII) }
        val OVERLAP = MARKERS.maxOf { it.size } - 1
    }
}
