package cn.gdmuayn.campus

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WeekHeaderTest {
    @get:Rule val ui=createComposeRule()

    @Test fun weekBoundaries() {
        assertEquals("12 月 21 日 – 27 日",weekRange(LocalDate.of(2026,12,21)))
        assertEquals("9 月 28 日 – 10 月 4 日",weekRange(LocalDate.of(2026,9,28)))
        assertEquals("2026 年 12 月 28 日 – 2027 年 1 月 3 日",weekRange(LocalDate.of(2026,12,28)))
    }

    @Test fun contextualReturnAndActions() {
        var other by mutableStateOf(false)
        var added=0
        var synced=0
        ui.setContent {
            CampusTheme {
                WeekTitle(
                    if(other)"第 17 周" else "第 16 周","12 月 21 日 – 27 日",
                    if(other)"回到今天" else null,{other=false},{synced++},{added++}
                ){dismiss->
                    DropdownMenuItem(text={Text("切换教学周")},onClick={other=true;dismiss()})
                }
            }
        }
        ui.onNodeWithText("回到今天").assertDoesNotExist()
        ui.onNodeWithContentDescription("跳转教学周").performClick()
        ui.onNodeWithText("切换教学周").performClick()
        ui.onNodeWithText("第 17 周").assertIsDisplayed()
        ui.onNodeWithText("回到今天").assertHasClickAction().performClick()
        ui.onNodeWithText("第 16 周").assertIsDisplayed()
        ui.onNodeWithText("回到今天").assertDoesNotExist()
        ui.onNodeWithContentDescription("同步学校课表").performClick()
        ui.onNodeWithContentDescription("＋ 添加").performClick()
        ui.runOnIdle {assertEquals(1,synced);assertEquals(1,added)}
    }

    @Test fun largeTextNarrowHeaderWithFirstWeek() {
        var first by mutableStateOf(false)
        ui.setContent {
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,1.35f)) {
                CampusTheme { Box(Modifier.width(276.dp)){
                    WeekTitle(if(first)"第 1 周" else "第 19 周","按教学周预览，待校准",
                        if(first)null else "首周",{first=true},{},{}){}
                }}
            }
        }
        val title=ui.onNodeWithText("第 19 周").assertIsDisplayed().getUnclippedBoundsInRoot()
        val refresh=ui.onNodeWithContentDescription("同步学校课表").assertIsDisplayed().getUnclippedBoundsInRoot()
        val add=ui.onNodeWithContentDescription("＋ 添加").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(title.right<=refresh.left)
        assertTrue(refresh.right<=add.left)
        ui.onNodeWithText("首周").assertIsDisplayed().performClick()
        ui.onNodeWithText("第 1 周").assertIsDisplayed()
        ui.onNodeWithText("首周").assertDoesNotExist()
        ui.onNodeWithText("回到今天").assertDoesNotExist()
    }
}
