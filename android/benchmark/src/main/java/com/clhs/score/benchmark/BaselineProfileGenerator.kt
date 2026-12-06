package com.clhs.score.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generateStartup() {
        MacrobenchmarkScope(
            packageName = TARGET_PACKAGE,
            launchWithClearTask = true,
        ).apply {
            ensureDemoSession()
            killProcess()
        }
        baselineProfileRule.collect(
            packageName = TARGET_PACKAGE,
            includeInStartupProfile = true,
            profileBlock = {
                startActivityAndWait()
                check(device.wait(Until.hasObject(By.desc("首頁")), UI_TIMEOUT_MILLIS)) {
                    "Demo startup did not reach home"
                }
            },
        )
    }

    @Test
    fun generate() = baselineProfileRule.collect(
        packageName = TARGET_PACKAGE,
        profileBlock = {
            ensureDemoSession()
            startActivityAndWait()
            openDemoDestination("課表", "國語文")
            scrollContent()
            openDemoDestination("成績", "加權平均")
            scrollGradesContent()
        },
    )
}
