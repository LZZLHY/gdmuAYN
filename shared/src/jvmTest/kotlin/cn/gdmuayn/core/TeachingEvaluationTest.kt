package cn.gdmuayn.core

import kotlin.test.*
import kotlin.coroutines.*

class TeachingEvaluationTest {
    private fun row(person:String,code:String="-1",label:String="未评",teacherRef:String="ref",type:String="01",term:String="3")=
        """{"xnm":"2026","xqm":"$term","kch_id":"course","jxb_id":"group","jgh_id":"$teacherRef","xsdm":"$type","pjmbmcb_id":"form","kcmc":"示例课","jzgmc":"$person","xsmc":"实验","tjzt":"$code","tjztmc":"$label","sfcjlrjs":"0"}"""
    private fun board(vararg pages:String,pending:Int=1,saved:Int=0,done:Int=0,total:Int=pending+saved+done):EvaluationBoard{
        var result:Result<EvaluationBoard>?=null
        val read:suspend ()->EvaluationBoard={ evaluationBoard({p->
            val rows=pages.getOrNull(p-1).orEmpty()
            """{"items":[$rows],"totalResult":$total}"""
        },{"""{"tjgs":"$done","bcgs":"$saved","wpgs":"$pending"}"""}) }
        read.startCoroutine(object:Continuation<EvaluationBoard>{
            override val context=EmptyCoroutineContext
            override fun resumeWith(r:Result<EvaluationBoard>){result=r}
        })
        return result!!.getOrThrow()
    }
    @Test fun longReferencesAreNotTeacherIdentity(){
        val a=board(row("甲",teacherRef="a".repeat(256))).tasks.single()
        val b=board(row("甲",teacherRef="b".repeat(256))).tasks.single()
        assertTrue(a.sameTarget(b));assertEquals(a.id,b.id);assertNotEquals(a.queryFields(),b.queryFields())
    }
    @Test fun allDoneNeverShowsBatch(){
        val data=board(row("甲","1","提交"),pending=0,done=1)
        assertTrue(data.complete);assertTrue(data.batch.isEmpty())
        assertFails{data.selections(setOf(data.tasks.single().id))}
    }
    @Test fun sameCourseDifferentTeacherAndType(){
        val data=board(row("甲")+","+row("乙"),row("甲",type="02"),pending=3)
        assertTrue(data.verified);assertEquals(3,data.batch.size);assertEquals(3,data.batch.map{it.id}.distinct().size)
    }
    @Test fun duplicatedRecordNotSafe(){
        val data=board(row("甲"),row("甲",teacherRef="another"),pending=2)
        assertFalse(data.verified);assertTrue(data.batch.isEmpty())
    }
    @Test fun submittedAndSavedExcluded(){
        val data=board(listOf(row("甲"),row("乙","0","保存"),row("丙","1","提交")).joinToString(","),saved=1,done=1)
        assertEquals("甲",data.batch.single().instructor)
        assertFails{data.selections(data.tasks.map{it.id}.toSet())}
    }
    @Test fun partialIsNotComplete(){
        assertFalse(board(row("甲"),pending=2).verified)
        assertFalse(board("",pending=0).complete)
        assertFalse(board(row("甲","1","提交"),pending=1).verified)
    }
    @Test fun mixedTermsAndUnknownStatus(){
        assertTrue(board(row("甲"),row("乙",term="12"),pending=2).batch.isEmpty())
        assertTrue(board(row("甲","1","未评")).batch.isEmpty())
        assertFalse(board(row("甲","7","处理中")).verified)
    }
    @Test fun tooLongOrMissingReferences(){
        assertFalse(board(row("甲",teacherRef="a".repeat(513))).verified)
        assertFalse(board(row("甲",teacherRef="")).verified)
    }
    @Test fun chooseByMeaningNotOrder(){
        val q=EvalQuestion("讲解条理",listOf("差","优秀","一般","良好"))
        assertEquals(1,q.best)
        assertEquals(2,q.copy(choices=q.choices.reversed()).best)
        assertNull(q.copy(title="是否存在迟到").best)
        assertNull(q.copy(title="教学内容是否混乱").best)
        assertNull(q.copy(title="指标 5").best)
        assertNull(q.copy(choices=listOf("1","2","3")).best)
        assertNull(q.copy(choices=listOf("优秀","优秀","良好","一般","差")).best)
    }
    @Test fun manualChoiceAndUnsupportedSurvive(){
        val m=board(row("甲")).batch.single()
        val q=EvalQuestion("讲解条理",listOf("差","优秀","一般","良好"))
        val sheet=LocalEvaluation(m,listOf(q,q.copy(chosen=0),q.copy(choices=listOf("是","否"))),1)
        val filled=sheet.highestOnly()
        assertEquals(listOf(1,0,null),filled.questions.map{it.chosen})
        assertEquals(2,filled.outstanding)
        assertEquals(3,filled.change(0,3).questions[0].chosen)
        assertEquals(null,sheet.questions[0].chosen)
        assertEquals(sheet.questions,sheet.copy(restriction="人工确认").highestOnly().questions)
        assertEquals(sheet.questions,sheet.copy(task=m.copy(state=EvalState.SENT)).highestOnly().questions)
    }
}
