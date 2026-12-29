package com.galbrena.fluxdownbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val STREAM_CHUNK_BYTES = 4096
private val EXPECTED_FAILURE_MARKERS = listOf(
    "Permission denied",
    "not allowed",
    "does not exist",
    "Error:",
    "Exception",
)

class RootLauncherPropertyTest {
    @Test
    fun coldStartProtectsOnlyTheNextLaunchAndAnAmTimeoutIsNotSuccess() {
        var now = 0L
        val gate = RootLauncher.LaunchGate({ now }, { now += it })
        val attempts = mutableListOf<Pair<Long, Boolean>>()
        fun launch(output: String) = gate.launch { wait ->
            attempts.add(TimeUnit.NANOSECONDS.toMillis(now) to wait)
            RootLauncher.Result(0, output)
        }
        assertTrue(launch("Status: ok\nLaunchState: COLD\nComplete").ok())
        now += TimeUnit.MILLISECONDS.toNanos(100)
        assertTrue(launch("OK").ok())
        assertTrue(launch("OK").ok())
        now += TimeUnit.SECONDS.toNanos(8)
        assertTrue(launch("Status: ok\nLaunchState: WARM").ok())
        assertTrue(launch("OK").ok())
        assertEquals(listOf(0L to true, 3000L to false, 3250L to false, 11250L to true, 11500L to false), attempts)
        now += TimeUnit.SECONDS.toNanos(8)
        val timeout = launch("Status: timeout\nWaitTime: 10000\nComplete")
        assertFalse(timeout.ok())
        assertEquals(124, timeout.code)
        assertEquals(6, attempts.size)
    }

    @Test
    fun cancellationDuringColdGapSkipsTheCommandAndReleasesTheGate() {
        val sleeping = CountDownLatch(1)
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        var now = 0L
        val gate = RootLauncher.LaunchGate({ now }) {
            sleeping.countDown()
            CountDownLatch(1).await(5, TimeUnit.SECONDS)
        }
        fun launch() = gate.launch {
            attempts.incrementAndGet()
            RootLauncher.Result(0, "LaunchState: COLD")
        }
        assertTrue(launch().ok())
        val cancelled = thread(isDaemon = true) { launch() }
        try {
            assertTrue(sleeping.await(2, TimeUnit.SECONDS))
        } finally {
            cancelled.interrupt()
            cancelled.join(2_000)
        }
        assertFalse(cancelled.isAlive)
        assertEquals(1, attempts.get())
        now = TimeUnit.SECONDS.toNanos(8)
        assertTrue(launch().ok())
        assertEquals(2, attempts.get())
    }

    @Test
    fun outputLargerThanPipeCapacityIsDrainedConcurrentlyAndBounded() {
        val emittedBytes = 2048 * 1024
        val result = runFixture("flood", emittedBytes.toString(), timeoutSeconds = 5)

        assertEquals("fixture failed: ${result.output.take(160)}", 0, result.code)
        assertTrue("valid large output must remain successful", result.ok())
        assertTrue("retained output must be bounded", result.output.length <= RootLauncher.MAX_OUTPUT_BYTES)
        assertTrue("retained output must not be empty", result.output.isNotEmpty())
        assertTrue("retained output must be emitted filler", result.output.all { it == 'a' })
    }

    @Test
    fun detectsEveryFailureMarkerBeyondRetainedOutputAndAcrossChunks() {
        val boundary = (RootLauncher.MAX_OUTPUT_BYTES / STREAM_CHUNK_BYTES + 1) * STREAM_CHUNK_BYTES
        for (marker in EXPECTED_FAILURE_MARKERS) {
            val split = marker.length / 2
            val filler = boundary - split
            val result = runFixture(
                "late-marker",
                filler.toString(),
                marker,
                split.toString(),
                timeoutSeconds = 5,
            )

            assertEquals("marker '$marker' altered the exit code: ${result.output.take(160)}", 0, result.code)
            assertFalse("marker '$marker' must not fit in the retained excerpt", result.output.contains(marker))
            assertTrue("retained output must stay bounded", result.output.length <= RootLauncher.MAX_OUTPUT_BYTES)
            assertFalse("late or split marker '$marker' must fail classification", result.ok())
        }
    }

    @Test
    fun detectsLateTimeoutAndColdStateBeyondRetainedOutputAcrossChunks() {
        val boundary = (RootLauncher.MAX_OUTPUT_BYTES / STREAM_CHUNK_BYTES + 1) * STREAM_CHUNK_BYTES
        val timeoutMarker = "Status: timeout"
        val timeoutSplit = timeoutMarker.length / 2
        val timeoutResult = runFixture(
            "late-line",
            boundary.toString(),
            timeoutMarker,
            timeoutSplit.toString(),
            timeoutSeconds = 5,
        )
        assertEquals(0, timeoutResult.code)
        assertFalse("marker must lie past retained output", timeoutResult.output.contains(timeoutMarker))
        assertTrue("late split timeout line must be flagged", timeoutResult.statusTimeout)
        assertFalse("late timeout line must make ok() false", timeoutResult.ok())

        var now = 0L
        val gate = RootLauncher.LaunchGate({ now }, { now += it })
        val gatedTimeout = gate.launch { timeoutResult }
        assertEquals(124, gatedTimeout.code)
        assertFalse(gatedTimeout.ok())

        val coldMarker = "LaunchState: COLD"
        val coldSplit = coldMarker.length / 2
        val coldResult = runFixture(
            "late-line",
            boundary.toString(),
            coldMarker,
            coldSplit.toString(),
            timeoutSeconds = 5,
        )
        assertEquals(0, coldResult.code)
        assertFalse("cold marker must lie past retained output", coldResult.output.contains(coldMarker))
        assertTrue("late split cold line must be flagged", coldResult.launchStateCold)
        assertTrue(coldResult.ok())

        now = 0L
        val coldGate = RootLauncher.LaunchGate({ now }, { now += it })
        assertTrue(coldGate.launch { coldResult }.ok())
        var nextAtMillis = -1L
        assertTrue(
            coldGate.launch {
                nextAtMillis = TimeUnit.NANOSECONDS.toMillis(now)
                RootLauncher.Result(0, "OK")
            }.ok(),
        )
        assertEquals(3_000L, nextAtMillis)

        // Subprocess EOF without trailing newline must still finalize status lines.
        val eofTimeout = runFixture("late-line-no-eof-nl", boundary.toString(), timeoutMarker, timeoutSplit.toString(), timeoutSeconds = 5)
        assertEquals(0, eofTimeout.code)
        assertTrue(eofTimeout.statusTimeout)
        assertFalse(eofTimeout.ok())
    }

    @Test
    fun preservesExitCodeAndOutputFormattingForSmallOutputs() {
        val failed = runFixture("exit", "7", "  launch failed  ", timeoutSeconds = 5)
        assertEquals(7, failed.code)
        assertEquals("launch failed", failed.output)
        assertFalse(failed.ok())

        val emptySuccess = runFixture("exit", "0", "", timeoutSeconds = 5)
        assertEquals(0, emptySuccess.code)
        assertEquals("OK", emptySuccess.output)
        assertTrue(emptySuccess.ok())
    }

    @Test
    fun readerWaitHonorsDeadlineAfterChildProcessHasExited() {
        val process = ProcessBuilder(
            javaExecutable(),
            "-cp",
            classPath,
            RootLauncherSubprocessFixture::class.java.name,
            "exit",
            "0",
            "",
        ).start()
        assertTrue("child process did not exit", process.waitFor(5, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())

        val readerStarted = CountDownLatch(1)
        val releaseReader = CountDownLatch(1)
        val reader = thread(name = "root-launcher-reader-deadline-test") {
            readerStarted.countDown()
            try {
                releaseReader.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        try {
            assertTrue("reader thread did not start", readerStarted.await(2, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100)
            assertFalse("open reader must time out after the child has exited", RootLauncher.waitForReader(reader, deadline))
        } finally {
            releaseReader.countDown()
            reader.interrupt()
            reader.join(2_000)
        }
        assertFalse("reader thread was not released", reader.isAlive)
    }

    @Test
    fun timeoutCoversProcessAndReaderWithinOneBudget() {
        val startedNanos = System.nanoTime()
        val result = runFixture("sleep", "10000", timeoutSeconds = 1)
        val elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos)

        assertEquals(124, result.code)
        assertEquals("root request timed out", result.output)
        assertFalse(result.ok())
        assertTrue("timeout exceeded the budget: ${elapsedMillis}ms", elapsedMillis < 7_000)
    }

    @Test
    fun interruptionStopsWaitingAndRestoresInterruptStatus() {
        val entered = CountDownLatch(1)
        var result: RootLauncher.Result? = null
        var interruptedAfterReturn = false
        val worker = thread(name = "root-launcher-interrupt-test") {
            entered.countDown()
            result = runFixture("sleep", "10000", timeoutSeconds = 3)
            interruptedAfterReturn = Thread.currentThread().isInterrupted
        }

        assertTrue("worker did not start", entered.await(5, TimeUnit.SECONDS))
        Thread.sleep(200)
        worker.interrupt()
        worker.join(6_000)

        assertFalse("interrupted launch must return promptly", worker.isAlive)
        val actual = requireNotNull(result) { "launcher returned no result after interruption" }
        assertEquals(-1, actual.code)
        assertTrue(actual.output, actual.output.startsWith("InterruptedException"))
        assertTrue("interrupt flag must be restored", interruptedAfterReturn)
    }

    private fun runFixture(vararg args: String, timeoutSeconds: Int): RootLauncher.Result {
        val command = listOf(
            javaExecutable(),
            "-cp",
            classPath,
            RootLauncherSubprocessFixture::class.java.name,
        ) + args
        return RootLauncher.run(command, timeoutSeconds)
    }

    private val classPath: String by lazy {
        listOf(
            codeLocation(RootLauncherSubprocessFixture::class.java),
            codeLocation(Unit::class.java),
        ).distinct().joinToString(File.pathSeparator)
    }

    private fun javaExecutable(): String {
        val bin = File(System.getProperty("java.home").orEmpty(), "bin")
        val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val names = if (windows) listOf("java.exe", "java") else listOf("java")
        for (name in names) {
            val candidate = File(bin, name)
            if (candidate.isFile) return candidate.absolutePath
        }
        return "java"
    }

    private fun codeLocation(type: Class<*>): String {
        val source = requireNotNull(type.protectionDomain?.codeSource?.location) {
            "missing code location for ${type.name}"
        }
        return File(source.toURI()).absolutePath
    }
}

object RootLauncherSubprocessFixture {
    @JvmStatic
    fun main(args: Array<String>) {
        when (args[0]) {
            "flood" -> {
                writeRepeated('a'.code, args[1].toInt())
                System.out.flush()
                System.exit(0)
            }
            "late-marker" -> {
                val marker = args[2].toByteArray(StandardCharsets.UTF_8)
                val split = args[3].toInt()
                writeRepeated('a'.code, args[1].toInt())
                System.out.write(marker, 0, split)
                System.out.flush()
                Thread.sleep(50)
                System.out.write(marker, split, marker.size - split)
                System.out.flush()
                System.exit(0)
            }
            "late-line", "late-line-no-eof-nl" -> {
                val marker = args[2].toByteArray(StandardCharsets.UTF_8)
                val split = args[3].toInt()
                writeRepeated('a'.code, args[1].toInt())
                System.out.write('\n'.code)
                System.out.write(marker, 0, split)
                System.out.flush()
                Thread.sleep(50)
                System.out.write(marker, split, marker.size - split)
                if (args[0] == "late-line") System.out.write("\r\nComplete\n".toByteArray(StandardCharsets.UTF_8))
                System.out.flush()
                System.exit(0)
            }
            "exit" -> {
                val text = args[2]
                if (text.isNotEmpty()) {
                    System.out.write(text.toByteArray(StandardCharsets.UTF_8))
                    System.out.flush()
                }
                System.exit(args[1].toInt())
            }
            "sleep" -> {
                Thread.sleep(args[1].toLong())
                System.exit(0)
            }
            else -> System.exit(2)
        }
    }

    private fun writeRepeated(byte: Int, count: Int) {
        val chunk = ByteArray(8192) { byte.toByte() }
        var remaining = count
        while (remaining > 0) {
            val size = if (remaining < chunk.size) remaining else chunk.size
            System.out.write(chunk, 0, size)
            remaining -= size
        }
    }
}
