package cn.gdmuayn.campus

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.gdmuayn.core.*
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimeIntegrationTest {
    private val t=Term(2026,1)
    private fun calendar():String {
        val digits=listOf("一","二","三","四","五","六","日")
        val start=LocalDate.of(2026,8,31)
        val days=(0..41).map{start.plusDays(it.toLong())}
        val cols=days.groupBy{it.monthValue to ((it.toEpochDay()-start.toEpochDay())/7)}.entries.toList()
        val months=cols.groupBy{it.key.first}
        return buildString{
            append("<div id='xlyq'><table><thead><tr><th rowspan=3>学期</th><th>2026-2027学年1学期(2026-08-31至2026-10-11)</th></tr>")
            append("<tr>");for((m,v)in months)append("<th colspan='"+v.size+"'>"+m+"月</th>");append("</tr><tr>")
            for(c in cols)append("<th>"+c.key.second+"</th>")
            append("</tr></thead><tbody>")
            for(i in digits.indices){
                append("<tr><td>"+digits[i]+"</td>")
                for(c in cols)append("<td>"+(c.value.singleOrNull{it.dayOfWeek.value==i+1}?.dayOfMonth?:"")+"</td>")
                append("</tr>")
            }
            append("</tbody></table></div>")
        }
    }
    @Test fun schoolCalendarAcrossMonths(){
        val dates=parseTermDates(calendar(),t)
        assertEquals(LocalDate.of(2026,9,7).toEpochDay(),dates?.monday)
        assertEquals(LocalDate.of(2026,10,11).toEpochDay(),dates?.lastDay)
        assertNull(parseTermDates(calendar(),Term(2026,2)))
        assertNull(parseTermDates(calendar().replaceFirst("<td>7</td>","<td>8</td>"),t))
        assertNull(parseTermDates("<html>认证</html>",t))
    }
    @Test fun onlyUseCurrentCampusAndCache(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampusApplication
        Assume.assumeTrue(!ctx.account.saved.value&&ctx.classes.cached.value==null&&android.os.Build.MODEL.contains("sdk_gphone"))
        val rows="""{"kbList":[{"xqh_id":"code_a","xqmc":"东莞校区","kcmc":"样例","xqj":1,"jcs":"1-2","zcd":"1-5周"}]}"""
        val clocks="""[{"jcmc":1,"qssj":"08:00","jssj":"08:40"},{"jcmc":2,"qssj":"08:50","jssj":"09:30"}]"""
        try{
            runBlocking {
                ctx.classes.fetch(t){s,p->when(s){
                    Source.TIMETABLE->rows
                    Source.BELLS->{assertEquals(mapOf("xnm" to "2026","xqm" to "3","xqh_id" to "code_a"),p);clocks}
                    Source.TERM_CALENDAR->calendar()
                    else->error("unexpected")
                }}
                val cached=SchoolTimetable(ctx).cached.value!!
                assertEquals(1,cached.timedCount)
                assertEquals(2,cached.hours["code_a"]?.slots?.size)
                val current=CampusCalendar().resolved(cached)
                assertEquals(5,current.meetings(cached.timetable).size)
                assertEquals("08:00 – 09:30",current.time(cached.timetable.rows.single())?.text)
                ctx.classes.fetch(t){s,_->if(s==Source.TIMETABLE)rows else throw GradeIssue(Reason.NETWORK)}
                assertTrue(ctx.classes.cached.value!!.restoredHours)
                assertEquals(1,ctx.classes.cached.value!!.timedCount)
                assertEquals(cached.dates,ctx.classes.cached.value!!.dates)
            }
        }finally{ctx.classes.clear()}
    }
    @Test fun onlyCompleteExams(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampusApplication
        Assume.assumeTrue(!ctx.account.saved.value&&ctx.exams.items.value.isEmpty()&&android.os.Build.MODEL.contains("sdk_gphone"))
        val row="""{"xnm":2026,"xqm":3,"xh":"demo","kssj":"2026-12-28(09:00-10:40)","kcmc":"测试课程","cdmc":"示例地点"}"""
        val data="""{"items":[$row],"totalResult":1}"""
        val other=row.replace("demo","someone")
        try{
            runBlocking {
                ctx.exams.refresh(t){_,_->data}
                val one=ctx.exams.items.value.single()
                assertEquals(540,one.from);assertEquals(640,one.until)
                for(bad in listOf(data.replace("09:00","待确定"),data.replace("2026","2025"),"""{"items":[],"totalResult":0}""","""{"items":[$row,$other],"totalResult":2}""")){
                    ctx.exams.refresh(t){_,_->bad}
                    assertEquals(one,ctx.exams.items.value.single())
                }
            }
        }finally{ctx.exams.clear()}
    }
}
