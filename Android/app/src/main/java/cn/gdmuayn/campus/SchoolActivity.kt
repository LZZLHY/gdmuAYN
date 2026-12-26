package cn.gdmuayn.campus

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import cn.gdmuayn.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

class SchoolActivity:ComponentActivity() {
    private lateinit var session:SchoolSession
    private var page by mutableStateOf(SchoolPage.LOADING)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        val portal=intent.getBooleanExtra("portal",false)
        val evaluation=intent.getBooleanExtra("evaluation",false)
        val timetable=intent.getBooleanExtra("timetable",false)
        val exams=intent.getBooleanExtra("exams",false)
        val syncExams=exams&&!portal
        val web=WebView(this)
        session=SchoolSession(web,portal,lifecycleScope,evaluation){page=it}
        setContent { CampusTheme {
            val review=remember{EvaluationController()}
            val leave:()->Unit={
                if(evaluation&&session.readingSchoolForm){
                    session.returnToEvaluations()
                }else if(page==SchoolPage.PORTAL && web.canGoBack())web.goBack() else finish()
            }
            var desktop by remember {mutableStateOf(true)}
            var stalled by remember {mutableStateOf(false)}
            LaunchedEffect(page,desktop){
                stalled=false
                while(!desktop&&page==SchoolPage.FORM) {
                    delay(3200)
                    if(!desktop&&page==SchoolPage.FORM)web.evaluateJavascript(MFA_EMPTY) { value->
                        if(!isFinishing&&!isDestroyed&&!desktop&&page==SchoolPage.FORM)stalled=value=="true"
                    }
                }
            }
            BackHandler {leave()}
            LaunchedEffect(page){
                if(evaluation&&page==SchoolPage.FORM)review.forget()
            }
            Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
                Column(Modifier.safeDrawingPadding().imePadding()){
                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
                        TextButton(onClick=leave){Text(if(evaluation&&session.readingSchoolForm)"返回核实" else "返回")}
                        Text(if(evaluation&&page==SchoolPage.GRADES)"评教助手" else if(evaluation&&page==SchoolPage.PORTAL)"学校评教原页" else if(page==SchoolPage.GRADES) {if(syncExams)"考试安排" else if(timetable)"学校课表" else "我的成绩"} else if(page==SchoolPage.PORTAL)"学校教务系统" else "学校统一认证",
                            Modifier.weight(1f),fontFamily=Hand,fontSize=22.sp)
                        if(page==SchoolPage.FORM) TextButton(onClick={session.login()}){Text("重新加载")}
                    }
                    if(evaluation&&page==SchoolPage.PORTAL)EvaluationGuide(review)
                    if(exams&&page==SchoolPage.PORTAL) {
                        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                            Hint("请打开个人考试安排表，确认学期后导入。",Modifier.weight(1f))
                            Button(onClick={
                                if(android.net.Uri.parse(web.url.orEmpty()).host=="jw.gdmu.edu.cn")web.evaluateJavascript(examTableScript){value->
                                    if(isFinishing||isDestroyed||page!=SchoolPage.PORTAL)return@evaluateJavascript
                                    val count=runCatching{(application as CampusApplication).exams.importPage(value)}.getOrDefault(0)
                                    Toast.makeText(this@SchoolActivity,if(count>0)"已导入 "+count+" 场考试" else "没有识别到完整考试表，原记录已保留",Toast.LENGTH_LONG).show()
                                    if(count>0)finish()
                                }
                            }){Text("导入考试")}
                        }
                    }
                    if(page==SchoolPage.FORM) Row(Modifier.fillMaxWidth().padding(start=16.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("校方原页",Modifier.weight(1f),fontSize=12.sp,color=MaterialTheme.colorScheme.primary)
                        FilterChip(desktop,{desktop=true;session.changeMode(true)},{Text("微信扫码 / 电脑版")})
                        Spacer(Modifier.width(8.dp))
                        FilterChip(!desktop,{desktop=false;session.changeMode(false)},{Text("手机版")})
                    }
                    AnimatedVisibility(!desktop&&page==SchoolPage.FORM&&stalled) {
                        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                            Hint("验证选项尚未加载。可在校方电脑版使用账号或动态码，仍需完成学校验证。",Modifier.weight(1f))
                            TextButton(onClick={desktop=true;session.changeMode(true)}){Text("兼容登录")}
                        }
                    }
                    Box(Modifier.fillMaxWidth().weight(1f)){
                        val visible=page==SchoolPage.FORM||page==SchoolPage.PORTAL
                        AndroidView(factory={web},modifier=Modifier.fillMaxSize().alpha(if(visible)1f else 0f),update={
                            it.visibility=if(visible)View.VISIBLE else View.INVISIBLE
                            it.importantForAccessibility=if(visible)View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        })
                        when(page){
                            SchoolPage.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                            SchoolPage.GRADES -> if(evaluation) {
                                EvaluationRoute(review,session)
                            }else if(timetable||syncExams) {
                                var revision by remember {mutableIntStateOf(0)}
                                var result by remember(revision) { mutableStateOf("") }
                                var transport by remember(revision) { mutableStateOf<AccessIssue?>(null) }
                                LaunchedEffect(revision) {
                                    try{
                                        result=if(syncExams)session.exams(currentTerm()) else session.sync(currentTerm())
                                        if(result.contains("已同步"))finish()
                                        else transport=session.queryFailure?.takeIf{it in retryableIssues}
                                    }catch(e:GradeIssue){
                                        if(e.reason==Reason.SIGN_IN)session.expired() else result="暂时无法读取课表"
                                    }
                                }
                                val cause=transport
                                if(cause!=null)SchoolFailure(cause){revision++}
                                else Column(Modifier.align(Alignment.Center).padding(24.dp)) {
                                    if(result.isEmpty())CircularProgressIndicator()
                                    Text(result.ifBlank { if(syncExams)"正在向学校查询考试安排…" else "正在同步课程、节次和校历…" },Modifier.padding(vertical=12.dp))
                                    if(result.isNotEmpty())TextButton(onClick={finish()}){Text(if(syncExams)"返回考试安排" else "返回课表")}
                                }
                            }else GradeView(session::post,session::login,session::connected,session::expired){session.queryFailure}
                            SchoolPage.FAILED -> SchoolFailure(session.failure,session::retryConnection)
                            SchoolPage.UNSUPPORTED -> Column(Modifier.align(Alignment.Center).padding(24.dp)){
                                Text("请先更新 Android 系统 WebView，再查询成绩。")
                            }
                            else -> Unit
                        }
                    }
                }
            }
        } }
        session.start()
    }
    override fun onDestroy(){super.onDestroy();if(::session.isInitialized)session.close()}
}

// Returns a boolean only. No field values, DOM content or verification tokens cross the boundary.
internal const val MFA_EMPTY = """
(() => {
 if(location.origin!=='https://authserver.gdmu.edu.cn'||document.readyState!=='complete')return false;
 const visible=e=>e.getClientRects().length>0 && getComputedStyle(e).visibility!=='hidden';
 const title=Array.from(document.querySelectorAll('h1,h2,h3,header,div,span,p')).some(e=>
    e.childElementCount===0 && visible(e) && /^(多因子验证|多因素认证|二次认证)$/.test(e.textContent.trim()));
 if(!title)return false;
 return !Array.from(document.querySelectorAll('input:not([type=hidden]),button,iframe,select,[role=button],input[type=radio]'))
    .some(e=>visible(e)&&e.getBoundingClientRect().top>48);
})()
"""

@Composable internal fun GradeView(post: SchoolPost, login:()->Unit,connected:()->Unit={},expired:()->Unit={},networkIssue:()->AccessIssue?={null}){
    val today=remember { now().toLocalDate() }
    val year=if(today.monthValue>=9)today.year else today.year-1
    var term by remember {mutableStateOf(Term(year,if(today.monthValue in 2..8)2 else 1))}
    var choice by remember {mutableStateOf(false)}
    var revision by remember {mutableIntStateOf(0)}
    var masked by remember {mutableStateOf(false)}
    var search by remember {mutableStateOf("")}
    var transcript by remember(term,revision){mutableStateOf<Transcript?>(null)}
    var problem by remember(term,revision){mutableStateOf<Reason?>(null)}
    var transport by remember(term,revision){mutableStateOf<AccessIssue?>(null)}
    var loading by remember(term,revision){mutableStateOf(true)}
    LaunchedEffect(term,revision){
        try {
            val result=GradeReader(post,::readHtmlParts){delay(400L)}.read(term){transcript=it}
            transcript=result
            connected()
            if(BuildConfig.DEBUG) {
                val count=result.marks.count { it.points("平时分") !in setOf("—","有冲突") }
                android.util.Log.i("CampusCheck","query_complete courses="+result.marks.size+" with_usual="+count)
            }
        }catch(e:CancellationException){throw e}
        catch(e:GradeIssue){
            if(BuildConfig.DEBUG)android.util.Log.i("CampusCheck","query_failed reason="+e.reason.name)
            problem=e.reason;transcript=null
            if(e.reason==Reason.NETWORK)transport=networkIssue()?.takeIf{it in retryableIssues}
            if(e.reason==Reason.SIGN_IN)expired()
        }
        catch(_:Exception){problem=Reason.INVALID;transcript=null}
        finally { loading=false }
    }
    Column(Modifier.fillMaxSize().padding(horizontal=16.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.weight(1f)){
                TextButton(onClick={choice=true}){Text(term.label+" ▾")}
                DropdownMenu(expanded=choice,onDismissRequest={choice=false}){
                    for(y in year+1 downTo year-9) for(s in 1..2) {
                        val option=Term(y,s)
                        DropdownMenuItem(text={Text(option.label)},onClick={choice=false;term=option;search=""})
                    }
                }
            }
            TextButton(onClick={masked=!masked}){Text(if(masked)"显示" else "隐藏")}
            TextButton(enabled=!loading,onClick={revision++}){Text("刷新")}
        }
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        val cause=transport
        if(cause!=null)SchoolFailure(cause){revision++}
        else problem?.let {
            val msg=when(it){
                Reason.SIGN_IN -> "学校登录已过期，请重新登录。"
                Reason.IDENTITY -> "成绩中存在不一致的学生信息，已停止展示。"
                Reason.PERMISSION -> "学校未授权当前账号查看成绩。"
                Reason.INVALID -> "学校返回的课程、学期或格式不符合预期，已停止展示。"
                Reason.NETWORK -> "教务系统暂时无法连接，请稍后刷新。"
            }
            Text(msg,Modifier.padding(vertical=16.dp))
            OutlinedButton(onClick=login){Text("重新登录")}
        }
        val data=transcript
        if(data==null&&loading)Text("正在向学校查询本学期成绩…",Modifier.padding(vertical=16.dp))
        if(data!=null){
            if(data.marks.isEmpty())Text("该学期暂无成绩，可切换学期查看。",Modifier.padding(16.dp))
            else {
                OutlinedTextField(search,{search=it.take(60)},placeholder={Text("搜索课程")},singleLine=true,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp))
                val found=data.marks.filter { it.course.contains(search.trim(),true) }
                val usual=data.marks.count {it.points("平时分") !in setOf("—","有冲突")}
                Text("共 "+data.marks.size+" 门 · "+usual+" 门已提供平时分"+if(loading)" · 正在读取明细" else "",Modifier.padding(vertical=12.dp),fontSize=13.sp)
                if(data.note.isNotEmpty())Text(data.note,color=MaterialTheme.colorScheme.primary,fontSize=13.sp)
                ScoreLine("课程名称","总评","平时分","期末分",true)
                LazyColumn(Modifier.weight(1f).border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(18.dp)).padding(horizontal=10.dp)){
                    itemsIndexed(found){_,m->
                        var open by remember(m,term){mutableStateOf(false)}
                        Column(Modifier.fillMaxWidth().animateContentSize().clickable { open=!open }.padding(vertical=4.dp)){
                            ScoreLine(m.course,if(masked)"••" else m.total.ifBlank { "—" },if(masked)"••" else m.points("平时分"),if(masked)"••" else m.points("期末分"))
                            if(open){
                                Text("学分 "+m.credit.ifEmpty{"—"}+"  ·  绩点 "+(if(masked)"••" else m.gpa.ifBlank{"—"})+"  "+m.exam, fontSize=13.sp)
                                if(m.details.isEmpty())Text("未提供可核实的分项",fontSize=13.sp)
                                for(p in m.details)Text(p.name+"  "+(if(masked)"••" else p.score.ifBlank{"—"})+if(p.weight.isNotBlank())"    占 "+p.weight+"%" else "",fontSize=13.sp)
                            }
                        }
                        HorizontalDivider()
                    }
                    if(found.isEmpty())item{Text("没有匹配的课程",Modifier.padding(16.dp))}
                }
                Text("轻触课程看明细 · “—” 表示未提供 · 成绩仅本次显示",fontSize=12.sp,modifier=Modifier.padding(vertical=8.dp))
            }
        }
    }
}

@Composable private fun ScoreLine(course:String,total:String,usual:String,exam:String,header:Boolean=false){
    Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
        Text(course,Modifier.weight(1.8f),fontSize=14.sp)
        Box(Modifier.weight(.84f)) { Text(total,Modifier.background(if(header)Color.Transparent else Lemon,RoundedCornerShape(6.dp)).padding(horizontal=4.dp),
            fontSize=if(header)14.sp else 18.sp,color=if(header)MaterialTheme.colorScheme.primary else Ink,fontWeight=FontWeight.Bold) }
        Text(usual,Modifier.weight(.9f),fontSize=14.sp)
        Text(exam,Modifier.weight(.86f),fontSize=14.sp)
    }
}
