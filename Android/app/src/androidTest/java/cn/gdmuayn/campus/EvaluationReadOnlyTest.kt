package cn.gdmuayn.campus

import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.runner.RunWith

/** Explicit read-only opt-in. No teacher, course, answers, query URLs or account details in the report. */
@RunWith(AndroidJUnit4::class)
class EvaluationReadOnlyTest{
    @get:Rule val ui=createEmptyComposeRule()
    @Test fun inspectSchool(){
        val inst=InstrumentationRegistry.getInstrumentation()
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("evaluationRead")=="yes")
        val ctx=inst.targetContext.applicationContext as CampusApplication
        check(ctx.account.saved.value){"School sign-in needed"}
        val launch=Intent(ctx,SchoolActivity::class.java).putExtra("evaluation",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<SchoolActivity>(launch).use{
            ui.waitUntil(30000){ui.onAllNodesWithText("已提交 ",substring=true).fetchSemanticsNodes().isNotEmpty()}
            val complete=ui.onAllNodesWithText("本轮已完成").fetchSemanticsNodes().isNotEmpty()
            // Do not click any remote WebView controls. This action opens one native, read-only detail.
            if(complete){
                val read=ui.onAllNodesWithContentDescription("只读问卷")
                ui.waitUntil(6000){read.fetchSemanticsNodes().isNotEmpty()}
                read[0].performClick()
                ui.waitUntil(15000){ui.onAllNodesWithText("学校已确认提交",substring=true).fetchSemanticsNodes().isNotEmpty()}
                check(ui.onAllNodesWithText("生成本机预览").fetchSemanticsNodes().isEmpty())
                ui.onNodeWithText("在学校原页查看").performClick()
                ui.waitUntil(30000){ui.onAllNodesWithText("学校评教原页").fetchSemanticsNodes().isNotEmpty()}
                ui.onNodeWithText("返回核实").performClick()
                ui.waitUntil(30000){ui.onAllNodesWithText("学校已确认本项提交。").fetchSemanticsNodes().isNotEmpty()}
            }
            inst.sendStatus(0,Bundle().apply{putString("stream","Read-only overview verified. All done = "+complete+"\n")})
        }
    }
}
