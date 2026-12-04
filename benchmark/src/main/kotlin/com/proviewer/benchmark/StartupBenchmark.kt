package com.proviewer.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start benchmark of the minified `benchmark` build. Also the guard against R8 stripping
 * uniffi/JNA: the Library (or First run) screen must be on screen after launch (plan Review Focus 2).
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startup() = benchmarkRule.measureRepeated(
        packageName = "com.proviewer.app",
        metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        iterations = 10,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.None(),
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
        // The first screen is the Library (its title is always composed; the engine version is the
        // last grid item and is not composed on a large library) or First run on an empty install.
        // Tags are matched, not texts, so the check does not depend on the device language.
        val deadline = System.currentTimeMillis() + 5_000
        var shown = false
        while (!shown && System.currentTimeMillis() < deadline) {
            shown = device.hasObject(By.res("library-title")) ||
                device.hasObject(By.res("first-run-headline")) ||
                device.hasObject(By.textStartsWith("ProViewer core "))
            if (!shown) Thread.sleep(100)
        }
        check(shown) { "Library or first-run screen not shown: R8 may have stripped uniffi/JNA" }
    }
}
