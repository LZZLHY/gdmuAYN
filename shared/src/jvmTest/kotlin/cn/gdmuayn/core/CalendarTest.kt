package cn.gdmuayn.core

import kotlin.test.*
class CalendarTest {
    private val t=Term(2026,1)
    private val classA=ClassPeriod("实验","A楼","示例",3,"3-4","1-5单周",3,4)
    private val table=Timetable(t,listOf(classA),0)
    private val cal=CampusCalendar("东莞校区",100L,mapOf(3 to Bell(600,645),4 to Bell(655,700)),t)
    @Test fun withoutSetup(){assertTrue(CampusCalendar().meetings(table).isEmpty());assertNull(cal.copy(bells=emptyMap()).time(classA))}
    @Test fun dates(){assertEquals(listOf(102L,116L,130L),cal.meetings(table).map{it.day});assertEquals(Bell(600,700),cal.time(classA))}
    @Test fun academicTerm(){assertTrue(cal.copy(academicTerm=Term(2026,2)).meetings(table).isEmpty());assertNull(cal.week(99));assertEquals(2,cal.week(107))}
    @Test fun officialBeforePersonal(){assertEquals(Bell(610,690),cal.time(classA.copy(fromMinute=610,untilMinute=690)))}
    @Test fun noInventedClock(){assertTrue(schoolBellMap("""{"jcList":[{"jc":1,"kssj":"08:00","jssj":"08:45"},{"jc":2,"kssj":"08:15","jssj":"09:30"}]}""").isEmpty())}
    @Test fun parseBells(){assertEquals(Bell(480,525),schoolBellMap("""{"jcList":[{"jc":1,"kssj":"08:00","jssj":"08:45"}]}""")[1])}
    @Test fun roomChange(){val diff=changes(table,table.copy(rows=listOf(classA.copy(place="B楼"))));assertEquals(1,diff.size);assertTrue("A楼" in diff.first()&&"B楼" in diff.first())}
    @Test fun baseline(){assertTrue(changes(null,table).isEmpty());assertTrue(changes(table,table).isEmpty())}
}
