package com.proviewer.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start benchmark of the minified `benchmark` build, and the guard against R8 stripping
 * uniffi/JNA (plan Review Focus 2). [startup] ends once the Library (or First run) screen is on
 * screen, so its frame numbers stay comparable with earlier runs. [core_version_survives_r8] is a
 * separate single-iteration test: after the same launch it opens the Benchmark screen, which shows
 * the core version through uniffi/JNA (opening it does not start a run).
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startup() = benchmarkRule.measureRepeated(
        packageName = "com.laffy.proviewer",
        metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        iterations = 10,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.None(),
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
        awaitFirstScreen()
    }

    @Test
    fun core_version_survives_r8() = benchmarkRule.measureRepeated(
        packageName = "com.laffy.proviewer",
        metrics = listOf(StartupTimingMetric()),
        iterations = 1,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.None(),
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
        awaitFirstScreen()
        // The user screens no longer show the core version, so prove the uniffi call on the
        // Benchmark screen (reachable from both screens; opening it starts no run).
        if (device.hasObject(By.res("first-run-benchmark"))) {
            device.findObject(By.res("first-run-benchmark")).click()
        } else {
            device.findObject(By.res("library-overflow")).click()
            check(device.wait(Until.hasObject(By.res("library-benchmark")), 5_000)) { "Library overflow did not open" }
            device.findObject(By.res("library-benchmark")).click()
        }
        check(device.wait(Until.hasObject(By.res("benchmark-core-version")), 5_000)) {
            "Core version not shown on the Benchmark screen: R8 may have stripped uniffi/JNA"
        }
    }

    /**
     * Waits for the first screen: the Library (its title is always composed) or First run on an
     * empty install. Tags are matched, not texts, so the check does not depend on the device language.
     */
    private fun MacrobenchmarkScope.awaitFirstScreen() {
        val deadline = System.currentTimeMillis() + 5_000
        var shown = false
        while (!shown && System.currentTimeMillis() < deadline) {
            shown = device.hasObject(By.res("library-title")) ||
                device.hasObject(By.res("first-run-headline"))
            if (!shown) Thread.sleep(100)
        }
        check(shown) { "Library or first-run screen not shown: R8 may have stripped uniffi/JNA" }
    }
}
