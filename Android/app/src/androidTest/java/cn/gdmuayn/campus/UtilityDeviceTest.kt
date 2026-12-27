package cn.gdmuayn.campus

import android.app.NotificationManager
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.File
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UtilityDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun bindReadNotifyAndRemove() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("utilityDevice") == "yes")
        check(BuildConfig.CAMPUS_API == "http://127.0.0.1:18781")
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        check(UtilityStore.binding(ctx) == null) { "Existing binding must be preserved" }
        val manager = ctx.getSystemService(NotificationManager::class.java)
        fun waitFor(text: String) {
            ui.waitUntil(12000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }
        fun tap(text: String) { waitFor(text); ui.onNodeWithText(text).performScrollTo().performClick() }
        fun select(text: String) { waitFor(text); ui.onNodeWithText(text).performClick() }
        fun notice() = manager.activeNotifications.firstOrNull { it.notification.channelId == "dorm-utilities" }
        try {
            ui.onNodeWithText("宿舍水电").assertIsDisplayed()
            waitFor("绑定宿舍")
            tap("宿舍水电")
            waitFor("绑定并查看余量")
            ui.onNodeWithContentDescription("返回").performClick()
            waitFor("今天的安排")
            select("我的")
            tap("宿舍水电")
            ui.waitUntil(10000) { ui.onAllNodesWithText("校区").filter(hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            tap("校区")
            select("样例校区")
            tap("楼栋")
            select("一栋 · 水电")
            ui.waitUntil(10000) { ui.onAllNodesWithText("房间").filter(hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            tap("房间")
            select("301")
            tap("绑定并查看余量")
            waitFor("等待首次采集")
            ui.onNodeWithText("余电偏低，请及时充值").assertDoesNotExist()
            // No refresh tap: wait for the screen to fetch the first reading.
            waitFor("-1.5")
            waitFor("2.5")
            waitFor("余电偏低，请及时充值")
            assertEquals(2, UtilityStore.cached(ctx)?.history?.size)
            val key = checkNotNull(UtilityStore.binding(ctx)).key
            ui.onNodeWithContentDescription("返回").performClick()
            select("今天")
            waitFor("余电 -1.5 度   余水 2.5 吨")
            waitFor("余量偏低")
            ui.onNodeWithText("301",substring=true).assertDoesNotExist()
            if (InstrumentationRegistry.getArguments().getString("utilityPreview") == "yes") {
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                File(ctx.cacheDir, "utility-home.png").outputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
            }
            tap("宿舍水电")
            waitFor("余量趋势")
            if (InstrumentationRegistry.getArguments().getString("utilityPreview") == "yes") {
                ui.waitForIdle()
                val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
                File(ctx.cacheDir, "utility-qa.png").outputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
            }
            tap("7 天")
            tap(" 余水")
            ui.waitUntil(12000) {
                ui.onAllNodesWithContentDescription("2.5 吨", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            tap("30 天")
            ui.waitUntil(12000) {
                ui.onAllNodesWithContentDescription("2.5 吨", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            tap("设置")
            ui.onNodeWithText("电量（度）").performScrollTo().performTextInput("1")
            ui.runOnIdle { ui.activity.currentFocus?.clearFocus() }
            tap("保存提醒")
            ui.waitUntil(10000) { notice() != null }
            assertTrue(notice()!!.notification.extras.getCharSequence("android.title").toString().contains("充值"))
            val sent = notice()!!.postTime
            ui.activityRule.scenario.recreate()
            waitFor("-1.5")
            assertEquals(key, UtilityStore.binding(ctx)?.key)
            assertEquals("1", UtilityStore.limits(ctx).power)
            ui.waitUntil(10000) { ui.onAllNodesWithContentDescription("刷新云端余量").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(sent, notice()?.postTime)
            tap("更换宿舍")
            ui.waitUntil(10000) { ui.onAllNodesWithText("校区").filter(hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            tap("校区")
            select("样例校区")
            tap("楼栋")
            select("一栋 · 水电")
            ui.waitUntil(10000) { ui.onAllNodesWithText("房间").filter(hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
            tap("房间")
            select("302")
            tap("确认更换")
            waitFor("等待首次采集")
            assertNull(UtilityStore.cached(ctx))
            assertFalse(UtilityStore.limits(ctx).enabled)
            ui.waitUntil(5000) { notice() == null }
            tap("解除本机绑定")
            select("解除绑定")
            waitFor("绑定并查看余量")
            assertNull(UtilityStore.binding(ctx))
            ui.onNodeWithContentDescription("返回").performClick()
            waitFor("绑定宿舍")
            ui.onNodeWithText("余电 -1.5 度   余水 2.5 吨").assertDoesNotExist()
        } finally {
            UtilityStore.select(ctx, null)
        }
    }
}
