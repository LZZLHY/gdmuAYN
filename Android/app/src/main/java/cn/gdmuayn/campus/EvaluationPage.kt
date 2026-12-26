package cn.gdmuayn.campus

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.gdmuayn.core.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable fun EvaluationRoute(review:EvaluationController,session:SchoolSession){
    val real=remember(session){SchoolEvaluations(session)}
    var sample by remember {mutableStateOf(false)}
    val demo=remember{EvaluationController()}
    val sampleSource=remember{ExampleEvaluations()}
    if(sample) {
        EvaluationScreen(demo,sampleSource,exitDemo={sample=false;demo.forget()})
    }else EvaluationScreen(review,real,original={session.showSchoolForm()},login=session::login,
        openDemo={sample=true})
}

private val EvaluationTask.caption get()=listOf(subject,instructor).joinToString(" · ")
private val EvaluationTask.subline get()=listOf(kind,classroom).filter(String::isNotBlank).joinToString(" · ")
private val EvalState.display get()=when(this){
    EvalState.SENT->"已提交";EvalState.SAVED->"校方暂存";EvalState.PENDING->"未评";EvalState.REVIEW->"待核实"
}
private fun LocalEvaluation.explain():String=when{
    restriction.isNotEmpty()->restriction
    outstanding>0->"本机已选 "+picked+" 题 · "+outstanding+" 项需核对"
    else->"本机已选 "+picked+" 题 · 未提交"
}

@Composable fun EvaluationGuide(vm:EvaluationController){
    val task=vm.board?.tasks?.find{it.id==vm.target}
    val sheet=vm.drafts[vm.target]
    var expanded by remember {mutableStateOf(false)}
    Column(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=5.dp)) {
        if(task!=null){
            Text(task.caption,fontWeight=FontWeight.Bold,fontSize=15.sp)
            Hint(task.subline)
        }
        Hint(when{
            task==null->"请在学校页面操作，返回后自动核实进度。"
            task.state==EvalState.SENT->"请在清单中选择对应的已提交问卷查看。"
            else->"请在校方清单选择同一位教师与教学班，亲自填写并提交。"
        })
        if(sheet!=null&&sheet.canSuggest){
            TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起本机预览" else "对照本机预览（未写入学校）")}
            AnimatedVisibility(expanded){
                Column(Modifier.heightIn(max=180.dp).verticalScroll(rememberScrollState())){
                    sheet.questions.forEachIndexed{i,q->
                        Text((i+1).toString()+". "+q.title,fontSize=13.sp)
                        Text(q.chosen?.let{q.choices[it]}?:"请本人核对",color=MaterialTheme.colorScheme.primary,fontSize=14.sp)
                    }
                }
            }
        }
    }
}

@Composable private fun BoardSummary(board:EvaluationBoard){
    val fraction by animateFloatAsState(if(board.tasks.isEmpty())0f else board.sent.toFloat()/board.tasks.size,label="校方进度")
    val label=when{
        !board.verified->"等待核实"
        board.tasks.isEmpty()->"暂无问卷"
        board.complete->"本轮已完成"
        else->"还剩 "+(board.tasks.size-board.sent)+" 项"
    }
    val shape=RoundedCornerShape(21.dp)
    Column(Modifier.fillMaxWidth().background(if(board.complete)Mint else Lilac,shape).border(1.6.dp,ink,shape).padding(18.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(label,Modifier.weight(1f),color=Ink,fontFamily=Hand,fontSize=24.sp)
            Text(board.templateCount.toString()+" 种问卷",fontSize=14.sp,color=Ink)
        }
        Spacer(Modifier.height(9.dp))
        Text(board.scope,color=Ink,fontSize=13.sp)
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),color=Ink,trackColor=Color.White)
        Spacer(Modifier.height(12.dp))
        Text("已提交 "+board.sent+" / "+board.tasks.size+"    ·    校方暂存 "+board.saved+"    ·    未评 "+board.pending,
            color=Ink,fontSize=13.sp,fontWeight=FontWeight.SemiBold)
    }
}

@Composable private fun SurveyRow(task:EvaluationTask,summary:String?,selectable:Boolean,selected:Boolean,choose:()->Unit,inspect:()->Unit){
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically){
        if(selectable) Checkbox(selected,{choose()},modifier=Modifier.semantics{contentDescription="勾选"+task.caption})
        else Sticker(when(task.state){EvalState.SENT->Icons.Outlined.Check; EvalState.SAVED->Icons.Outlined.BookmarkBorder;else->Icons.Outlined.Assignment},
            when(task.state){EvalState.SENT->Mint; EvalState.SAVED->Lemon;else->Blush})
        Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).semantics{
            if(task.state==EvalState.SENT)contentDescription="只读问卷"
        }.clickable(onClick=inspect).padding(start=11.dp,top=12.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text(task.subject,fontWeight=FontWeight.Bold,fontSize=16.sp,lineHeight=22.sp)
                Text(task.instructor+" · "+task.kind,fontSize=14.sp,lineHeight=21.sp)
                if(task.classroom.isNotEmpty())Hint(task.classroom)
                if(summary!=null)Text(summary,fontSize=12.sp,lineHeight=18.sp,color=MaterialTheme.colorScheme.primary)
            }
            Text(task.state.display,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(Icons.Outlined.KeyboardArrowRight,null,Modifier.size(18.dp))
        }
    }
    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun EvaluationScreen(
    vm:EvaluationController,source:EvaluationSource,original:(()->Unit)?=null,login:(()->Unit)?=null,
    openDemo:(()->Unit)?=null,exitDemo:(()->Unit)?=null
){
    val scope=rememberCoroutineScope()
    var work by remember {mutableStateOf<Job?>(null)}
    var confirm by remember {mutableStateOf(false)}
    val isDemo=exitDemo!=null
    val waiting=vm.busy.isNotBlank()
    val listState=rememberLazyListState()
    fun reload(){work=scope.launch{vm.reload(source);listState.scrollToItem(0)}}
    val board=vm.board
    val sheet=vm.drafts[vm.viewing]
    val batch=vm.batchReview
    val picked=vm.chosen
    val filtered=remember(board,vm.query,vm.filter,picked,batch){
        board?.tasks.orEmpty().filter { r->
            if(batch)r.id in picked else
                (when(vm.filter){0->r.state!=EvalState.SENT;1->r.state==EvalState.SAVED;2->r.state==EvalState.SENT;else->true}) &&
                (vm.query.isBlank()||listOf(r.instructor,r.subject,r.kind,r.classroom).any{it.contains(vm.query.trim(),true)})
        }
    }
    LaunchedEffect(source){work=scope.launch{vm.reload(source)}}
    BackHandler(enabled=batch||isDemo||sheet!=null||waiting){
        when{waiting->work?.cancel();sheet!=null->vm.viewing=null;batch->vm.batchReview=false;else->exitDemo?.invoke()}
    }
    Column(Modifier.fillMaxSize().padding(horizontal=17.dp)) {
        if(isDemo){
            Row(Modifier.fillMaxWidth().background(Lemon,RoundedCornerShape(13.dp)).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
                Text("示例问卷 · 不连接学校",color=Ink,modifier=Modifier.weight(1f),fontSize=13.sp,fontWeight=FontWeight.Bold)
                TextButton(onClick={exitDemo?.invoke()}){Text("退出示例",color=Ink)}
            }
        }
        if(waiting){
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(vm.busy,Modifier.weight(1f).padding(vertical=12.dp),fontSize=14.sp)
                if(work?.isActive==true)TextButton(onClick={work?.cancel()}){Text("取消")}
            }
        }
        if(vm.problem.isNotEmpty())Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(vm.problem,Modifier.weight(1f),color=MaterialTheme.colorScheme.error,fontSize=14.sp)
            TextButton(onClick={if(vm.expired)login?.invoke()else reload()}){Text(if(vm.expired)"重新登录" else "重试")}
        }
        if(board==null&&!waiting&&vm.problem.isNotEmpty()){
            if(!vm.expired&&original!=null)TextButton(onClick={vm.target=null;original()}){Text("打开学校评教原页")}
            if(openDemo!=null)TextButton(onClick=openDemo){Text("体验一键评教 · 虚构问卷")}
        }
        LazyColumn(Modifier.weight(1f),state=listState,contentPadding=PaddingValues(bottom=24.dp)){
            if(board!=null){
                item{
                    Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(if(batch)"逐份核对" else "我的评教",Modifier.weight(1f),fontSize=26.sp,fontFamily=Hand)
                        if(batch)TextButton(onClick={vm.batchReview=false}){Text("返回清单")}
                        else {
                            if(original!=null)TextButton(enabled=!waiting,onClick={vm.target=null;original()}){Text("学校原页")}
                            IconButton(onClick={reload()},enabled=!waiting){Icon(Icons.Outlined.Refresh,"刷新评教")}
                        }
                    }
                    BoardSummary(board)
                    if(board.notice.isNotEmpty())Hint(board.notice,Modifier.padding(vertical=10.dp))
                    if(vm.feedback.isNotBlank())Text(vm.feedback,Modifier.padding(top=10.dp),color=MaterialTheme.colorScheme.primary,fontSize=14.sp)
                    if(!batch){
                        if(board.complete)Hint("这是学校当前返回的学期，已提交项不会重复处理。",Modifier.padding(top=12.dp))
                        if(!board.complete&&board.batch.isNotEmpty()&&board.notice.isEmpty()){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Text("已选 "+picked.size+" / "+board.batch.size+" 份未评问卷",Modifier.weight(1f),fontSize=14.sp)
                                TextButton(enabled=!waiting,onClick={vm.selectAll()}){Text(if(picked.size==board.batch.size)"取消全选" else "全选未评")}
                            }
                            Hint("全选包括筛选外的未评问卷。已有答案会保留。")
                        }
                        if(board.tasks.isNotEmpty()){
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top=8.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                listOf("待处理","暂存","已提交","全部").forEachIndexed{i,name->
                                    FilterChip(vm.filter==i,{vm.filter=i},label={Text(name)},shape=CircleShape)
                                }
                            }
                            OutlinedTextField(vm.query,{vm.query=it.take(70)},singleLine=true,modifier=Modifier.fillMaxWidth().padding(bottom=8.dp),
                                placeholder={Text("查找课程、教师或教学班")},leadingIcon={Icon(Icons.Outlined.Search,null)},shape=RoundedCornerShape(16.dp))
                        }
                    }else{
                        Hint(if(isDemo)"可以逐题修改。示例不会写入学校。" else "以下是本次本机预览。学校需要本人核对并提交，每位教师独立处理。",Modifier.padding(top=12.dp))
                        TextButton(onClick={vm.resetDrafts()}){Text("撤销全部预览")}
                    }
                }
                if(filtered.isEmpty()&&board.tasks.isNotEmpty())item{Hint("这里没有匹配的任务。",Modifier.padding(vertical=16.dp))}
                items(filtered){r->
                    SurveyRow(r,vm.drafts[r.id]?.takeIf{r.eligible}?.explain(),!batch&&r.eligible&&board.verified&&board.notice.isEmpty()&&board.batch.isNotEmpty(),r.id in picked,
                        {vm.select(r.id)},{if(!waiting)work=scope.launch{vm.inspect(r,source)}})
                }
            }
            if(!waiting&&!batch&&openDemo!=null&&board!=null&&board.batch.isNotEmpty()&&board.notice.isEmpty()&&vm.problem.isBlank()){
                item {TextButton(onClick=openDemo){Text("先用虚构问卷试一试")}}
            }
        }
        if(board!=null&&!waiting){
            if(batch){
                val first=filtered.firstOrNull{it.state==EvalState.PENDING}
                if(first!=null)YellowButton("核对第一份问卷"){work=scope.launch{vm.inspect(first,source)}}
                else TextButton(onClick={vm.batchReview=false}){Text("返回任务清单")}
            }else if(board.batch.isNotEmpty()&&board.notice.isEmpty()&&vm.problem.isBlank()){
                YellowButton("一键最高档预览 · "+picked.size+" 份",picked.isNotEmpty()){confirm=true}
            }else if(openDemo!=null&&(board.complete||board.verified&&board.tasks.isEmpty()))YellowButton("体验一键评教 · 虚构问卷",onClick=openDemo)
            else if(original!=null)YellowButton("去学校原页核对"){vm.target=null;original()}
            Hint(if(isDemo)"演示模式 · 不会向学校发送任何内容" else "本机预览仅本次有效。正式提交在学校页面完成。",Modifier.padding(vertical=8.dp))
        }
    }
    if(confirm&&board!=null)AlertDialog(onDismissRequest={confirm=false},title={Text("为已选教师预览最高档？",fontFamily=Hand)},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text("共 "+picked.size+" 份问卷。只为能识别的正向评分题选择最高档。已有答案、意见题和受限题目留给你核对。不会写入学校。")
            Spacer(Modifier.height(14.dp))
            for(task in board.tasks.filter{it.id in picked})Text("· "+task.caption+"  "+task.subline,fontSize=14.sp)
        }},
        confirmButton={TextButton(onClick={confirm=false;work=scope.launch{vm.prepare(source,if(isDemo)0L else 350L);listState.scrollToItem(0)}}){Text("生成本机预览")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("返回修改")}})
    if(sheet!=null)ModalBottomSheet(onDismissRequest={vm.viewing=null},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),
        containerColor=MaterialTheme.colorScheme.background){
        val chosenTasks=filtered.filter{it.id in picked}
        val index=chosenTasks.indexOfFirst{it.id==sheet.task.id}
        val next=if(index>=0)chosenTasks.getOrNull(index+1)else null
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=18.dp).padding(bottom=14.dp)){
            Text(sheet.task.caption,fontFamily=Hand,fontSize=22.sp,lineHeight=29.sp)
            Hint(sheet.task.subline)
            Text(sheet.explain(),fontSize=14.sp,color=MaterialTheme.colorScheme.primary,modifier=Modifier.padding(vertical=8.dp))
            val questionScroll=key(sheet.task.id){rememberLazyListState()}
            if(sheet.questions.isNotEmpty())LazyColumn(Modifier.weight(1f,fill=false),state=questionScroll){
                itemsIndexed(sheet.questions){i,q->
                    Column(Modifier.padding(vertical=10.dp)){
                        Text((i+1).toString()+"　"+q.title,fontWeight=FontWeight.Medium,fontSize=15.sp)
                        if(sheet.canSuggest&&q.choices.isNotEmpty()){
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                                q.choices.forEachIndexed{j,opt->FilterChip(q.chosen==j,{vm.edit(sheet,i,if(q.chosen==j)null else j)},{Text(opt)})}
                            }
                        }else if(sheet.task.eligible)Hint("请在学校页面核对")
                    }
                    HorizontalDivider()
                }
            }
            if(next!=null&&batch)TextButton(onClick={vm.viewing=null;work=scope.launch{vm.inspect(next,source)}}){Text("下一份 · "+next.instructor)}
            if(!isDemo&&original!=null){
                YellowButton(if(sheet.task.eligible)"前往学校核对并填写" else "在学校原页查看"){
                    vm.viewing=null;vm.target=sheet.task.id;original()
                }
            }else YellowButton("返回示例预览"){vm.viewing=null}
        }
    }
}

/** The local example cannot reach the network or open the real submission page. */
internal class ExampleEvaluations:EvaluationSource{
    private val tickets=listOf("生理学实验" to "陈老师","生理学实验" to "李老师","医学统计学" to "周老师").mapIndexed{i,(course,teacher)->
        EvaluationTask(EvaluationId(2026,"3","sample"+i,"course"+i,"teacher"+i,"kind","example"),course,teacher,
            "演示班",if(i==2)"理论" else "实验",EvalState.PENDING,"-1","0")
    }
    override suspend fun list()=EvaluationBoard(tickets,true)
    override suspend fun form(task:EvaluationTask):LocalEvaluation{
        val choices=listOf("一般","优秀","良好","差")
        val questions=listOf(EvalQuestion("课程目标与课堂讲解",choices),EvalQuestion("教学内容与组织",choices.reversed()),
            EvalQuestion("讲解示范与课堂反馈",choices,if(task==tickets[1])2 else null))
        return LocalEvaluation(task,questions,if(task==tickets.last())1 else 0)
    }
}
