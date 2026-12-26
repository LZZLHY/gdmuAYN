package cn.gdmuayn.campus

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.gdmuayn.core.GradeIssue
import cn.gdmuayn.core.Reason
import cn.gdmuayn.core.Source
import cn.gdmuayn.core.Term
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SchoolAccessDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()

    @Test fun missingClientHasInstallationHelp() {
        ui.setContent { CampusTheme {
            SchoolAccessActions(resolve={ ClientTarget(ClientState.ABSENT) },launch={ error("unexpected launch") })
        } }
        ui.onNodeWithText("打开 aTrust").assertDoesNotExist()
        ui.onNodeWithText("在应用商店查找 aTrust").assertExists()
        ui.onNodeWithText(SCHOOL_VPN).assertExists()
        ui.onNodeWithText("学校 VPN 使用说明").assertExists()
    }

    @Test fun unknownSignatureDoesNotOfferLaunch() {
        ui.setContent { CampusTheme {
            SchoolAccessActions(resolve={ ClientTarget(ClientState.UNVERIFIED) },launch={ error("unexpected launch") })
        } }
        ui.onNodeWithText("打开 aTrust").assertDoesNotExist()
        ui.onNodeWithText("签名尚未核实",substring=true).assertExists()
    }

    @Test fun offlineUsesRetryInsteadOfVpn() {
        val attempts=AtomicInteger()
        ui.setContent { CampusTheme { SchoolFailure(AccessIssue.OFFLINE){attempts.incrementAndGet()} } }
        ui.onNodeWithText("打开 aTrust").assertDoesNotExist()
        ui.onNodeWithText("重新尝试").performClick()
        assertEquals(1,attempts.get())
    }

    @Test fun onlyCurrentSchoolMainFrameCanFailTheScreen() {
        val entry="https://jw.gdmu.edu.cn/xtgl/index_initMenu.html"
        val failed="https://jw.gdmu.edu.cn/sso/jziotlogin"
        val school=ui.activity
        fun resource(addr:String,main:Boolean)=object:WebResourceRequest {
            override fun getUrl()=Uri.parse(addr)
            override fun isForMainFrame()=main
            override fun isRedirect()=false
            override fun hasGesture()=false
            override fun getMethod()="GET"
            override fun getRequestHeaders()=mutableMapOf<String,String>()
        }
        ui.runOnIdle {
            val loads=mutableListOf<String>()
            // Exercise the installed WebViewClient without contacting a school or sending cookies.
            val web=object:WebView(school){
                override fun loadUrl(url:String){loads+=url}
            }
            var page=SchoolPage.LOADING
            val session=SchoolSession(web,false,school.lifecycleScope){page=it}
            try {
                session.start()
                val client=web.webViewClient
                client.onPageStarted(web,failed,null)
                val error=WebResourceResponse("text/plain","utf-8",503,"Unavailable",emptyMap(),null)
                client.onReceivedHttpError(web,resource(failed,false),error)
                client.onReceivedHttpError(web,resource(entry,true),error)
                client.onReceivedHttpError(web,resource("https://other.example/",true),error)
                assertEquals(SchoolPage.LOADING,page)
                client.onReceivedHttpError(web,resource(failed,true),error)
                assertEquals(SchoolPage.FAILED,page)
                assertEquals(AccessIssue.SERVICE,session.failure)
                session.retryConnection()
                assertEquals(entry,loads.last())
                client.onPageStarted(web,entry,null)
                client.onReceivedHttpError(web,resource(entry,true),
                    WebResourceResponse("text/plain","utf-8",403,"Forbidden",emptyMap(),null))
                assertEquals(AccessIssue.PERMISSION,session.failure)
            } finally {session.close()}
        }
    }

    @Test fun gradeQueryKeepsSelectedTerm() {
        val calls=mutableListOf<Map<String,String>>()
        ui.setContent { CampusTheme {
            GradeView({source,fields->
                check(source==Source.LIST)
                calls+=fields
                if(calls.size==2)throw GradeIssue(Reason.NETWORK)
                """{"items":[]}"""
            },{},networkIssue={AccessIssue.OFF_CAMPUS_POSSIBLE})
        } }
        ui.waitUntil(5000){ui.onAllNodesWithText("该学期暂无成绩",substring=true).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(" ▾",substring=true).performClick()
        val other=Term(calls.first().getValue("xnm").toInt()+1,1)
        ui.onNodeWithText(other.label).performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("重新尝试").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("重新尝试").performScrollTo().performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("该学期暂无成绩",substring=true).fetchSemanticsNodes().isNotEmpty()}
        assertEquals(3,calls.size)
        assertNotEquals(calls[0],calls[1])
        assertEquals(calls[1],calls[2])
    }

    @Test fun externalHandoffResumesOnce() {
        val retries=AtomicInteger()
        ui.setContent { CampusTheme {
            SchoolAccessActions(onReturn={retries.incrementAndGet()},
                resolve={ClientTarget(ClientState.READY)},launch={ClientState.READY})
        } }
        fun background(){
            ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            ui.waitForIdle()
        }
        background()
        assertEquals(0,retries.get())
        ui.onNodeWithText("打开 aTrust").performClick()
        background();background()
        assertEquals(1,retries.get())
    }

    // Explicit opt-in on GdmuQA only. Never touch the vendor's form or grant VPN consent.
    @Test fun openVendorLauncher(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("vendorLaunch")=="yes")
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val target=aTrustTarget(app.packageManager)
        assertEquals(ClientState.READY,target.state)
        val intent=requireNotNull(target.intent)
        assertEquals(ATRUST_PACKAGE,intent.component?.packageName)
        assertEquals(Intent.ACTION_MAIN,intent.action)
        assertNull(intent.data);assertNull(intent.extras);assertNull(intent.clipData)
        val retries=AtomicInteger()
        val task=ui.activity.getSystemService(ActivityManager::class.java).appTasks.first()
        ui.setContent { CampusTheme {
            GradeView({source,_->
                check(source==Source.LIST)
                if(retries.getAndIncrement()==0)throw GradeIssue(Reason.NETWORK)
                """{"items":[]}"""
            },{},networkIssue={accessIssue(LinkState.ONLINE,http=0)})
        } }
        ui.waitUntil(5000){ui.onAllNodesWithText("打开 aTrust").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("打开 aTrust").performScrollTo().performClick()
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        try{
            ui.waitUntil(12000){automation.rootInActiveWindow?.packageName?.toString()==ATRUST_PACKAGE}
            assertEquals(1,retries.get())
        } finally { task.moveToFront() }
        ui.waitUntil(7000){ui.onAllNodesWithText("该学期暂无成绩",substring=true).fetchSemanticsNodes().isNotEmpty()}
        ui.waitForIdle()
        assertEquals(2,retries.get())
    }
}
