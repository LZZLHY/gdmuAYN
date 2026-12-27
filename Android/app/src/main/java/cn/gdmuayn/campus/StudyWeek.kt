package cn.gdmuayn.campus

import android.app.TimePickerDialog
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.gdmuayn.core.*
import java.time.LocalDate

/** The highlighter is drawn behind the lettering and follows its measured width. */
@Composable
internal fun WeekTitle(
    label:String,
    dateRange:String,
    returnLabel:String?,
    onReturn:()->Unit,
    sync:()->Unit,
    add:()->Unit,
    menu:@Composable (dismiss:()->Unit)->Unit
){
    var expanded by remember { mutableStateOf(false) }
    val stroke=remember { Animatable(0f) }
    val chevron by animateFloatAsState(if(expanded)180f else 0f,tween(165),label="周次菜单")
    val tint=if(isSystemInDarkTheme())Lemon.copy(alpha=.36f) else Lemon.copy(alpha=.84f)
    LaunchedEffect(label,dateRange){
        stroke.snapTo(0f)
        stroke.animateTo(1f,tween(280,easing=FastOutSlowInEasing))
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top=6.dp,bottom=8.dp)) {
        val scale=LocalDensity.current.fontScale
        val compact=maxWidth<320.dp||scale>1.18f
        val showInTitle=!compact&&returnLabel!=null
        Column {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)){
                    Row(Modifier.heightIn(min=48.dp).bounce {expanded=true},
                        verticalAlignment=Alignment.CenterVertically) {
                        AnimatedContent(label,modifier=Modifier.weight(1f,fill=false),transitionSpec={
                            (fadeIn(tween(150))+slideInVertically(spring(.68f,480f)){it/5}) togetherWith fadeOut(tween(75))
                        },label="当前教学周"){value->
                            Text(value,fontFamily=Hand,fontSize=if(compact)26.sp else 29.sp,
                                lineHeight=if(compact)34.sp else 38.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                                modifier=Modifier.drawBehind {
                                    val p=stroke.value
                                    if(p>0f)drawLine(tint,
                                        Offset(size.width*.05f,size.height*.82f),
                                        Offset(size.width*(.05f+.89f*p),size.height*(.82f-.055f*p)),
                                        size.height*.225f,StrokeCap.Round)
                                })
                        }
                        Icon(Icons.Outlined.KeyboardArrowDown,"跳转教学周",
                            Modifier.padding(start=3.dp).size(20.dp).graphicsLayer {rotationZ=chevron})
                    }
                    DropdownMenu(expanded,{expanded=false}){menu{expanded=false}}
                }
                AnimatedVisibility(showInTitle,enter=expandHorizontally()+fadeIn(),exit=shrinkHorizontally()+fadeOut()){
                    BackToDate(returnLabel,onReturn)
                }
                IconButton(onClick=sync,modifier=Modifier.size(48.dp)){
                    Icon(Icons.Outlined.Sync,"同步学校课表",Modifier.size(23.dp))
                }
                Box(Modifier.size(48.dp).bounce(add),contentAlignment=Alignment.Center){
                    val shape=RoundedCornerShape(14.dp)
                    Box(Modifier.size(40.dp).background(Lemon,shape).border(1.6.dp,ink,shape),contentAlignment=Alignment.Center){
                        Icon(Icons.Outlined.Add,"＋ 添加",Modifier.size(23.dp),tint=Ink)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min=22.dp),verticalAlignment=Alignment.CenterVertically){
                Hint(dateRange,Modifier.weight(1f))
                if(compact&&returnLabel!=null)BackToDate(returnLabel,onReturn)
            }
        }
    }
}

@Composable private fun BackToDate(label:String?,onClick:()->Unit){
    // Keep the outgoing label visible until the exit animation completes.
    var visibleLabel by remember {mutableStateOf(label.orEmpty())}
    SideEffect { if(label!=null)visibleLabel=label }
    Box(Modifier.heightIn(min=48.dp).bounce(onClick).padding(horizontal=3.dp),contentAlignment=Alignment.Center){
        Text(visibleLabel,Modifier.background(MaterialTheme.colorScheme.primaryContainer,CircleShape)
            .padding(horizontal=13.dp,vertical=7.dp),fontWeight=FontWeight.SemiBold,
            fontSize=13.sp,lineHeight=18.sp,color=MaterialTheme.colorScheme.primary)
    }
}

internal fun weekRange(monday:LocalDate):String{
    val sunday=monday.plusDays(6)
    val first=if(monday.year==sunday.year)"" else monday.year.toString()+" 年 "
    val finish=when {
        monday.year!=sunday.year->sunday.year.toString()+" 年 "+sunday.monthValue+" 月 "
        monday.month!=sunday.month->sunday.monthValue.toString()+" 月 "
        else->""
    }
    return first+monday.monthValue+" 月 "+monday.dayOfMonth+" 日 – "+finish+sunday.dayOfMonth+" 日"
}

@Composable fun WeekView(vm:CampusModel,date:LocalDate,today:LocalDate,data:LocalClasses?,cal:CampusCalendar,manual:List<Meeting>,
    onDate:(LocalDate)->Unit,add:(Long)->Unit,select:(Meeting)->Unit,detail:(ClassPeriod)->Unit,open:(String)->Unit,
    initialDaily:Boolean=false){
    val ctx=LocalContext.current
    val term=data?.timetable?.period
    val status by vm.classes.status.collectAsStateWithLifecycle()
    val changes by vm.classes.differences.collectAsStateWithLifecycle()
    val mapped=cal.monday!=null&&cal.academicTerm==term
    val actual=if(mapped)cal.week(date.toEpochDay()) else null
    var preview by rememberSaveable(term?.label) {mutableIntStateOf(1)}
    val school=data?.timetable?.rows.orEmpty()
    val monday=date.minusDays(date.dayOfWeek.value.toLong()-1)
    val week=actual?:preview
    val raw=school.isNotEmpty()&&!mapped
    val showWeek=if(mapped)actual else preview
    val rows=remember(school,showWeek){school.filter { showWeek in it.index }}
    val maxWeek=school.flatMap{it.index}.maxOrNull()?.coerceAtLeast(1)?:24
    var list by rememberSaveable{mutableStateOf(false)}
    var diffs by remember {mutableStateOf(false)}
    var daily by rememberSaveable {mutableStateOf(initialDaily)}
    var clockSheet by remember {mutableStateOf(false)}
    val minute by produceState(now().minuteOfDay()){while(true){value=now().minuteOfDay();kotlinx.coroutines.delay(15000)}}
    val timetableRows=remember(cal,data){cal.meetings(data?.timetable)}
    var pick by remember(showWeek,monday,school,raw){mutableStateOf<List<ClassPeriod>>(emptyList())}
    val day:(LocalDate)->Unit={next->pick=emptyList();onDate(next)}
    val focus=remember(rows,pick,date,today,minute,cal,raw){
        coursesInFocus(rows,pick,date,today,minute,cal,raw)
    }
    val focused=focus.firstOrNull()
    val axis=if(focused==null)cal.bells else data?.axis(focused,cal)?:cal.bells
    val axisLabel=focused?.campusLabel?.ifBlank{null}?:cal.campus
    val colors=remember(school){school.map{it.course}.distinct().sorted().withIndex().associate{it.value to pastels[it.index%pastels.size]}}
    val move:(Int)->Unit={delta->if(raw)preview=(preview+delta).coerceIn(1,maxWeek) else day(date.plusWeeks(delta.toLong()))}
    WeekTitle(
        label=if(raw||actual!=null)"第 $week 周" else "周课表",
        dateRange=if(raw)"按教学周预览，待校准" else weekRange(monday),
        returnLabel=when{raw&&preview!=1->"首周";!raw&&date!=today->"回到今天";else->null},
        onReturn={if(raw){pick=emptyList();preview=1}else day(today)},
        sync={ctx.school(timetable=true)},add={add(date.toEpochDay())}
    ){dismiss->
        if(!raw)DropdownMenuItem(text={Text("回到今天")},onClick={day(today);dismiss()})
        if(raw||mapped)for(n in 1..maxWeek)DropdownMenuItem(text={Text("第 $n 周")},onClick={
            if(raw)preview=n else cal.monday?.let{day(LocalDate.ofEpochDay(it+7L*(n-1)))}
            dismiss()
        })
        DropdownMenuItem(text={Text("校区与作息")},onClick={dismiss();open("bells")})
    }
    Row(Modifier.fillMaxWidth().padding(bottom=5.dp),verticalAlignment=Alignment.CenterVertically){
        Row(Modifier.weight(1f).clip(CircleShape).clickable { clockSheet=true }.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
            Icon(Icons.Outlined.Schedule,null,Modifier.size(17.dp),tint=MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(5.dp))
            Text(if(axis.isEmpty())"查看作息" else axisLabel.ifBlank{"学校"}+" · "+axis.size+" 节",
                fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.SemiBold)
            Icon(Icons.Outlined.KeyboardArrowDown,null,Modifier.size(16.dp))
        }
        if(!raw)Row(Modifier.background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.48f),CircleShape).padding(3.dp)) {
            listOf("周","日").forEachIndexed {i,label->
                val selected=daily==(i==1)
                val tone by animateColorAsState(if(selected)Lemon else Color.Transparent,tween(175),label="视图选择")
                Box(Modifier.width(49.dp).height(34.dp).clip(CircleShape).background(tone).bounce{daily=i==1}
                    .semantics{contentDescription=label+"视图"},contentAlignment=Alignment.Center){
                    Text(label,fontSize=14.sp,fontWeight=FontWeight.Bold,color=if(selected)Ink else ink)
                }
            }
        }
    }
    if(clockSheet)HoursSheet(axis,axisLabel,data,cal,{clockSheet=false}){clockSheet=false;open("bells")}
    if(raw||data==null&&!daily)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        TextButton(onClick={if(raw)open("bells")else ctx.school(timetable=true)}){Text(if(raw)"设置第一教学周" else "登录并同步课表")}
        Spacer(Modifier.weight(1f))
        TextButton(onClick={move(-1)},enabled=!raw||week>1){Text("上周")}
        TextButton(onClick={move(1)},enabled=!raw||week<maxWeek){Text("下周")}
    }
    if(changes.isNotBlank())TextButton(onClick={diffs=true}){Text("查看最近的课表变化  ›")}
    if(diffs)AlertDialog(onDismissRequest={diffs=false},title={Text("最近的课表变化",fontFamily=Hand)},text={
        Text(changes,Modifier.verticalScroll(rememberScrollState()),fontSize=14.sp)
    },confirmButton={TextButton(onClick={diffs=false}){Text("知道了")}})
    AnimatedContent(daily&&!raw,transitionSpec={
        (slideInVertically(spring(.77f,400f)){it/10}+fadeIn(tween(165))) togetherWith fadeOut(tween(110))
    },label="周日切换"){dayMode->
    Column(Modifier.fillMaxWidth().then(if(dayMode)Modifier.pointerInput(date){
        var amount=0f
        detectHorizontalDragGestures(onDragStart={amount=0f},onDragEnd={
            if(kotlin.math.abs(amount)>50.dp.toPx())day(date.plusDays(if(amount>0)-1 else 1))
        }){change,dx->change.consume();amount+=dx}
    }else Modifier)){
    if(dayMode){
        WeekPicker(date,today,timetableRows+manual,day)
        Label(date.shortDate(),"选日期"){pickDate(ctx,date,day)}
        val same=(timetableRows+manual).filter{it.on(date.toEpochDay())}.sortedBy{it.from}
        val noTime=rows.filter{it.weekday==date.dayOfWeek.value&&cal.time(it)==null}
        if(same.isEmpty()&&noTime.isEmpty())Panel{Hint("这一天还没有安排",Modifier.padding(vertical=20.dp))}
        AnimatedContent(date,transitionSpec={val sign=if(targetState>initialState)1 else -1
            (fadeIn()+slideInHorizontally{it*sign/7}) togetherWith fadeOut(tween(100))},label="日程滑入"){selectedDay->
            Column {
                val dates=(timetableRows+manual).filter{it.on(selectedDay.toEpochDay())}.sortedBy{it.from}
                Timeline(dates,if(selectedDay==today)minute else -1,select)
            }
        }
        for(entry in noTime)Choice(Icons.Outlined.Schedule,entry.course,"第 "+entry.sections+" 节 · "+entry.place,Sky){detail(entry)}
    }else{
    if(focused!=null){
        AnimatedContent(focused,transitionSpec={fadeIn()+scaleIn(initialScale=.96f,animationSpec=spring(.52f,420f)) togetherWith fadeOut(tween(95))},label="展开课签"){row->
            Row(Modifier.padding(vertical=4.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xfffff1c3))
                .clickable {detail(row)}.padding(horizontal=13.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Sticker(Icons.Outlined.Science,Lemon)
                Column(Modifier.weight(1f)){
                    Text(row.course,color=Ink,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                    val spans=cal.spans(row).joinToString(" / "){ it.text }
                    Text(listOfNotNull(spans.ifBlank{null},"第 "+row.sections+" 节",row.place.ifBlank{null}).joinToString(" · "),color=Ink,fontSize=13.sp,lineHeight=18.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                Icon(Icons.Outlined.KeyboardArrowRight,"课程详情",tint=Ink)
            }
        }
        for(other in focus.drop(1)) TextButton(onClick={detail(other)}){Text("同一时段 · "+other.course)}
    }
    Box(Modifier.fillMaxWidth().pointerInput(raw,week,date,maxWeek){
        var delta=0f
        detectHorizontalDragGestures(onDragStart={delta=0f},onDragEnd={
            if(kotlin.math.abs(delta)>48.dp.toPx())move(if(delta>0)-1 else 1)
        }){change,x->change.consume();delta+=x}
    }){
        AnimatedContent(if(raw)week.toLong() else monday.toEpochDay(),
            transitionSpec={val dir=if(targetState>initialState)1 else -1
                (slideInHorizontally(spring(.75f,360f)){dir*it/2}+fadeIn(tween(175))) togetherWith
                    (slideOutHorizontally(tween(170)){-dir*it/2}+fadeOut(tween(130)))},label="翻动周历"){k->
            val start=if(raw)monday else LocalDate.ofEpochDay(k)
            val active=if(raw)k.toInt() else cal.week(k)
            val drawn=if(mapped||raw)school.filter{active in it.index} else emptyList()
            BoundGrid(start,date,raw,drawn,if(raw)emptyList()else manual,cal.copy(bells=axis),focused,colors,
                day,{pick=it},select,today,minute){clockSheet=true}
        }
    }

    }
    }
    }
    if(!raw&&data!=null&&!daily){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick={move(-1)}){Text("上周")}
            TextButton(onClick={move(1)}){Text("下周")}
            Spacer(Modifier.weight(1f))
            TextButton(onClick={pickDate(ctx,date,day)}){Text("选日期")}
        }
    }
    if(status.isNotBlank())Hint(status)
    if(data?.restoredHours==true)Hint("部分节次暂时使用上一次成功同步的校方时间。")
    if(!daily||raw){
    Label(if(raw)"具体日期的日程" else date.shortDate(),"＋ 添加日程"){add(date.toEpochDay())}
    val onDay=manual.filter{it.on(date.toEpochDay())}.sortedBy{it.from}
    Timeline(onDay,if(date==today)now().minuteOfDay() else -1,select)
    if(onDay.isEmpty())Hint("当天暂无手动日程或已导入的考试。")
    }
    Choice(Icons.Outlined.Settings,"校区与作息",cal.campus.ifEmpty{"未选择校区"},Lemon){open("bells")}
    Choice(Icons.Outlined.MenuBook,"学校课表原始安排",if(data==null)"查看教务系统" else data.timetable.period.label+" · "+data.timetable.rows.size+" 条",Lilac){if(data==null)ctx.school(true)else list=!list}
    if(list)SchoolRows(data,date,if(mapped)cal.monday else null,true)
    if(school.any{it.index.isEmpty()})Hint("有特殊周次，展开学校课表原始安排核对。")
}

@Composable private fun BoundGrid(monday:LocalDate,date:LocalDate,raw:Boolean,school:List<ClassPeriod>,manual:List<Meeting>,
              cal:CampusCalendar,focused:ClassPeriod?,colors:Map<String,Color>,day:(LocalDate)->Unit,choose:(List<ClassPeriod>)->Unit,select:(Meeting)->Unit,
              today:LocalDate,minute:Int,hours:()->Unit){
    val slots=maxOf(school.maxOfOrNull{it.last}?:0,cal.bells.keys.maxOrNull()?:0,12).coerceAtMost(40)
    val scale=LocalDensity.current.fontScale.coerceIn(1f,1.7f)
    val height=if(cal.bells.isEmpty())37.dp*scale else 39.dp*scale
    val left=if(cal.bells.isEmpty())32.dp else 59.dp*scale
    fun y(index:Int)=61.dp+height*(index-1)
    val surface=MaterialTheme.colorScheme.surface
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top=12.dp)){
        val cw=(maxWidth-left-6.dp)/7
        Box(Modifier.fillMaxWidth().height(76.dp+height*slots).background(surface,RoundedCornerShape(21.dp)).border(1.7.dp,ink,RoundedCornerShape(21.dp))){
            Box(Modifier.offset(2.dp,12.dp).width(left-3.dp).height(46.dp).bounce(hours),contentAlignment=Alignment.Center){
                Icon(Icons.Outlined.AccessTime,"查看全部节次时间",Modifier.size(19.dp),tint=MaterialTheme.colorScheme.primary)
            }
            for(i in 1..slots){
                val b=cal.bells[i]
                val onNow=!raw&&date==today&&today in monday..monday.plusDays(6)&&b!=null&&minute in b.from until b.until
                val sep=b!=null && cal.bells[i-1]?.let{b.from-it.until>=45}==true
                HorizontalDivider(Modifier.offset(y=y(i)-1.dp).padding(horizontal=7.dp),thickness=if(sep)1.6.dp else .55.dp,
                    color=if(sep)MaterialTheme.colorScheme.primary.copy(alpha=.42f) else MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.offset(2.dp,y(i)).height(height-2.dp).width(left-3.dp).clip(RoundedCornerShape(8.dp))
                    .background(if(onNow)Lemon else Color.Transparent).clickable(onClick=hours),
                    horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                    Text(i.toString(),Modifier.width(if(b==null)23.dp else 14.dp*scale),fontSize=10.sp,fontWeight=FontWeight.Bold,color=if(onNow)Ink else MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center,maxLines=1)
                    if(b!=null){
                        Spacer(Modifier.width(2.dp))
                        Column(horizontalAlignment=Alignment.CenterHorizontally){
                            Text(clockText(b.from),fontSize=11.sp,lineHeight=15.sp,maxLines=1,fontWeight=FontWeight.Bold,color=if(onNow)Ink else ink)
                            Text(clockText(b.until),fontSize=10.sp,lineHeight=14.sp,maxLines=1,color=if(onNow)Ink else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            for(i in 0..6){
                val d=monday.plusDays(i.toLong())
                val x=left+cw*i
                val current=!raw&&d==date
                if(current)Box(Modifier.offset(x,11.dp).width(cw-1.dp).height(55.dp+height*slots).background(Lemon.copy(alpha=.22f),RoundedCornerShape(13.dp)))
                Column(Modifier.offset(x,11.dp).width(cw).height(48.dp).semantics{
                    selected=current
                    if(!raw)contentDescription=d.shortDate()
                }.clickable(enabled=!raw){day(d)},horizontalAlignment=Alignment.CenterHorizontally){
                    if(!raw)Text("一二三四五六日"[i].toString(),fontSize=12.sp,lineHeight=18.sp)
                    if(!raw)Box(Modifier.size(24.dp).background(if(current)Ink else Color.Transparent,CircleShape),contentAlignment=Alignment.Center){
                        Text(d.dayOfMonth.toString(),fontSize=13.sp,lineHeight=15.sp,fontWeight=FontWeight.Bold,color=if(current)Color.White else ink)
                    }else Text("周"+("一二三四五六日"[i]),Modifier.padding(top=13.dp),fontSize=13.sp,fontWeight=FontWeight.Bold)
                }
                val groups=mutableListOf<MutableList<ClassPeriod>>()
                for(row in school.filter{it.weekday==i+1}.sortedBy{it.first}){
                    if(groups.isEmpty()||groups.last().maxOf{it.last}<row.first)groups.add(mutableListOf())
                    groups.last().add(row)
                }
                for(group in groups){
                    val row=group.first()
                    val span=group.maxOf{it.last}-row.first+1
                    val hot=focused!=null&&focused in group
                    val color by animateColorAsState(if(hot)Ink else colors[row.course]?:Sky,tween(160),label="课签选中")
                    val caption=if(group.size>1)"+"+(group.size-1)+" 门" else Regex("[A-Za-z]?\\d{2,4}[A-Za-z]?$").find(row.place)?.value?:row.place
                    val tag=if(group.size>1)"同一时段 "+group.size+" 门课" else row.course
                    val font=if(cw<43.dp)10.sp else 11.sp
                    Column(Modifier.offset(x+1.dp,62.dp+height*(row.first-1)).width(cw-3.dp).height(height*span-4.dp)
                        .clip(RoundedCornerShape(9.dp)).background(color).semantics {contentDescription=tag+" 第"+row.sections+"节";selected=hot}
                        .bounce { if(!raw)day(d);choose(group) }.padding(horizontal=2.dp,vertical=4.dp),
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.SpaceBetween){
                        Text(row.course,fontSize=font,lineHeight=13.sp,fontWeight=FontWeight.SemiBold,color=if(hot)Lemon else Ink,textAlign=TextAlign.Center,
                            maxLines=if(span==1)1 else span*2-1,overflow=TextOverflow.Ellipsis)
                        if(span>1||group.size>1)Text(caption,fontSize=10.sp,lineHeight=12.sp,color=if(hot)Color.White else Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                val plans=manual.filter{it.on(d.toEpochDay())}
                if(plans.isNotEmpty()){
                    Box(Modifier.offset(x+cw/2-2.dp,54.dp).size(5.dp).background(Color(0xffed725d),CircleShape))
                    val occupied=mutableSetOf<Int>()
                    for(m in plans.sortedBy{it.from}){
                        val matches=cal.bells.filterValues{it.from<m.until&&it.until>m.from}.keys.filter{it in 1..slots}.sorted()
                        if(matches.isEmpty()||matches.any {it in occupied}||groups.flatten().any{r->matches.any{it in r.first..r.last}})continue
                        occupied.addAll(matches)
                        val span=matches.last()-matches.first()+1
                        Box(Modifier.offset(x+1.dp,62.dp+height*(matches.first()-1)).width(cw-3.dp).height(height*span-4.dp).clip(RoundedCornerShape(8.dp)).background(Blush).bounce{select(m)}.padding(3.dp)){
                            Text(m.title,color=Ink,fontSize=10.sp,lineHeight=12.sp,maxLines=span*2,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if(school.isEmpty()&&manual.none{m->(0..6).any{m.on(monday.toEpochDay()+it)}&&cal.bells.values.any{it.from<m.until&&it.until>m.from}}){
                Column(Modifier.align(Alignment.Center).background(surface,RoundedCornerShape(18.dp)).padding(horizontal=16.dp,vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Text(if(raw)"这周暂无已排课程" else "这周没有已排节次",fontFamily=Hand,fontSize=18.sp)
                    Hint(if(raw)"左右滑动可查看其他教学周" else "用右上角的 ＋ 添加日程")
                }
            }
        }
        for(i in 0..6)Box(Modifier.offset(left+cw*i+cw/2-4.dp,(-8).dp).width(9.dp).height(19.dp).background(surface,CircleShape).border(1.5.dp,ink,CircleShape))
    }
}

@Composable fun BellEditor(store:CalendarStore,term:Term,data:LocalClasses?,close:()->Unit,calendar:()->Unit){
    val ctx=LocalContext.current
    var cal by remember{mutableStateOf(store.current.value)}
    var error by remember{mutableStateOf("")}
    var count by remember{mutableIntStateOf(maxOf(12,cal.bells.keys.maxOrNull()?:0))}
    var pending by remember(cal.campus){mutableStateOf<Map<Int,Pair<Int?,Int?>>>(cal.bells.mapValues{it.value.from to it.value.until})}
    PageHead("校区与作息",term.label){CircleAction(Icons.Outlined.Close,"返回",click=close)}
    val official=data?.hours?.values?.singleOrNull{it.label==cal.campus}
    val anchor=if(cal.academicTerm==term)cal.monday?:data?.dates?.monday else data?.dates?.monday
    Hint("学校课程优先使用对应校区的教务作息。这里可以分校区补充缺少的节次，不影响其他校区。")
    if(data!=null&&data.hours.isNotEmpty())Hint("已同步 "+data.hours.values.joinToString("、"){it.label.ifBlank{"学校"}+" "+it.slots.size+" 节"}+"。个人校区仍由你选择。",Modifier.padding(top=7.dp))
    Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
        for(c in listOf("东莞校区","湛江校区"))FilterChip(cal.campus==c,{if(cal.campus!=c){cal=store.load(c);count=maxOf(12,cal.bells.keys.maxOrNull()?:0);error=""}},{Text(c)},modifier=Modifier.weight(1f).heightIn(min=48.dp))
    }
    Label("第一教学周","查看校历",calendar)
    Choice(Icons.Outlined.DateRange,"选择第一周的周一",anchor?.let{LocalDate.ofEpochDay(it).toString()+if(it==data?.dates?.monday)" · 校方校历" else " · 手动"}?:"尚未设置",Sky){
        pickDate(ctx,anchor?.let(LocalDate::ofEpochDay)?:now().toLocalDate()){d->cal=cal.copy(monday=d.minusDays(d.dayOfWeek.value-1L).toEpochDay(),academicTerm=term)}
    }
    if(data?.dates!=null&&cal.monday!=null)TextButton(onClick={cal=cal.copy(monday=null,academicTerm=term)}){Text("跟随学校校历")}
    Label("上课时间","添加节次"){if(count<40)count++}
    for(i in 1..count){
        val slot=pending[i]
        val schoolTime=official?.slots?.get(i)
        if(schoolTime!=null){
            Row(Modifier.fillMaxWidth().padding(vertical=12.dp),horizontalArrangement=Arrangement.SpaceBetween){
                Text("第 "+i+" 节",fontSize=14.sp);Text(schoolTime.text,fontSize=16.sp,fontWeight=FontWeight.Bold);Hint("教务")
            }
            continue
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Text("第 "+i+" 节",Modifier.weight(.9f),fontSize=13.sp)
            for(side in 0..1){
                val minutes=if(side==0)slot?.first else slot?.second
                OutlinedButton(onClick={
                    val initial=minutes?:if(side==0)480 else ((slot?.first?:480)+45).coerceAtMost(1439)
                    TimePickerDialog(ctx,{_,h,m->val time=h*60+m
                        pending=pending+(i to (if(side==0)time to slot?.second else slot?.first to time));error=""
                    },initial/60,initial%60,true).show()
                },modifier=Modifier.weight(1.2f),contentPadding=PaddingValues(4.dp)){
                    Text(minutes?.let(::clockText)?:if(side==0)"开始" else "结束",fontSize=13.sp)
                }
            }
            IconButton(onClick={pending=pending-i;error=""},enabled=slot!=null){Icon(Icons.Outlined.Clear,"清除第"+i+"节")}
        }
    }
    if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
    YellowButton("保存设置"){
        val entries=pending.mapNotNull{(n,s)->val a=s.first;val b=s.second;if(a!=null&&b!=null&&a<b)n to Bell(a,b)else null}.toMap()
        error=when{
            cal.campus.isBlank()->"先选择校区"
            anchor==null->"请选择第一教学周"
            entries.size!=pending.size->"每一节都需要有效的开始和结束时间"
            entries.toSortedMap().values.zipWithNext().any{(a,b)->a.until>b.from}->"节次时间有重叠或先后顺序错误"
            else->{store.save(cal.copy(monday=anchor.takeUnless{it==data?.dates?.monday},bells=entries,academicTerm=term));close();""}
        }
    }
}
