package cn.gdmuayn.core

import kotlin.test.*

class TimetableTest{
    private val term=Term(2026,1)
    private val sample="""{"kbList":[{"kcmc":"示例课","xnm":"2026","xqm":"3","xh":"demo","xqj":"3","jcs":"3-4","cdmc":"实验楼","zcd":"1-8周(单),10周"}]}"""
    @Test fun oddAndSingle(){
        val item=parseTimetable(term,sample).rows.single()
        assertEquals(setOf(1,3,5,7,10),item.index)
        assertTrue(item.on(102,100))
        assertFalse(item.on(109,100))
        assertEquals(3,item.first)
        assertEquals(4,item.last)
    }
    @Test fun evenWeeks(){assertEquals(setOf(2,4,6,9),teachingWeeks("第1–6周（双），第9周"))}
    @Test fun invalidRangesNotInvented(){listOf("","5-1","1-76周","第1周,部分","机动").forEach {assertTrue(teachingWeeks(it).isEmpty())}}
    @Test fun unknownWeekStillVisible(){
        val row=parseTimetable(term,sample.replace("1-8周(单),10周","另行通知")).rows.single()
        assertEquals("另行通知",row.weeks);assertTrue(row.index.isEmpty())
    }
    @Test fun wrongTerm(){assertFailsWith<GradeIssue>{parseTimetable(Term(2026,2),sample)}}
    @Test fun wrongIdentity(){assertFailsWith<GradeIssue>{parseTimetable(term,sample.replace("\"kbList\"","\"xh\":\"other\",\"kbList\""))}}
    @Test fun invalidData(){listOf("<html>","{}","""{"kbList":"bad"}""",sample.replace("3-4","")).forEach{assertFailsWith<GradeIssue>{parseTimetable(term,it)}}}
    @Test fun noRecords(){assertEquals(0,parseTimetable(term,"""{"kbList":[]}""").rows.size)}
}
