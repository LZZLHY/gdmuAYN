package cn.gdmuayn.campus

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import cn.gdmuayn.core.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.*
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class CompanionTest {
 @get:Rule val ui=createAndroidComposeRule<MainActivity>()
 @Test fun accountAndSettings(){
    ui.onNodeWithText("我的").performClick()
    ui.onNodeWithText("校区与作息").performScrollTo().performClick()
    ui.onNodeWithText("东莞校区").assertExists()
    ui.onNodeWithText("湛江校区").assertExists()
    ui.onNodeWithContentDescription("返回").performClick()
    ui.onNodeWithText("检查更新").performScrollTo().performClick()
    ui.onNodeWithText("稳定版").assertExists()
    ui.onNodeWithText("测试版").assertExists()
 }
 @Test fun examTableInMemory(){
    val exams=parseExams(JSONArray("""[["示例","2026-11-12 09:00-10:40","实验楼"],["未知","时间待定",""]]"""))
    assertEquals(1,exams.size);assertEquals(540,exams[0].from);assertEquals(640,exams[0].until)
 }
 @Test fun dataContract(){
    val raw="""{"available":true,"package":"cn.gdmuayn.campus.debug","channel":"beta","version":"0.2.1","code":21,"bytes":4096,"sha256":"HASH","notes":"示例"}""".replace("HASH","a".repeat(64))
    assertNull(descriptor(raw,"beta",BuildConfig.APPLICATION_ID,21))
    assertEquals(21L,descriptor(raw,"beta",BuildConfig.APPLICATION_ID,20)?.code)
    assertTrue(runCatching{descriptor(raw,"stable",BuildConfig.APPLICATION_ID,20)}.isFailure)
    assertTrue(runCatching{descriptor(raw,"beta","wrong.package",20)}.isFailure)
 }
 @Test fun updateDownloadAndCorruptionCheck(){
    Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("testUpdate")=="yes")
    val ctx=ui.activity.applicationContext
    runBlocking {
        val m=requireNotNull(PackageUpdate.check("beta"))
        val apk=PackageUpdate.download(ctx,m){}
        try{
            PackageUpdate.validate(ctx,apk,m)
            assertTrue(runCatching{PackageUpdate.validate(ctx,apk,m.copy(digest="0".repeat(64)))}.isFailure)
            assertTrue(runCatching{PackageUpdate.validate(ctx,apk,m.copy(code=m.code+1))}.isFailure)
            assertTrue(runCatching{PackageUpdate.validate(ctx,apk,m.copy(bytes=apk.length()+1))}.isFailure)
        }finally{apk.delete()}
    }
 }
 @Test fun previewWeekGrid(){
    val app=ui.activity.application as CampusApplication
    Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("preview")=="yes" && app.classes.cached.value==null&&!app.account.saved.value)
    val table="""{"kbList":[{"kcmc":"生理学实验","jcs":"3-4","xqj":3,"zcd":"1-8周","cdmc":"实验楼305"},{"kcmc":"医学英语","jcs":"1-2","xqj":1,"zcd":"1-8周","cdmc":"A204"}]}"""
    val before=app.calendar.current.value
    try{
        ui.runOnIdle {app.calendar.save(before.copy(monday=null,academicTerm=null))}
        runBlocking { app.classes.fetch(currentTerm()){_,_->table} }
        ui.onNodeWithText("课表").performClick()
        ui.onNodeWithText("第 1 周").assertExists()
        ui.onNodeWithText("下周").performClick()
        ui.onNodeWithText("第 2 周").assertExists()
        ui.onNodeWithContentDescription("生理学实验 第3-4节").performClick()
        ui.onNodeWithContentDescription("课程详情").performScrollTo().performClick()
        ui.onNodeWithText("教学周次").assertExists()
    }finally{ui.runOnIdle{app.classes.clear();app.calendar.save(before)}}
 }
}
