package cn.gdmuayn.core
import kotlin.test.*

class SchoolHoursTest {
    private val first="""{"jcmc":"1","qssj":"08:00","jssj":"08:40"}"""
    private val second="""{"jcmc":2,"qssj":"08:50","jssj":"09:30"}"""
    private val t=Term(2026,1)
    private val a=ClassPeriod("示例","楼","示例",1,"1-2","1-2周",1,2,campusKey="dg",campusLabel="东莞校区")
    private val b=a.copy(campusKey="zj",campusLabel="湛江校区")
    private val dg=parseDayHours("[$second,$first]")
    private val zj=mapOf(1 to Bell(460,500),2 to Bell(510,550))
    @Test fun schoolOrderIsNotAnIndex(){assertEquals(Bell(480,520),dg[1]);assertEquals(Bell(530,570),dg[2])}
    @Test fun invalidClock(){for(s in listOf("25:00","12:70","08:85","09:00","error"))assertTrue(parseDayHours("["+first.replace("08:00",s)+"]").isEmpty())}
    @Test fun rejectDuplicateHolesAndOverlap(){
        for(s in listOf("[$first,$first]","[$second]","[$first,"+second.replace("08:50","08:35")+"]","{}","[]","<html>"))assertTrue(parseDayHours(s).isEmpty())
    }
    @Test fun twoCampusesHaveDifferentClocks(){
        val table=Timetable(t,listOf(a,b),0).withHours(mapOf("dg" to dg,"zj" to zj))
        assertEquals(listOf(480,460),table.rows.map{it.fromMinute})
        assertEquals(listOf(570,550),table.rows.map{it.untilMinute})
        val cal=CampusCalendar("东莞校区",0L,dg,t)
        assertEquals(4,cal.meetings(table).size)
        assertNull(cal.time(b))
    }
    @Test fun campusMissingNoBorrow(){
        val table=Timetable(t,listOf(a,b),0).withHours(mapOf("dg" to dg),dg)
        assertNull(table.rows.last().fromMinute)
        assertEquals(480,table.rows.first().fromMinute)
    }
    @Test fun noFirstSyncNotification(){
        val raw=Timetable(t,listOf(a),0)
        val before=raw.withHours(mapOf("dg" to dg))
        assertTrue(changes(raw,before).isEmpty())
        assertEquals(1,changes(before,raw.withHours(mapOf("dg" to zj))).size)
    }
    @Test fun endOfTermStopsUpcoming(){
        val cal=CampusCalendar("东莞校区",100L,dg,t,106L)
        assertNull(cal.week(107))
        assertEquals(1,cal.meetings(Timetable(t,listOf(a),0)).size)
    }
    @Test fun theWeekBeforeWeekOneIsNotAClass(){
        val cal=CampusCalendar(monday=100L,academicTerm=t)
        assertNull(cal.week(99));assertEquals(1,cal.week(100));assertEquals(16,cal.week(210))
    }
    @Test fun lunchBreakIsNotClassTime(){
        val slots=mapOf(5 to Bell(685,725),6 to Bell(870,910))
        val r=a.copy(first=5,last=6,sections="5-6",weeks="1周")
        val cal=CampusCalendar("东莞校区",100L,slots,t)
        val all=cal.meetings(Timetable(t,listOf(r),0))
        assertEquals(listOf(685,870),all.map{it.from})
        assertEquals(870,nextMeeting(all,100,750)?.meeting?.from)
        assertEquals(2,all.map{it.id}.distinct().size)
    }
    @Test fun parseRowBinding(){
        val payload="""{"xsxx":{"XNM":2026,"XQM":3},"kbList":[{"xqh_id":"code_1","xqmc":"东莞校区","kcmc":"样例","xqj":1,"jcs":"1-2","zcd":"1-16周"}]}"""
        val row=parseTimetable(t,payload).rows.single()
        assertEquals("东莞校区",row.campusLabel);assertEquals("code_1",row.campusKey)
        assertFailsWith<GradeIssue>{parseTimetable(t,payload.replace("2026","2025"))}
    }
}
