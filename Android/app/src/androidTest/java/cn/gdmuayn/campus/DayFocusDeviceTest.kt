package cn.gdmuayn.campus

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.gdmuayn.core.*
import java.io.File
import java.time.LocalDate
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

private fun savePreview(root:SemanticsNodeInteraction,name:String){
    if(InstrumentationRegistry.getArguments().getString("dailyPreview")!="yes")return
    val context=InstrumentationRegistry.getInstrumentation().targetContext
    val image=root.captureToImage().asAndroidBitmap()
    File(context.cacheDir,"today-$name.png").outputStream().use{check(image.compress(Bitmap.CompressFormat.PNG,100,it))}
}

@RunWith(AndroidJUnit4::class)
class DayFocusDeviceTest{
    @get:Rule val ui=createComposeRule()

    @Test fun sundayHasNoSelectedClassEvenAfterDayModeAndChangingWeeks(){
        val sun=LocalDate.of(2026,12,27)
        val tue=sun.minusDays(5)
        val term=Term(2026,1)
        val hours=listOf(480,530,585,635,685,870,920,970,1020,1170,1220,1270)
        val calendar=CampusCalendar("东莞校区",sun.minusDays(6).minusWeeks(15).toEpochDay(),
            hours.mapIndexed{i,m->i+1 to Bell(m,m+40)}.toMap(),term)
        val courses=listOf(
            ClassPeriod("药学文献检索","A5-6","演示教师",2,"10-11","16周",10,11),
            ClassPeriod("中药鉴定学","实验室","演示教师",2,"6-7","16周",6,7),
            ClassPeriod("中药化学","A3-5","演示教师",4,"1-2","16周",1,2))
        val data=LocalClasses(Timetable(term,courses,0),"演示课表")
        var date by mutableStateOf(sun)
        val note="药学文献检索 第10-11节"
        var detail:ClassPeriod?=null
        ui.setContent{
            CampusTheme{
                Surface(Modifier.fillMaxSize()){
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal=18.dp)){
                        WeekView(viewModel(),date,sun,data,calendar,emptyList(),{date=it},{},{},{detail=it},{})
                    }
                }
            }
        }
        fun emptySunday(){
            ui.onNodeWithContentDescription(sun.shortDate()).assertIsSelected()
            ui.onNodeWithContentDescription("课程详情").assertDoesNotExist()
            ui.onNodeWithContentDescription(note).assertIsNotSelected()
            ui.onNodeWithContentDescription("中药鉴定学 第6-7节").assertIsNotSelected()
            ui.onNodeWithText("19:30").assertExists()
        }
        emptySunday()
        savePreview(ui.onRoot(),"sunday")
        ui.onNodeWithContentDescription(note).performScrollTo().performClick()
        ui.runOnIdle{assertEquals(tue,date)}
        ui.onNodeWithContentDescription(note).assertIsSelected()
        ui.onNodeWithContentDescription("课程详情").performScrollTo().performClick()
        ui.runOnIdle{assertEquals(courses.first(),detail)}
        ui.onNodeWithContentDescription(sun.shortDate()).performClick()
        emptySunday()
        ui.onNodeWithContentDescription(tue.shortDate()).performClick()
        ui.onNodeWithContentDescription("中药鉴定学 第6-7节").assertIsSelected()
        ui.onNodeWithContentDescription(note).performScrollTo().performClick()
        ui.onNodeWithContentDescription("日视图").performScrollTo().performClick()
        ui.onNodeWithText("27").performClick()
        ui.onNodeWithText("这一天还没有安排").assertExists()
        ui.onNodeWithContentDescription("周视图").performClick()
        emptySunday()
        ui.onNodeWithContentDescription(note).performScrollTo().performClick()
        ui.onNodeWithText("回到今天").performScrollTo().performClick()
        emptySunday()
        ui.onNodeWithText("下周").performScrollTo().performClick()
        ui.onNodeWithContentDescription("课程详情").assertDoesNotExist()
        ui.onNodeWithText("上周").performScrollTo().performClick()
        emptySunday()
    }
}

@RunWith(AndroidJUnit4::class)
class EgretHomeTest{
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun quotesDialectPersistenceAndGestureIsolation(){
        val context=ui.activity.applicationContext
        val prefs=context.getSharedPreferences("settings",Context.MODE_PRIVATE)
        val old=prefs.getBoolean("egretCantonese",false)
        val set=prefs.contains("egretCantonese")
        fun line():String{
            val talk=ui.onNodeWithContentDescription("和小鹭打招呼",useUnmergedTree=true)
            talk.performClick()
            ui.waitForIdle()
            return ui.onAllNodes(hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
                and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),useUnmergedTree=true)
                .fetchSemanticsNodes().last().config[SemanticsProperties.Text].last().text
        }
        try{
            ui.onNodeWithText("宿舍水电").assertIsDisplayed()
            val first=line()
            val second=line()
            assertNotEquals(first,second)
            ui.onNodeWithText("今天的安排").assertExists()
            ui.onNodeWithText("我的").performClick()
            ui.onNodeWithText("粤语小鹭").performScrollTo().performClick()
            ui.runOnIdle{assertEquals(!old,prefs.getBoolean("egretCantonese",old))}
            ui.activityRule.scenario.recreate()
            ui.onNodeWithText("粤语小鹭").performScrollTo().assertIsToggleable()
            if(old)ui.onNodeWithText("粤语小鹭").performClick()
            ui.onNodeWithText("粤语小鹭").assertIsOn()
            ui.onNodeWithText("今天").performClick()
            assertTrue(line().isNotBlank())
            savePreview(ui.onRoot(),"home")
        }finally{
            if(set)prefs.edit().putBoolean("egretCantonese",old).apply()else prefs.edit().remove("egretCantonese").apply()
        }
    }
}
