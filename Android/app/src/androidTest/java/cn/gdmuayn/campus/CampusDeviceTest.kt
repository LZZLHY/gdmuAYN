package cn.gdmuayn.campus

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.gdmuayn.core.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.junit.Assert.*

@RunWith(AndroidJUnit4::class)
class CampusDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    @Test fun localScheduleSurvivesRecreation(){
        val name="课表验收样例"+System.nanoTime().toString().takeLast(6)
        val dao=ui.activity.dao()
        try{
            ui.onNode(hasText("课表") and hasClickAction()).performClick()
            ui.onNodeWithContentDescription("＋ 添加").performClick()
            ui.onAllNodes(hasSetTextAction())[0].performTextInput(name)
            ui.onAllNodes(hasSetTextAction())[1].performTextInput("实验楼 201")
            ui.onNodeWithText("每两周").performScrollTo().performClick()
            ui.onNodeWithText("保存").performClick()
            ui.waitUntil(6000){runBlocking{dao.schedule().first().any{it.title==name}}}
            ui.activityRule.scenario.recreate()
            ui.onNode(hasText("课表") and hasClickAction()).performClick()
            ui.waitUntil(6000){ui.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()}
            ui.onNode(hasText(name) and hasText("实验楼 201", substring=true)).performScrollTo().performClick()
            ui.onAllNodes(hasSetTextAction())[1].performTextReplacement("实验楼 305")
            ui.onNodeWithText("保存").performClick()
            ui.waitUntil(5000){runBlocking{dao.schedule().first().any{it.title==name&&it.place=="实验楼 305"&&it.interval==2}}}
            ui.onNode(hasText(name) and hasText("实验楼 305", substring=true)).performScrollTo().performClick()
            ui.onNodeWithText("删除整组").performScrollTo().performClick()
            ui.onNodeWithText("确认删除").performClick()
            ui.waitUntil(5000){runBlocking{dao.schedule().first().none{it.title==name}}}
        }finally{runBlocking{dao.schedule().first().filter{it.title==name}.forEach{dao.remove(it)}}}
    }

    @Test fun viewPublicCalendar(){
        ui.onNodeWithText("教务").performClick()
        ui.onNodeWithText("学校校历").performClick()
        ui.waitUntil(8000){ui.onAllNodesWithText("第二学期校历",substring=true).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("学校教务系统").assertExists()
    }
}

@RunWith(AndroidJUnit4::class)
class TranscriptDeviceTest {
    @get:Rule val ui=createComposeRule()
    @Test fun realScreenWithSyntheticSources(){
        val sources=mutableListOf<Source>()
        val fake:SchoolPost={ s,_->
            sources+=s
            when(s){
                Source.TIMETABLE,Source.TERM_CALENDAR,Source.BELLS,Source.EXAM_LIST -> error("Unexpected non-grade call")
                Source.LIST -> """{"items":[{"kcmc":"模拟实验课","cj":"88","jxb_id":"t1","xh":"unit","xf":3},{"kcmc":"模拟理论课","cj":"合格","jxb_id":"t2","xh":"unit"}]}"""
                Source.PARTS -> """{"items":[{"jxb_id":"t1","xh":"unit","xmblmc":"平时成绩","xmbl":40,"xmcj":"92"}]}"""
                Source.DETAIL -> """<table id="subtab"><tr><th>成绩分项</th><th>比例</th><th>得分</th></tr><tr><td>期末成绩</td><td>50%</td><td>78</td></tr></table>"""
            }
        }
        ui.setContent { CampusTheme { GradeView(fake,{}) } }
        ui.waitUntil(10000){ui.onAllNodesWithText("78").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("88").assertExists()
        ui.onNodeWithText("92").assertExists()
        assertEquals(listOf(Source.LIST,Source.PARTS,Source.DETAIL),sources)
        ui.onNodeWithText("隐藏").performClick()
        ui.onNodeWithText("92").assertDoesNotExist()
        ui.onNodeWithText("显示").performClick()
        ui.onNodeWithText("模拟实验课").performClick()
        ui.onNodeWithText("占 40%",substring=true).assertExists()
        ui.onNode(hasSetTextAction()).performTextInput("理论")
        ui.onNodeWithText("模拟实验课").assertDoesNotExist()
    }
    @Test fun expireHidesPartial(){
        ui.setContent {CampusTheme{GradeView({ s,_ -> if(s==Source.LIST) """{"items":[{"kcmc":"短暂显示","cj":"90","jxb_id":"demo"}]}""" else throw GradeIssue(Reason.SIGN_IN) },{}) }}
        ui.waitUntil(6000){ui.onAllNodesWithText("学校登录已过期",substring=true).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("短暂显示").assertDoesNotExist()
    }
}
