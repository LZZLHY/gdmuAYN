package cn.gdmuayn.core

import kotlin.test.*
import kotlin.coroutines.*

class RuleTest {
    private val term=Term(2026,1)
    private val course="""{"kcmc":"示例","xh":"demo","jxb_id":"A","kch":"C","xh_id":"opaqueA","cj":"82","xqm":"3"}"""
    private val b=course.replace("opaqueA","opaqueB").replace("\"A\"","\"B\"")
    private val p="""{"xh_id":"demo","jxb_id":"A","xmblmc":"平时成绩","xmcj":"90","xmbl":"30"}"""
    private fun page(vararg records:String) = """{"items":[RECORDS]}""".replace("RECORDS",records.joinToString(","))
    private fun query(main:String,parts:String=page(),detail:String="{}",q:Term=term):Transcript {
        var result:Result<Transcript>?=null
        val block:suspend ()->Transcript = { GradeReader({ source,_ ->
            val raw=when(source){ Source.LIST->main; Source.PARTS->parts; Source.DETAIL->detail; else->error("Unexpected request") }
            checkReply(200,raw)
            raw
        }).read(q) }
        block.startCoroutine(object:Continuation<Transcript>{
            override val context=EmptyCoroutineContext
            override fun resumeWith(value:Result<Transcript>){result=value}
        })
        return result!!.getOrThrow()
    }
    @Test fun rowLocalIdentity() {
        val result=query(page(course,b),page(p))
        assertEquals(listOf("90","—"),result.marks.map { it.points("平时分") })
    }
    @Test fun zeroScore() {assertEquals("0",query(page(course),page(p.replace("90","0"))).marks.single().points("平时分"))}
    @Test fun noInference(){assertNull(part("平时分","30%"));assertEquals("",part("实验（40%）","")?.score)}
    @Test fun conflict(){assertEquals("有冲突",query(page(course),page(p,p.replace("90","91"))).marks.single().points("平时分"))}
    @Test fun equivalent(){assertEquals("90",query(page(course),page(p,p.replace("90","90.0"))).marks.single().points("平时分"))}
    @Test fun wrongStudent(){assertEquals("—",query(page(course),page(p.replace("demo","other"))).marks.single().points("平时分"))}
    @Test fun mixedStudents(){assertEquals(Reason.IDENTITY,assertFailsWith<GradeIssue>{query(page(course,b.replace("demo","other")))}.reason)}
    @Test fun noSharedIdentity(){assertFailsWith<GradeIssue>{query(page(course,b).replace("demo",""))}}
    @Test fun wrongTerm(){assertFailsWith<GradeIssue>{query(page(course),q=Term(2026,2))}}
    @Test fun matchingYearLabel(){assertEquals("82",query(page(course.replace("\"3\"","\"2026-2027学年第1学期\""))).marks.single().total)}
    @Test fun differentSemesterPart(){assertEquals("—",query(page(course),page(p.replace("{","""{"xqm":12,"""))).marks.single().points("平时分"))}
    @Test fun repeatedNames(){assertTrue(query(page(course,b),page(p.replace("jxb_id","kcmc").replace("A","示例"))).marks.all { it.points("平时分")=="—" })}
    @Test fun forbidden(){val t=query(page(course),"没有访问权限");assertEquals("82",t.marks.single().total);assertTrue("未授权" in t.note)}
    @Test fun expired(){assertEquals(Reason.SIGN_IN,assertFailsWith<GradeIssue>{query(page(course),"<html>统一身份认证")}.reason)}
    @Test fun authStatuses(){listOf(302,401,901).forEach { assertEquals(Reason.SIGN_IN,assertFailsWith<GradeIssue>{checkReply(it,"")}.reason) }}
    @Test fun malformed(){assertFailsWith<GradeIssue>{query("""{"invalid":true}""")}}
    @Test fun empty(){assertTrue(query(page()).marks.isEmpty())}
    @Test fun nested(){val c=course.replace("{","""{"cjfxList":[{"name":"实验","score":76}],""");assertEquals("76",query(page(c)).marks[0].points("实验"))}
    @Test fun composition(){val c=course.replace("{","""{"cjfxzh":"平时成绩（35%）：84；期末成绩（65%）",""");val m=query(page(c)).marks[0];assertEquals("84",m.points("平时分"));assertEquals("—",m.points("期末分"))}
    @Test fun decimalAndWords(){assertEquals("合格",query(page(course.replace("82","合格"))).marks[0].total)}
    @Test fun duplicatePages(){assertFailsWith<GradeIssue>{query(page(course).replace("{\"items\"","{\"totalResult\":2,\"items\""))}}
    private val lesson=Meeting(1,"实验","实验楼","实验",100,480,560,2,3)
    @Test fun alternatingWeeks(){assertTrue(lesson.on(114));assertFalse(lesson.on(107));assertFalse(lesson.on(142))}
    @Test fun nextAfterEnd(){assertEquals(114L,nextMeeting(listOf(lesson),100,560)?.date);assertNull(nextMeeting(listOf(lesson),128,560))}
    @Test fun overlappingWeeks(){assertFalse(lesson.clashes(lesson.copy(day=107)));assertTrue(lesson.clashes(lesson.copy(day=114)));assertFalse(lesson.clashes(lesson.copy(from=560,until=620)))}
    @Test fun time(){assertEquals(540,parseClock("9：00"));assertNull(parseClock("25:00"));assertNull(parseClock("09:61"));assertEquals("08:30",clockText(510))}
}
