package cn.gdmuayn.campus

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

private val inst get()=InstrumentationRegistry.getInstrumentation()
private val app get()=inst.targetContext.applicationContext as Application
private fun sample(channel:String)=Release("0.5.2",BuildConfig.VERSION_CODE.toLong()+1,22401688L,"a".repeat(64),
    "查看一周课程时，可以直接看到上下课时间。\n给小鹭写反馈时，可以附上截图和录屏。\n改善了弱网下检查更新的体验。",channel)

@RunWith(AndroidJUnit4::class)
class StartupUpdateTest{
    @get:Rule val ui=createComposeRule()
    private fun waitForText(text:String){ui.waitUntil(8000){ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}}

    @Test fun defersWhileEditingAndDismissesOnce(){
        var available by mutableStateOf(false)
        var checks=0
        val vm=UpdateModel(app,true){checks++;sample(it)}
        ui.setContent{CampusTheme{StartupUpdateHost(vm,available)}}
        ui.waitUntil(5000){vm.stage==UpdateStage.Available}
        ui.onNodeWithText("立即更新").assertDoesNotExist()
        ui.runOnIdle{available=true}
        waitForText("立即更新")
        ui.onNodeWithText("稍后再说").performClick()
        ui.runOnIdle{vm.checkAtLaunch();vm.offerIfReady(true,true)}
        ui.onNodeWithText("立即更新").assertDoesNotExist()
        assertEquals(1,checks)
        assertNull(File(app.cacheDir,"updates").listFiles()?.firstOrNull{it.name=="a".repeat(64)+".apk"})
    }
    @Test fun offlineAndDisabledNeverPrompt(){
        var calls=0
        val offline=UpdateModel(app,true){calls++;error("offline")}
        val disabled=UpdateModel(app,false){calls++;sample(it)}
        val old=UpdateModel(app,true){sample(it).copy(code=BuildConfig.VERSION_CODE.toLong())}
        val noVersion=UpdateModel(app,true){null}
        ui.setContent{CampusTheme{for(vm in listOf(offline,disabled,old,noVersion))StartupUpdateHost(vm,true)}}
        ui.waitUntil(5000){offline.stage==UpdateStage.Offline&&old.stage==UpdateStage.Current&&noVersion.stage==UpdateStage.Current}
        assertEquals(UpdateStage.Idle,disabled.stage)
        assertEquals(1,calls)
        ui.onNodeWithText("立即更新").assertDoesNotExist()
    }
    @Test fun pendingManualOpenSharesRequest(){
        val result=CompletableDeferred<Unit>()
        var reads=0
        val vm=UpdateModel(app,true){reads++;result.await();sample(it)}
        ui.setContent{CampusTheme{StartupUpdateHost(vm,true)}}
        ui.waitUntil(4000){vm.stage==UpdateStage.Checking}
        ui.runOnIdle{vm.enterManualPage();result.complete(Unit)}
        ui.waitUntil(5000){vm.stage==UpdateStage.Available}
        ui.onNodeWithText("立即更新").assertDoesNotExist()
        assertEquals(1,reads)
    }
    @Test fun longNotesAndLargeFontsKeepActionsAccessible(){
        val vm=UpdateModel(app,true){sample(it).copy(notes=("功能说明内容很长，需要滚动才能读完。".repeat(13)+"\n").repeat(15)+"最后一行")}
        ui.setContent{
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,1.5f)){
                CampusTheme{StartupUpdateHost(vm,true)}
            }
        }
        waitForText("立即更新")
        ui.onNodeWithText("立即更新").assertIsDisplayed()
        ui.onNodeWithText("稍后再说").assertIsDisplayed()
        ui.onNodeWithText("最后一行").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("稍后再说").assertIsDisplayed()
        ui.onNodeWithText("稍后再说").performClick()
        ui.onNodeWithText("立即更新").assertDoesNotExist()
    }
    @Test fun metadataMustMatchCurrentInstallation(){
        val raw="""{"package":"demo","channel":"beta","available":true,"state":"live","code":52,"version":"0.5.2","bytes":50000,"sha256":"HASH"}""".replace("HASH","a".repeat(64))
        assertEquals("",descriptor(raw,"beta","demo",51)!!.notes)
        assertNull(descriptor(raw.replace("live","draft"),"beta","demo",51))
        assertNull(descriptor(raw.replace("live","retired"),"beta","demo",51))
        assertNull(descriptor(raw,"beta","demo",52))
        assertNull(descriptor(raw,"beta","demo",53))
        assertTrue(runCatching{descriptor(raw.replace("50000","500000000"),"beta","demo",51)}.isFailure)
        assertTrue(runCatching{descriptor(raw.replace("52,","52.5,"),"beta","demo",51)}.isFailure)
    }
}

@RunWith(AndroidJUnit4::class)
class StartupUpdateFeedTest{
    @get:Rule val ui=createEmptyComposeRule()
    private fun visible(text:String)=ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun waitForText(text:String){ui.waitUntil(25000){visible(text)}}
    private fun capture(name:String){
        ui.waitForIdle()
        val picture=checkNotNull(inst.uiAutomation.takeScreenshot())
        File(app.cacheDir,name).outputStream().use{check(picture.compress(Bitmap.CompressFormat.PNG,100,it))}
        picture.recycle()
    }
    @Test fun startupFromIsolatedFeed(){
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("startupUpdate")=="yes")
        check(BuildConfig.CAMPUS_API=="http://127.0.0.1:18781")
        val prefs=app.getSharedPreferences("update_preferences",Context.MODE_PRIVATE)
        val saved=prefs.getString("channel",null)
        try{
            prefs.edit().putString("channel","beta").apply()
            ActivityScenario.launch(MainActivity::class.java).use{scenario->
                waitForText("立即更新")
                ui.onNodeWithText("这次更新").assertExists()
                scenario.recreate()
                waitForText("立即更新")
                ui.onNodeWithText("稍后再说").performClick()
                scenario.recreate()
                ui.waitForIdle()
                assertFalse(visible("立即更新"))
                ui.onNodeWithText("我的").performClick()
                ui.onNodeWithText("检查更新").performScrollTo().performClick()
                waitForText("下载更新")
                ui.onNodeWithText("稳定版").performClick()
                waitForText("没有新版本")
                assertEquals("stable",prefs.getString("channel",null))
            }
            ActivityScenario.launch(MainActivity::class.java).use{scenario->
                ui.waitUntil(15000){
                    var current=false
                    scenario.onActivity{current=ViewModelProvider(it)[UpdateModel::class.java].stage==UpdateStage.Current}
                    current
                }
                assertFalse(visible("立即更新"))
            }
            prefs.edit().putString("channel","beta").apply()
            ActivityScenario.launch(MainActivity::class.java).use{scenario->
                waitForText("立即更新")
                ui.onNodeWithText("立即更新").assertIsDisplayed()
                capture("qa-update-offer.png")
                ui.onNodeWithText("立即更新").performClick()
                waitForText("新版本准备好了")
                capture("qa-update-ready.png")
                scenario.onActivity{assertEquals(UpdateStage.Ready,ViewModelProvider(it)[UpdateModel::class.java].stage)}
                ui.onNodeWithText("稍后再说").performClick()
                ui.onNodeWithText("我的").assertExists()
            }
        }finally{prefs.edit().putString("channel",saved).apply()}
    }
}
