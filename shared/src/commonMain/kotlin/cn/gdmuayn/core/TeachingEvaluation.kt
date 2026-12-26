package cn.gdmuayn.core

import kotlinx.serialization.json.*

enum class EvalState { PENDING, SAVED, SENT, REVIEW }
data class EvaluationId(
    val year:Int,val termCode:String,val classroom:String,val course:String,
    val teacher:String,val type:String,val template:String
)
data class EvaluationTask(
    val id:EvaluationId, val subject:String,val instructor:String,val classroom:String,val kind:String,
    val state:EvalState, val statusCode:String,val instructorFlag:String,
    val requestTeacher:String=""
){
    val termLabel get()=id.year.toString()+"–"+(id.year+1)+" 学年"+when(id.termCode){"3"->"第一学期";"12"->"第二学期";else->" · 学期代码 "+id.termCode}
    val eligible get()=state==EvalState.PENDING
    fun sameTarget(other:EvaluationTask)=id==other.id&&subject==other.subject&&instructor==other.instructor&&
        kind==other.kind&&classroom==other.classroom&&state==other.state&&statusCode==other.statusCode&&instructorFlag==other.instructorFlag
    fun queryFields()=mapOf("jxb_id" to id.classroom,"kch_id" to id.course,"jgh_id" to requestTeacher,
        "xsdm" to id.type,"pjmbmcb_id" to id.template,"tjzt" to statusCode,"sfcjlrjs" to instructorFlag)
}
/** In-memory comparison only. Do not include the school identifier in logs or a data class's toString. */
class EvaluationOwner(private val key:String){
    fun matches(other:EvaluationOwner?)=key==other?.key
}
data class EvaluationBoard(val tasks:List<EvaluationTask>,val verified:Boolean,val notice:String="",
                           private val owner:EvaluationOwner?=null){
    fun sameOwner(other:EvaluationBoard)=owner?.matches(other.owner)?: (other.owner==null)
    val sent get()=tasks.count{it.state==EvalState.SENT}
    val pending get()=tasks.count{it.eligible}
    val saved get()=tasks.count{it.state==EvalState.SAVED}
    val templateCount get()=tasks.map{it.id.template}.distinct().size
    val scope get()=tasks.map{it.termLabel}.distinct().singleOrNull()?:if(tasks.isEmpty())"校方当前开放的评教" else "多个学期 · 分项核对"
    val batch get()=if(verified&&notice.isEmpty()&&tasks.map{it.termLabel}.distinct().size==1)tasks.filter{it.eligible} else emptyList()
    val complete get()=verified&&tasks.isNotEmpty()&&sent==tasks.size
}
private fun JsonObject.str(key:String)= (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
private fun JsonObject.ref(key:String)=str(key).also { require(it.matches(Regex("[a-zA-Z0-9._+=/-]{1,512}"))) }
private fun JsonObject.name(key:String)=str(key).take(160).replace(Regex("[\\p{Cc}]+")," ")
private fun readObject(body:String):JsonObject{
    checkReply(200,body)
    val obj=Json.parseToJsonElement(body).jsonObject
    if(obj.str("success")=="false"||obj.str("flag")=="0")throw GradeIssue(Reason.INVALID)
    return obj
}
private fun parseTask(r:JsonObject):EvaluationTask{
    val code=r.str("tjzt")
    val label=r.str("tjztmc")
    val state=when{
        r.str("fqpjzt")=="1" ->EvalState.REVIEW
        code=="1" && label in setOf("提交","已提交","已评","已评价")->EvalState.SENT
        code=="0" && label in setOf("保存","已保存","暂存","已暂存")->EvalState.SAVED
        code in setOf("","-1","2")&&label in setOf("未评","未评价","待评")->EvalState.PENDING
        else->EvalState.REVIEW
    }
    val subject=r.name("kcmc");val teacher=r.name("jzgmc")
    require(subject.isNotBlank()&&teacher.isNotBlank()&&teacher.length<160)
    // jgh_id is an opaque request value, refreshed on every read. Never use it as a stable teacher count or key.
    val id=EvaluationId(r.str("xnm").toInt().also{require(it in 1900..2199)},r.ref("xqm"),
        r.ref("jxb_id"),r.ref("kch_id"),teacher,r.ref("xsdm"),r.ref("pjmbmcb_id"))
    return EvaluationTask(id,subject,teacher,r.name("jxbmc"),r.name("xsmc"),state,code,r.str("sfcjlrjs").take(16),r.ref("jgh_id"))
}

/** Do not rely on the portal's current sort order. Validate completeness against a second read-only counter. */
suspend fun evaluationBoard(
    page:suspend (Int)->String, summary:suspend ()->String
):EvaluationBoard{
    val list=linkedMapOf<EvaluationId,EvaluationTask>()
    val owners=mutableSetOf<String>()
    var total:Int?=null
    var partial=false
    for(n in 1..30){
        val root=readObject(page(n))
        val count=root.str("totalResult").toIntOrNull()?:throw GradeIssue(Reason.INVALID)
        require(count in 0..1500)
        if(total!=null && total!=count){partial=true;break}
        total=count
        val rows=root["items"] as? JsonArray?:throw GradeIssue(Reason.INVALID)
        if(count==0){require(rows.isEmpty());break}
        if(rows.isEmpty()){partial=true;break}
        val previous=list.size
        for(node in rows){
            val r=node.jsonObject
            r.str("xh").takeIf{it.isNotBlank()}?.let{owners.add(it)}
            if(owners.size>1)throw GradeIssue(Reason.IDENTITY)
            val record=runCatching{parseTask(r)}.getOrNull()
            if(record==null){partial=true;continue}
            val last=list[record.id]
            if(last!=null){partial=true;continue}
            list[record.id]=record
        }
        if(partial||list.size>=count||previous==list.size)break
    }
    val entries=list.values.toList()
    val stats=readObject(summary())
    val verified=!partial&&total==entries.size&&
        stats.str("tjgs").toIntOrNull()==entries.count{it.state==EvalState.SENT}&&
        stats.str("bcgs").toIntOrNull()==entries.count{it.state==EvalState.SAVED}&&
        stats.str("wpgs").toIntOrNull()==entries.count{it.eligible}&&
        entries.none{it.state==EvalState.REVIEW}
    val notice=when{
        !verified->"校方清单和统计未能完整核对，已暂停批量操作。"
        entries.isEmpty()->"学校暂未列出评教任务，可能尚未开放。"
        entries.map{it.termLabel}.distinct().size>1->"列表含多个学期，请在学校页面分别核对。"
        stats.str("pjtsxx").isNotBlank()->"学校有评教提示，请先查看校方原页。"
        else->""
    }
    return EvaluationBoard(entries,verified,notice,owners.singleOrNull()?.let(::EvaluationOwner))
}

data class EvalQuestion(val title:String,val choices:List<String>,val chosen:Int?=null,val required:Boolean=true){
    /** Only a known, complete, positive rating scale is eligible. Numeric IDs and option positions have no meaning. */
    val best:Int? get() {
        if(choices.size<2 || choices.size>10 || choices.distinct().size!=choices.size)return null
        if(negative.containsMatchIn(title)||!teaching.containsMatchIn(title))return null
        val names=choices.map{it.trim().replace(Regex("""[（(]\s*\d+(?:\.\d+)?分?\s*[）)]$"""),"").trim()}
        val scale=scales.firstOrNull{it.toSet()==names.toSet()&&it.size==names.size}?:return null
        return names.indexOf(scale.first()).takeIf{it>=0}
    }
    companion object {
        private val teaching=Regex("教学|课堂|讲解|授课|课程|备课|实验|示范|答疑|指导|反馈|育人|教书|师德|学习|师生|条理|作业|板书|临床|见习|实习")
        private val negative=Regex("不|未能|有无|是否存在|有否|缺勤|迟到|早退|拖堂|违规|敷衍|歧视|负面|违反|旷课|缺点|问题频率|过多|太少|欠缺|缺乏|照本宣科|恶劣|错误|随意|混乱")
        private val scales=listOf(
            listOf("优秀","良好","中等","合格","不合格"),listOf("优秀","良好","中等","及格","不及格"),
            listOf("优","良","中","及格","不及格"),listOf("优","良","中","差"),
            listOf("优秀","良好","一般","较差","差"),listOf("优秀","良好","一般","差"),
            listOf("很好","好","一般","较差","差"),listOf("很好","较好","一般","较差","很差"),
            listOf("非常满意","满意","一般","不满意","非常不满意"),listOf("很满意","满意","一般","不满意","很不满意")
        )
    }
}
data class LocalEvaluation(val task:EvaluationTask,val questions:List<EvalQuestion>,val manual:Int=0,val restriction:String=""){
    val canSuggest get()=task.eligible&&restriction.isEmpty()&&questions.isNotEmpty()
    val outstanding get()=manual+questions.count{it.required&&it.chosen==null}
    val picked get()=questions.count{it.chosen!=null}
    fun highestOnly():LocalEvaluation{
        if(!canSuggest)return this
        return copy(questions=questions.map { q->if(q.chosen==null&&q.best!=null)q.copy(chosen=q.best)else q })
    }
    fun change(index:Int,value:Int?):LocalEvaluation{
        require(canSuggest&&index in questions.indices)
        val list=questions.toMutableList()
        val q=list[index]
        require(value==null||value in q.choices.indices)
        list[index]=q.copy(chosen=value)
        return copy(questions=list)
    }
}

fun EvaluationBoard.selections(ids:Set<EvaluationId>):List<EvaluationTask> {
    require(verified&&notice.isEmpty()&&ids.isNotEmpty())
    val chosen=batch.filter{it.id in ids}
    require(chosen.size==ids.size)
    return chosen
}
