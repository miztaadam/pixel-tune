package com.pixeltune.tune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Runs the real optimize scripts in a local shell, with `cmd`, `settings` and `svc` replaced by
 * stubs that record what they were asked. Checks that the job keeps going on its own, reports its
 * progress, and does what it was asked to when it's done.
 */
class OptimizeJobTest {

    private lateinit var dir: File
    private lateinit var bin: File
    private lateinit var calls: File

    @Before
    fun setUp() {
        assumeTrue(File("/bin/sh").exists())
        dir = Files.createTempDirectory("pixeltune").toFile()
        bin = File(dir, "bin").apply { mkdirs() }
        calls = File(dir, "calls")
        stub("settings", "echo \"settings $*\" >> ${calls.path}")
        stub("svc", "echo \"svc $*\" >> ${calls.path}")
    }

    private fun stub(name: String, body: String) {
        File(bin, name).apply {
            writeText("#!/bin/sh\n$body\n")
            setExecutable(true)
        }
    }

    private fun cmdStub(dexoptOutput: String, seconds: Int) = stub(
        "cmd",
        "echo \"cmd $*\" >> ${calls.path}\nsleep $seconds\n" +
            "case \"$*\" in *bg-dexopt-job*) echo '$dexoptOutput' ;; *) echo Success ;; esac"
    )

    private fun sh(command: String): String {
        val process = ProcessBuilder("/bin/sh", "-c", command)
            .redirectErrorStream(true)
            .apply { environment()["PATH"] = "${bin.path}:/usr/bin:/bin:/usr/sbin:/sbin" }
            .start()
        assertTrue("shell timed out", process.waitFor(20, TimeUnit.SECONDS))
        return process.inputStream.bufferedReader().readText()
    }

    private fun status(): OptimizeJob? = Probe.parseOptimize(sh(Probe.optimizeScript(work)))

    private val work get() = File(dir, "work").path

    private fun waitFor(state: OptimizeJob.State): OptimizeJob {
        repeat(60) {
            status()?.takeIf { it.state == state }?.let { return it }
            Thread.sleep(200)
        }
        error("Never reached $state: ${status()}")
    }

    @Test
    fun startsDetachedAndTurnsOffWirelessDebuggingWhenAskedAndDone() {
        cmdStub("Success", seconds = 2)
        val started = System.nanoTime()
        assertTrue(sh(Fixes.startOptimize(work, pauseSeconds = 0)).contains("launched"))
        // Starting returns at once: the work happens after this connection could close.
        assertTrue(System.nanoTime() - started < 1_500_000_000L)
        // But not before the script has started, so closing the connection can't cut it off.
        assertTrue(File(work, "status").readText().startsWith("started "))

        val running = waitFor(OptimizeJob.State.RUNNING)
        assertTrue(running.alive)
        assertNull(running.finishedAt)

        assertFalse(sh(Fixes.whenOptimizeDone(Afterwards.TURN_OFF, work)).contains("already"))
        assertEquals(Afterwards.TURN_OFF, status()?.afterwards)

        val done = waitFor(OptimizeJob.State.FINISHED)
        assertEquals(0, done.exitCode)
        Thread.sleep(300)
        val log = calls.readText()
        assertTrue(log, log.contains("cmd package bg-dexopt-job"))
        assertFalse(log, log.contains("compile"))
        assertTrue(log, log.contains("settings put global adb_wifi_enabled 0"))
        assertTrue(log, log.contains("settings put global adb_enabled 0"))
        assertEquals(Afterwards.NOTHING, status()?.afterwards)

        // Asking once it has already finished says so, so the app does it itself.
        assertTrue(sh(Fixes.whenOptimizeDone(Afterwards.RESTART, work)).contains("already"))
    }

    @Test
    fun fallsBackToCompilingAndRestartsWhenAsked() {
        cmdStub("Unknown command: bg-dexopt-job", seconds = 1)
        sh(Fixes.startOptimize(work, pauseSeconds = 0))
        waitFor(OptimizeJob.State.RUNNING)
        sh(Fixes.whenOptimizeDone(Afterwards.RESTART, work))
        waitFor(OptimizeJob.State.FINISHED)
        Thread.sleep(300)
        val log = calls.readText()
        assertTrue(log, log.contains("cmd package compile -m speed-profile -a"))
        assertTrue(log, log.contains("svc power reboot"))
    }

    @Test
    fun reportsWhenTheJobWasCutOff() {
        cmdStub("Success", seconds = 5)
        sh(Fixes.startOptimize(work, pauseSeconds = 0))
        val running = waitFor(OptimizeJob.State.RUNNING)
        assertNotNull(running)
        val pid = File(work, "status").readText().trim().split(" ")[2]
        sh("kill $pid")
        val cut = waitFor(OptimizeJob.State.CUT_OFF)
        assertFalse(cut.alive)
    }

    @Test
    fun whatToDoAfterwardsIsSetBeforeItStarts() {
        cmdStub("Success", seconds = 1)
        sh(Fixes.startOptimize(work, Afterwards.TURN_OFF, pauseSeconds = 0))
        // Set from the start, so unplugging at any moment is safe.
        assertEquals(Afterwards.TURN_OFF, waitFor(OptimizeJob.State.RUNNING).afterwards)
        waitFor(OptimizeJob.State.FINISHED)
        Thread.sleep(300)
        assertTrue(calls.readText().contains("settings put global adb_enabled 0"))
    }

    @Test
    fun selfTuneOnlyTurnsOffWirelessDebuggingAfterwards() {
        cmdStub("Success", seconds = 1)
        sh(Fixes.startOptimize(work, Afterwards.TURN_OFF, pauseSeconds = 0, wirelessOnly = true))
        assertEquals(Afterwards.TURN_OFF, waitFor(OptimizeJob.State.RUNNING).afterwards)
        waitFor(OptimizeJob.State.FINISHED)
        Thread.sleep(300)
        val log = calls.readText()
        assertTrue(log, log.contains("settings put global adb_wifi_enabled 0"))
        assertFalse(log, log.contains("adb_enabled 0"))
    }

    @Test
    fun aTuneupCanTakeTheFinishBackWhileThePhoneWaits() {
        cmdStub("Success", seconds = 1)
        sh(Fixes.startOptimize(work, Afterwards.TURN_OFF, pauseSeconds = 3, wirelessOnly = true))
        waitFor(OptimizeJob.State.FINISHED)
        // Still connected and timing apps: the phone mustn't turn wireless debugging off under it.
        assertTrue(sh(Fixes.cancelAfterwards(work)).contains("cancelled"))
        Thread.sleep(4_000)
        assertFalse(calls.readText().contains("adb_wifi_enabled 0"))
    }
}
