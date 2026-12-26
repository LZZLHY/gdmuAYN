package cn.gdmuayn.campus

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.gdmuayn.core.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.runner.RunWith
import java.time.LocalDate

/** Explicit opt-in by the GdmuQA-only preview script. No real account and no backend calls. */
@RunWith(AndroidJUnit4::class)
class PreviewFixtures {
    @Test fun fillDemoOnly() {
        val args=InstrumentationRegistry.getArguments()
        val phase=args.getString("demo")
        Assume.assumeTrue(phase in listOf("load","unload") && android.os.Build.MODEL.contains("sdk_gphone"))
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampusApplication
        check(!ctx.account.saved.value && ctx.classes.cached.value?.timetable?.rows.orEmpty().all{it.teacher=="演示教师"})
        val now=now()
        val date=now.toLocalDate()
        val monday=date.minusDays(date.dayOfWeek.value-1L)
        runBlocking {
            if(phase=="unload"){
                ctx.classes.clear();ctx.calendar.clear();return@runBlocking
            }
            val data=JSONArray()
            fun lesson(name:String,day:Int,sections:String,room:String,week:String="1-16周"){
                data.put(JSONObject().put("kcmc",name).put("xqj",day).put("jcs",sections)
                    .put("cdmc",room).put("xm","演示教师").put("zcd",week))
            }
            lesson("系统解剖学",1,"1-2","A101")
            lesson("医学英语",3,"1-2","A204")
            lesson("体育",2,"6-7","田径场")
            lesson("生理学",1,"3-4","B211")
            lesson("组织学",2,"1-2","B208")
            lesson("医学英语",5,"1-2","A204","2-16双周")
            lesson("生理学实验",3,"3-4","实验楼305")
            lesson("系统解剖学",4,"3-4","A101")
            lesson("医学统计学",3,"6-7","B302")
            lesson("医学统计学",1,"8-9","B302")
            lesson("组织学实验",5,"6-8","A305")
            lesson("生理学",4,"8-9","B211")
            lesson("医学伦理学",2,"10-11","C312","1-7周")
            lesson("病理学",5,"10-11","A311","1-15单周")
            lesson("药理学",6,"1-2","A201")
            lesson("免疫学",6,"3-4","B209")
            lesson("小组讨论",6,"10-11","研讨室")
            val times=listOf(480,530,585,635,685,870,920,970,1020,1170,1220,1270)
            ctx.calendar.save(CampusCalendar("东莞校区",monday.minusWeeks(5).toEpochDay(),times.mapIndexed{i,x->i+1 to Bell(x,x+40)}.toMap(),currentTerm()))
            val response=JSONObject().put("kbList",data).toString()
            check(ctx.classes.fetch(currentTerm()){_,_->response}.startsWith("已同步"))
            check(SchoolTimetable(ctx).cached.value?.timetable?.rows?.size==17)
        }
    }
}
