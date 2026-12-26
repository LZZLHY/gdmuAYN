package cn.gdmuayn.campus

import cn.gdmuayn.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

/** Only requests made by the student list, status counters, and the questionnaire view.
 * There is no grade choice, comment, evaluation save or submit body in this transport. */
sealed class EvaluationRead(val path:String,val fields:Map<String,String>){
    companion object {const val INDEX="/xspjgl/xspj_cxXspjIndex.html?gnmkdm=N401605"}
    class Page(number:Int):EvaluationRead("/xspjgl/xspj_cxXspjIndex.html?doType=query&gnmkdm=N401605",mapOf(
        "queryModel.currentPage" to number.toString(),"queryModel.showCount" to "100",
        "queryModel.sortName" to "kcmc,jzgmc","queryModel.sortOrder" to "asc"
    )){init{require(number in 1..30)}}
    data object Summary:EvaluationRead("/xspjgl/xspj_cxXspjqk.html?gnmkdm=N401605",emptyMap())
    class Form(task:EvaluationTask):EvaluationRead("/xspjgl/xspj_cxXspjDisplay.html?gnmkdm=N401605",task.queryFields())
}

fun readEvaluationSheet(task:EvaluationTask,html:String):LocalEvaluation{
    checkReply(200,html)
    val doc=Jsoup.parse(html)
    fun restricted(message:String)=LocalEvaluation(task,emptyList(),restriction=message)
    val form=doc.select("form#ajaxForm1").singleOrNull()?:return restricted("问卷格式有变化，请在学校原页核对。")
    fun setting(id:String)=doc.getElementById(id)?.attr("value")?.trim().orEmpty()
    val actual=form.select("input[name=xspjKcModel.tjzt]").firstOrNull()?.attr("value")?.trim()
    if(actual!=null&&actual.isNotBlank()&&actual!=task.statusCode)return restricted("校方状态已变化，请刷新清单。")
    val bindings=mapOf("jgh_id" to task.requestTeacher,"jxb_id" to task.id.classroom,"kch_id" to task.id.course,
        "pjmbmcb_id" to task.id.template,"xsdm" to task.id.type)
    for(i in form.select("input[type=hidden]")){
        val key=i.attr("name").substringAfterLast('.')
        val expected=bindings[key]?:continue
        if(i.attr("value").isNotBlank()&&i.attr("value")!=expected)return restricted("评价对象不一致，请刷新清单。")
    }
    val rows=form.select(".panel-pjdx table.table-xspj tr.tr-xspj")
    if(rows.isEmpty()||rows.size>150)return restricted("当前没有可识别的指标，请查看校方原页。")
    val questions=mutableListOf<EvalQuestion>()
    val names=mutableSetOf<String>()
    var manual=0
    var editable=0
    for((n,row)in rows.withIndex()){
        val cells=row.children().filter{it.tagName()=="td"}
        if(cells.size<2){manual++;continue}
        val title=cells.first().text().trim().take(240).ifBlank{"指标 "+(n+1)}
        val options=row.select("input[type=radio]")
        if(task.state==EvalState.SENT||task.state==EvalState.SAVED||options.size !in 2..10 ||
            options.any{it.hasAttr("disabled")||it.hasAttr("readonly")}){
            questions+=EvalQuestion(title,emptyList(),required=false)
            if(task.eligible)manual++
            continue
        }
        val group=options.map{it.attr("name")}.distinct().singleOrNull().orEmpty()
        val labels=options.map{radio->
            val parent=radio.closest("label")
            val label=parent?.text()?.trim()?.takeIf{it.isNotEmpty()}?:radio.attr("aria-label").trim()
            label.take(60)
        }
        val marked=options.indices.filter {options[it].hasAttr("checked")}
        if(group.isBlank()||!names.add(group)||labels.any{it.isBlank()}||labels.distinct().size!=labels.size||marked.size>1){
            questions+=EvalQuestion(title,emptyList(),required=false);manual++;continue
        }
        editable++
        questions+=EvalQuestion(title,labels,marked.singleOrNull())
    }
    val extra=form.select("textarea,select,input[type=text],input[type=checkbox],input[type=number]").size
    val blocked=when {
        task.state==EvalState.SENT->"学校已确认提交，仅展示问卷指标。"
        task.state==EvalState.SAVED->"学校已有暂存内容，请到原页继续，避免覆盖。"
        !task.eligible->"当前状态需到学校原页核实。"
        setting("sfyxmf")!="1"->"未确认本问卷允许满分，请在校方原页逐题评价。"
        setting("xspjpybtkz")=="1"->"本问卷需要填写评语，请在校方原页完成。"
        editable==0->"问卷没有可确定的可选评分题。"
        form.select("input[type=radio]").size!=rows.sumOf{it.select("input[type=radio]").size}->"存在额外评分项，请在学校原页核对。"
        else->""
    }
    return LocalEvaluation(task,questions,manual+extra,blocked)
}

interface EvaluationSource {
    suspend fun list():EvaluationBoard
    suspend fun form(task:EvaluationTask):LocalEvaluation
}
class SchoolEvaluations(private val session:SchoolSession):EvaluationSource {
    override suspend fun list():EvaluationBoard{
        val result=evaluationBoard({session.evaluationQuery(EvaluationRead.Page(it))},
            {session.evaluationQuery(EvaluationRead.Summary)})
        session.evaluatedLogin()
        if(BuildConfig.DEBUG)android.util.Log.i("CampusEvaluation","verified="+result.verified+" total="+result.tasks.size+
            " submitted="+result.sent+" saved="+result.saved+" pending="+result.pending+" templates="+result.templateCount)
        return result
    }
    override suspend fun form(task:EvaluationTask):LocalEvaluation {
        val html=session.evaluationQuery(EvaluationRead.Form(task))
        val sheet=withContext(Dispatchers.Default){readEvaluationSheet(task,html)}
        if(BuildConfig.DEBUG)android.util.Log.i("CampusEvaluation","indicators="+sheet.questions.size+" editable="+sheet.canSuggest)
        return sheet
    }
}
