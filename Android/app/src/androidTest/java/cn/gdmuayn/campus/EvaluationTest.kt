package cn.gdmuayn.campus

import androidx.compose.ui.test.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.gdmuayn.core.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EvaluationTest {
    @get:Rule val ui=createComposeRule()

    private fun mockForm(allow:Boolean=true,owner:String="demo",readOnly:Boolean=false):String{
        val labels=listOf("一般","良好","优秀","差")
        return buildString{
            append("<form id='ajaxForm1'><input id='sfyxmf' type='hidden' value='")
            append(if(allow)"1" else "0")
            append("'><input type='hidden' name='jgh_id' value='$owner'><div class='panel-pjdx'>")
            for(group in 0..3){
                append("<table class='table table-xspj'><tbody>")
                for(i in 1..(if(group==1)4 else 3)){
                    append("<tr class='tr-xspj 2'><td><span class='red'>*</span>教学内容 $group.$i</td><td>")
                    if(readOnly)append("<span>已答</span>")else for((k,v)in labels.withIndex()){
                        val flag=if(group==0&&i==1&&k==1)" checked" else ""
                        append("<label><input class='input-xspj' type='radio' name='q-$group-$i' value='$k'$flag>$v</label>")
                    }
                    append("</td></tr>")
                }
                append("</tbody></table>")
            }
            append("</div></form>")
        }
    }
    @Test fun formRulesAndReadonly(){
        val task=runBlocking{ExampleEvaluations().list()}.tasks.first().copy(requestTeacher="demo")
        val sheet=readEvaluationSheet(task,mockForm()).highestOnly()
        assertEquals(13,sheet.questions.size)
        assertEquals(13,sheet.picked)
        assertEquals(1,sheet.questions.first().chosen)
        assertTrue(sheet.questions.drop(1).all{it.chosen==2})
        assertFalse(readEvaluationSheet(task,mockForm(false)).canSuggest)
        assertFalse(readEvaluationSheet(task,mockForm(owner="someone")).canSuggest)
        assertFalse(readEvaluationSheet(task,mockForm().replace("id='sfyxmf'","id='unknown'")).canSuggest)
        val submitted=readEvaluationSheet(task.copy(state=EvalState.SENT),mockForm(readOnly=true))
        assertEquals(13,submitted.questions.size);assertFalse(submitted.canSuggest);assertEquals(0,submitted.picked)
        val unknown=readEvaluationSheet(task,"<div>未开放</div>")
        assertFalse(unknown.canSuggest)
    }
    @Test fun freshValuesForSameTask(){
        val source=object:EvaluationSource{
            var revision=0
            val used=mutableListOf<String>()
            override suspend fun list():EvaluationBoard{
                revision++
                return EvaluationBoard(ExampleEvaluations().list().tasks.map{ it.copy(requestTeacher="v"+revision) },true)
            }
            override suspend fun form(task:EvaluationTask):LocalEvaluation{
                used+=task.requestTeacher
                return readEvaluationSheet(task,mockForm(owner=task.requestTeacher))
            }
        }
        val c=EvaluationController()
        runBlocking{
            c.reload(source);c.prepare(source,0)
            assertEquals(listOf("v2","v2","v2"),source.used)
            assertEquals(3,c.drafts.size)
            val sheet=c.drafts.values.first()
            c.edit(sheet,1,3);c.prepare(source,0)
            assertEquals(3,c.drafts[sheet.task.id]!!.questions[1].chosen)
            assertEquals("v3",c.drafts[sheet.task.id]!!.task.requestTeacher)
            c.forget()
            assertTrue(c.drafts.isEmpty()&&c.chosen.isEmpty()&&c.board==null)
        }
    }
    @Test fun changedListOrExpiredStopsBeforeMoreReads(){
        val source=object:EvaluationSource{
            var phase=0
            var reads=0
            override suspend fun list():EvaluationBoard{
                val items=ExampleEvaluations().list().tasks
                return EvaluationBoard(if(phase==0)items else items.drop(1),true)
            }
            override suspend fun form(task:EvaluationTask):LocalEvaluation{
                reads++
                throw GradeIssue(Reason.SIGN_IN)
            }
        }
        runBlocking{
            val c=EvaluationController()
            c.reload(source);source.phase=1;c.prepare(source,0)
            assertEquals(0,source.reads);assertTrue(c.drafts.isEmpty());assertNull(c.board)
            c.reload(source);c.prepare(source,0)
            assertEquals(1,source.reads);assertTrue(c.expired);assertNull(c.board);assertTrue(c.drafts.isEmpty())
        }
    }

    @Test fun returningFromSchoolRechecksOneTaskAndKeepsOthers(){
        val demo=ExampleEvaluations()
        var sent=false
        var owner="one"
        val source=object:EvaluationSource{
            override suspend fun list():EvaluationBoard{
                val rows=demo.list().tasks.mapIndexed{i,t->
                    if(sent&&i==0)t.copy(state=EvalState.SENT,statusCode="1")else t
                }
                return EvaluationBoard(rows,true,"",EvaluationOwner(owner))
            }
            override suspend fun form(task:EvaluationTask)=demo.form(task)
        }
        runBlocking{
            val c=EvaluationController()
            c.reload(source);c.prepare(source,0)
            val first=c.chosen.first()
            c.target=first;c.reload(source)
            assertTrue(c.feedback.contains("未评"));assertEquals(3,c.drafts.size)
            sent=true;c.reload(source)
            assertEquals(1,c.board!!.sent);assertFalse(first in c.chosen);assertNull(c.target)
            assertEquals(2,c.drafts.size);assertTrue(c.feedback.contains("确认"))
            owner="two";c.reload(source)
            assertNull(c.board);assertTrue(c.drafts.isEmpty());assertTrue(c.problem.contains("身份"))
        }
    }
    @Test fun leavingDuringLoadCannotRestoreTheOldBoard(){
        runBlocking{
            val c=EvaluationController()
            val start=CompletableDeferred<Unit>()
            val finish=CompletableDeferred<Unit>()
            val source=object:EvaluationSource by ExampleEvaluations(){
                override suspend fun list():EvaluationBoard{
                    start.complete(Unit);finish.await()
                    return ExampleEvaluations().list()
                }
            }
            val job=launch{c.reload(source)}
            start.await();c.forget();finish.complete(Unit);job.join()
            assertTrue(job.isCancelled);assertNull(c.board);assertTrue(c.busy.isEmpty())
        }
    }
    @Test fun selectionPreservesOthersAndSkipsManual(){
        val c=EvaluationController()
        val source=ExampleEvaluations()
        runBlocking{
            c.reload(source)
            val middle=c.board!!.tasks[1]
            c.select(middle.id);c.prepare(source,0)
            assertEquals(2,c.drafts.size);assertFalse(c.drafts.containsKey(middle.id))
            assertEquals(1,c.drafts.values.last().outstanding)
            assertEquals("优秀",c.drafts.values.first().questions.first().let{it.choices[it.chosen!!]})
            c.resetDrafts();assertTrue(c.drafts.isEmpty())
        }
    }

    @Test fun previewChangeAndUndo(){
        val source=ExampleEvaluations()
        val controller=EvaluationController()
        var exit=false
        ui.setContent{CampusTheme{EvaluationScreen(controller,source,exitDemo={exit=true})}}
        ui.waitUntil(6000){ui.onAllNodesWithText("取消全选").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("取消全选").performClick()
        ui.onNodeWithText("一键最高档预览 · 0 份").assertIsNotEnabled()
        ui.onNodeWithText("全选未评").performClick()
        ui.onNodeWithText("一键最高档预览 · 3 份").performClick()
        ui.onNodeWithText("生成本机预览").performClick()
        ui.waitUntil(8000){controller.batchReview&&controller.drafts.size==3}
        ui.onNodeWithText("核对第一份问卷").performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("优秀").fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodesWithText("一般")[0].performClick()
        ui.runOnIdle{
            assertEquals(0,controller.drafts.values.first().questions.first().chosen)
            assertTrue(controller.drafts.values.drop(1).all{it.questions.first().chosen==1})
            assertEquals(2,controller.drafts.values.toList()[1].questions[2].chosen)
        }
        ui.onNodeWithText("下一份 · 李老师").performClick()
        ui.waitUntil(4000){controller.viewing==controller.board!!.tasks[1].id}
        ui.onNodeWithText("下一份 · 周老师").assertExists()
        ui.onNodeWithText("返回示例预览").performClick()
        ui.onNodeWithText("撤销全部预览").performClick()
        ui.runOnIdle{assertTrue(controller.drafts.isEmpty())}
        ui.onNodeWithText("退出示例").performClick()
        ui.runOnIdle{assertTrue(exit)}
    }
    @Test fun transcriptAndTaskRoutesAreReadOnly(){
        val task=runBlocking{ExampleEvaluations().list()}.tasks[0].copy(requestTeacher="example")
        assertEquals(setOf("jxb_id","kch_id","jgh_id","tjzt","xsdm","pjmbmcb_id","sfcjlrjs"), EvaluationRead.Form(task).fields.keys)
        assertTrue(EvaluationRead.Summary.fields.isEmpty())
        assertTrue(runCatching{EvaluationRead.Page(31)}.isFailure)
        val routes=listOf(EvaluationRead.Summary,EvaluationRead.Form(task),EvaluationRead.Page(1))
        assertTrue(routes.all{it.path.startsWith("/xspjgl/xspj_cx")&&"gnmkdm=N401605" in it.path})
    }
    @Test fun sampleOnlyForRecording(){
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("demoEvaluation")=="yes")
        val source=ExampleEvaluations()
        val review=EvaluationController()
        ui.setContent{CampusTheme{
            androidx.compose.material3.Surface {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().safeDrawingPadding()) {
                    androidx.compose.material3.Text("评教助手",fontFamily=Hand,fontSize=24.sp,modifier=androidx.compose.ui.Modifier.padding(17.dp))
                    EvaluationScreen(review,source,exitDemo={})
                }
            }
        }}
        ui.waitUntil(5000){review.board!=null}
        Thread.sleep(3800)
        ui.onNodeWithText("一键最高档预览 · 3 份").performClick()
        Thread.sleep(1900)
        ui.onNodeWithText("生成本机预览").performClick()
        ui.waitUntil(4000){review.batchReview}
        Thread.sleep(2600)
        ui.onNodeWithText("核对第一份问卷").performClick()
        Thread.sleep(2700)
        ui.onAllNodesWithText("一般")[0].performClick()
        Thread.sleep(1600)
        ui.onNodeWithText("下一份 · 李老师").performClick()
        Thread.sleep(1900)
        ui.onNodeWithText("返回示例预览").performClick()
        Thread.sleep(900)
    }
}
