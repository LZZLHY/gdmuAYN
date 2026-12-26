package cn.gdmuayn.campus

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.gdmuayn.core.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimetableDeviceTest {
    @Test fun isolatedTablePreservesOnFailureAndClearsOnLogout(){
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampusApplication
        val t=Term(2026,1)
        val response="""{"xsxx":{"xh":"mockStudent"},"kbList":[{"kcmc":"示例实验","jcs":"3-4","xqj":"1","zcd":"1-8周(单)","cdmc":"示例楼","xh":"mockStudent"}]}"""
        Assume.assumeTrue(android.os.Build.MODEL.contains("sdk_gphone") && !app.account.saved.value && app.classes.cached.value==null)
        runBlocking {withContext(Dispatchers.Main){
            app.classes.fetch(t){s,fields->
                assertEquals(Source.TIMETABLE,s)
                assertEquals(mapOf("xnm" to "2026","xqm" to "3"),fields)
                response
            }
            val before=SchoolTimetable(app).cached.value
            assertEquals("示例实验",before?.timetable?.rows?.single()?.course)
            assertFalse(app.getSharedPreferences("class-list-v1",0).getString("data","")!!.contains("mockStudent"))
            app.classes.fetch(t){_,_->"""{"kbList":[]}"""}
            app.classes.fetch(t){_,_->throw GradeIssue(Reason.NETWORK)}
            assertEquals(before,SchoolTimetable(app).cached.value)
            app.account.clear()
            assertNull(SchoolTimetable(app).cached.value)
        }}
    }
}
