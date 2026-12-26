package cn.gdmuayn.campus

import androidx.compose.runtime.*
import cn.gdmuayn.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Drafts live within this session only. No personal evaluation data enters saved state or disk. */
class EvaluationController {
    var board by mutableStateOf<EvaluationBoard?>(null)
        private set
    var drafts by mutableStateOf<Map<EvaluationId,LocalEvaluation>>(emptyMap())
        private set
    var chosen by mutableStateOf<Set<EvaluationId>>(emptySet())
        private set
    var viewing by mutableStateOf<EvaluationId?>(null)
    var target by mutableStateOf<EvaluationId?>(null)
    var batchReview by mutableStateOf(false)
    var busy by mutableStateOf("")
        private set
    var problem by mutableStateOf("")
        private set
    var feedback by mutableStateOf("")
        private set
    var filter by mutableIntStateOf(0)
    var query by mutableStateOf("")
    var expired by mutableStateOf(false)
        private set
    private var pass=0

    fun forget(){
        pass++
        board=null;drafts=emptyMap();chosen=emptySet()
        target=null;viewing=null;batchReview=false;filter=0;query=""
        feedback="";busy="";problem="";expired=false
    }
    fun select(id:EvaluationId){
        if(busy.isNotEmpty()||board?.batch?.none{it.id==id}!=false)return
        chosen=if(id in chosen)chosen-id else chosen+id
    }
    fun selectAll(){
        if(busy.isNotEmpty())return
        val ids=board?.batch.orEmpty().map{it.id}.toSet()
        chosen=if(chosen==ids)emptySet() else ids
    }
    private suspend fun ensureCurrent(version:Int){
        coroutineContext.ensureActive()
        if(pass!=version)throw CancellationException("Evaluation session ended")
    }
    private suspend fun operation(label:String,work:suspend (Int)->Unit){
        if(busy.isNotEmpty())return
        val ver=++pass
        busy=label;problem="";feedback=""
        try{work(ver)}catch(e:CancellationException){
            if(ver==pass&&board==null)problem="已取消读取。"
            throw e
        }
        catch(e:Exception) {
            if(ver!=pass)return
            if(e is GradeIssue&&e.reason in setOf(Reason.SIGN_IN,Reason.IDENTITY)){
                forget()
                expired=e.reason==Reason.SIGN_IN
            }
            problem=when((e as? GradeIssue)?.reason){
                Reason.SIGN_IN->"学校登录已失效。请重新认证后再查看。"
                Reason.IDENTITY->"校方返回了不同身份的记录，已停止处理。"
                Reason.PERMISSION->"校方未开放当前评教内容，请在原页核对。"
                Reason.NETWORK->"暂时连不上教务系统，请检查网络后重试。"
                else->"未能核实完整问卷，请刷新或查看学校原页。"
            }
        }finally{if(ver==pass)busy=""}
    }
    suspend fun reload(source:EvaluationSource){
        operation("核对学校评教清单…"){version->
            val previous=board
            val current=source.list()
            ensureCurrent(version)
            if(previous!=null&&previous.tasks.isNotEmpty()&&current.tasks.isNotEmpty()&&
                !current.sameOwner(previous))throw GradeIssue(Reason.IDENTITY)
            val valid=current.batch.associateBy{it.id}
            // Never carry drafts across a term, revision or target change.
            drafts=if(!current.verified)emptyMap() else drafts.mapNotNull{(key,value)->
                val updated=valid[key]?:return@mapNotNull null
                if(value.task.sameTarget(updated))key to value.copy(task=updated) else null
            }.toMap()
            chosen=if(previous==null)current.batch.map{it.id}.toSet()
                else chosen.intersect(current.batch.map{it.id}.toSet())
            if(target!=null){
                val state=current.tasks.singleOrNull{it.id==target}?.state
                feedback=when{
                    !current.verified->"还不能核实这份评价，请稍后刷新。"
                    state==EvalState.SENT->"学校已确认本项提交。"
                    state==EvalState.SAVED->"学校显示已暂存，尚未提交。"
                    state==EvalState.PENDING->"学校仍显示未评，请核对后再继续。"
                    else->"该项未出现在当前清单中，请到原页核对。"
                }
                if(current.verified&&state==EvalState.SENT)target=null
            }
            if(previous==null||current.complete||previous.complete!=current.complete)filter=if(current.complete)2 else 0
            board=current;viewing=null;expired=false
            if(drafts.isEmpty())batchReview=false
        }
    }
    suspend fun inspect(task:EvaluationTask,source:EvaluationSource){
        val current=board?:return
        if(task !in current.tasks)return
        operation("读取问卷指标…"){version->
            val sheet=if(!current.verified||task.eligible&&current.batch.isEmpty())
                LocalEvaluation(task,emptyList(),restriction="校方任务需要核实，请在原页查看。")
            else drafts[task.id]?:source.form(task)
            ensureCurrent(version)
            if(sheet.task!=task)throw GradeIssue(Reason.IDENTITY)
            drafts=drafts+(task.id to sheet)
            viewing=task.id
        }
    }
    suspend fun prepare(source:EvaluationSource,pace:Long=320){
        val snapshot=board?:return
        if(chosen.isEmpty())return
        val targets=chosen.toSet()
        operation("重新核对待评名单…"){version->
            val latest=source.list()
            ensureCurrent(version)
            if(!latest.sameOwner(snapshot))throw GradeIssue(Reason.IDENTITY)
            val prior=snapshot.tasks.associateBy{it.id}
            if(!latest.verified||latest.notice.isNotEmpty()||latest.tasks.size!=snapshot.tasks.size||
                latest.tasks.any{ prior[it.id]?.sameTarget(it)!=true }){
                forget()
                problem="校方清单或进度已变化，请刷新后重新选择。"
                return@operation
            }
            val queue=latest.selections(targets)
            val updated=linkedMapOf<EvaluationId,LocalEvaluation>()
            var kept=0
            for((i,task)in queue.withIndex()){
                busy="读取问卷 "+(i+1)+" / "+queue.size
                if(i>0){delay(pace);ensureCurrent(version)}
                val current=source.form(task)
                ensureCurrent(version)
                if(current.task!=task)throw GradeIssue(Reason.IDENTITY)
                val old=drafts[task.id]
                val fresh=if(old!=null&&old.task.sameTarget(task)&&current.canSuggest&&old.canSuggest&&
                    old.questions.map{it.title to it.choices}==current.questions.map{it.title to it.choices}){
                    current.copy(questions=current.questions.mapIndexed{n,q->
                        if(q.chosen==null&&old.questions[n].chosen!=null){kept++;q.copy(chosen=old.questions[n].chosen)}else q
                    })
                }else current
                updated[task.id]=fresh.highestOnly()
            }
            val freshTasks=latest.batch.associateBy{it.id}
            drafts=drafts.mapNotNull{(id,old)->
                freshTasks[id]?.let{id to old.copy(task=it)}
            }.toMap()+updated
            board=latest
            val ready=updated.values.count{it.canSuggest&&it.outstanding==0}
            feedback="已整理 "+queue.size+" 份，"+ready+" 份可核对，"+(queue.size-ready)+" 份需手动处理。"+
                if(kept>0)"已保留手动选择。" else ""
            batchReview=true;viewing=null
        }
    }
    fun edit(sheet:LocalEvaluation,index:Int,value:Int?){
        if(busy.isNotEmpty()||drafts[sheet.task.id]!=sheet)return
        drafts=drafts+(sheet.task.id to sheet.change(index,value))
    }
    fun resetDrafts(){
        if(busy.isEmpty()){drafts=emptyMap();target=null;batchReview=false;viewing=null;feedback="已撤销本机预览。"}
    }
}
