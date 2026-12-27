package cn.gdmuayn.campus

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cn.gdmuayn.core.*
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

val Ink=Color(0xff242743)
val Lemon=Color(0xffffe374)
val Sky=Color(0xffc7e9ff)
val Blush=Color(0xffffb4a5)
val Lilac=Color(0xffdad7ff)
val Mint=Color(0xffbdeadc)
val Hand=FontFamily(Font(R.font.kuaile))
val pastels=listOf(Sky,Mint,Lilac,Blush,Lemon,Color(0xffffd6e7))
val ink @Composable get()=MaterialTheme.colorScheme.onSurface

private fun Intent?.widgetDay(today:LocalDate):Long{
    val date=today.toEpochDay()
    if(this?.action!=SCHEDULE_ACTION)return date
    return getLongExtra(SCHEDULE_DAY,date).takeIf{it in date..date+730}?:date
}

class MainActivity:ComponentActivity(){
    private val model:CampusModel by viewModels()
    internal var widgetRoute by mutableStateOf<Intent?>(null)
        private set
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        if(intent.action==UTILITY_ACTION||intent.action==SCHEDULE_ACTION)widgetRoute=intent
    }
    override fun onResume(){
        super.onResume()
        model.onForeground()
        // Launchers may discard their cached RemoteViews during an upgrade or force-stop.
        CampusWidgets.refresh(this,CardKind.Classes)
        CampusWidgets.refresh(this,CardKind.Meters)
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { CampusTheme { CampusApp(model) } }
    }
}
@Composable fun CampusTheme(content:@Composable ()->Unit){
    val scheme=if(isSystemInDarkTheme()) darkColorScheme(
        primary=Color(0xffc4c4ff),onPrimary=Ink,primaryContainer=Color(0xff363655),onPrimaryContainer=Color.White,
        background=Color(0xff191927),surface=Color(0xff232439),onBackground=Color(0xfffffcf4),
        onSurface=Color(0xfffaf8ff),onSurfaceVariant=Color(0xffbfbfd4),outlineVariant=Color(0xff484861),
        secondaryContainer=Color(0xff464065),onSecondaryContainer=Color.White)
    else lightColorScheme(primary=Color(0xff4653c7),onPrimary=Color.White,primaryContainer=Color(0xffefeeff),
        onPrimaryContainer=Ink,background=Color(0xfffffefa),surface=Color.White,onBackground=Ink,onSurface=Ink,
        onSurfaceVariant=Color(0xff69697e),outlineVariant=Color(0xffe5e4ec),secondaryContainer=Lemon,onSecondaryContainer=Ink)
    MaterialTheme(colorScheme=scheme,content=content)
}
fun Context.school(portal:Boolean=false,timetable:Boolean=false,exams:Boolean=false){
    startActivity(Intent(this,SchoolActivity::class.java).putExtra("portal",portal).putExtra("timetable",timetable).putExtra("exams",exams))
}
fun Context.article(s:String){
    runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(s)))}.onFailure{Toast.makeText(this,"没有可用的浏览器",Toast.LENGTH_SHORT).show()}
}
@Composable fun Hint(text:String,modifier:Modifier=Modifier){
    Text(text,modifier,fontSize=13.sp,lineHeight=19.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable fun Label(text:String,action:String="",click:()->Unit={}){
    Row(Modifier.fillMaxWidth().padding(top=12.dp).heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically){
        Text(text,Modifier.weight(1f),fontFamily=Hand,fontSize=22.sp)
        if(action.isNotBlank())TextButton(onClick=click){Text(action,color=ink,fontSize=13.sp)}
    }
}
@Composable fun Panel(content:@Composable ColumnScope.()->Unit){
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
        Column(Modifier.padding(horizontal=14.dp,vertical=5.dp),content=content)
    }
}
@Composable fun Modifier.bounce(onClick:()->Unit):Modifier{
    val source=remember{MutableInteractionSource()}
    val active by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if(active).94f else 1f, spring(.46f,520f),label="贴纸回弹")
    return graphicsLayer{scaleX=scale;scaleY=scale}.clickable(interactionSource=source,indication=null,role=Role.Button,onClick=onClick)
}
@Composable fun CircleAction(icon:ImageVector,description:String,lemon:Boolean=false,click:()->Unit) {
    Box(Modifier.size(48.dp).bounce(click),contentAlignment=Alignment.Center){
        Box(Modifier.size(41.dp).background(if(lemon)Lemon else MaterialTheme.colorScheme.surface,CircleShape)
            .border(1.5.dp,ink,CircleShape),contentAlignment=Alignment.Center){
            Icon(icon,description,tint=if(lemon)Ink else ink,modifier=Modifier.size(21.dp))
        }
    }
}
@Composable fun PageHead(title:String,detail:String,controls:@Composable RowScope.()->Unit={}){
    Row(Modifier.fillMaxWidth().padding(top=12.dp,bottom=19.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text(title,fontSize=30.sp,lineHeight=36.sp,fontFamily=Hand)
            Spacer(Modifier.height(5.dp))
            Hint(detail)
        }
        controls()
    }
}
@Composable fun Sticker(icon:ImageVector,color:Color,tilt:Float=-4f){
    Box(Modifier.size(38.dp).rotate(tilt).background(color,RoundedCornerShape(13.dp)).border(1.45.dp,Ink,RoundedCornerShape(13.dp)),contentAlignment=Alignment.Center){
        Icon(icon,null,Modifier.size(21.dp),tint=Ink)
    }
}
@Composable fun Choice(icon:ImageVector,title:String,extra:String,shade:Color=Sky,onClick:(()->Unit)?=null){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if(onClick!=null)Modifier.clickable(onClick=onClick) else Modifier).padding(vertical=13.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
        Sticker(icon,shade)
        Column(Modifier.weight(1f)){Text(title,fontSize=16.sp,fontWeight=FontWeight.SemiBold);if(extra.isNotEmpty())Hint(extra)}
        if(onClick!=null)Icon(Icons.Outlined.KeyboardArrowRight,null,Modifier.size(21.dp))
    }
}
@Composable fun YellowButton(text:String,enabled:Boolean=true,onClick:()->Unit) {
    Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),
        border=BorderStroke(1.6.dp,ink),colors=ButtonDefaults.buttonColors(containerColor=Lemon,contentColor=Ink)){
        Text(text,fontSize=16.sp,fontWeight=FontWeight.Bold)
    }
}
@Composable private fun BottomStrip(index:Int,tap:(Int)->Unit){
    val names=listOf("今天","课表","教务","我的")
    val icons=listOf(Icons.Outlined.WbSunny,Icons.Outlined.CalendarMonth,Icons.Outlined.MenuBook,Icons.Outlined.PersonOutline)
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().padding(horizontal=17.dp,vertical=9.dp),contentAlignment=Alignment.Center){
        BoxWithConstraints(Modifier.widthIn(max=580.dp).fillMaxWidth().height(66.dp).background(MaterialTheme.colorScheme.surface,RoundedCornerShape(32.dp)).border(1.7.dp,ink,RoundedCornerShape(32.dp)).padding(6.dp)){
            val step=maxWidth/4
            val shift by animateDpAsState(step*index,spring(.65f,380f),label="栏目滑块")
            Box(Modifier.offset(x=shift).width(step).fillMaxHeight().background(Lemon,CircleShape))
            Row {
                names.forEachIndexed { i,n->
                    val color=if(i==index)Ink else MaterialTheme.colorScheme.onSurfaceVariant
                    val pop by animateFloatAsState(if(i==index)1.09f else 1f,spring(.37f,430f),label="导航图标")
                    Column(Modifier.width(step).fillMaxHeight().clip(CircleShape).selectable(selected=index==i,role=Role.Tab,onClick={tap(i)}),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
                        Icon(icons[i],null,tint=color,modifier=Modifier.size(21.dp).scale(pop))
                        Text(n,color=color,fontSize=11.sp,lineHeight=16.sp,fontWeight=if(i==index)FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun CampusApp(vm:CampusModel){
    val ctx=LocalContext.current
    val updates:UpdateModel=viewModel()
    val voice=remember(ctx){EgretVoice(ctx.applicationContext)}
    val clock by produceState(initialValue=now()){while(true){value=now();delay(15000)}}
    val today=clock.toLocalDate()
    val manual by vm.lessons.collectAsStateWithLifecycle()
    val classes by vm.classes.cached.collectAsStateWithLifecycle()
    val preferences by vm.calendar.current.collectAsStateWithLifecycle()
    val calendar=remember(preferences,classes){preferences.resolved(classes)}
    val exams by vm.exams.items.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    val all=remember(manual,classes,calendar,exams){manual+calendar.meetings(classes?.timetable)+exams}
    val activity=ctx as? MainActivity
    var fromDesk by rememberSaveable{mutableStateOf(activity?.intent?.action==SCHEDULE_ACTION)}
    var deskRequest by rememberSaveable{mutableIntStateOf(0)}
    var tab by rememberSaveable{mutableIntStateOf(if(activity?.intent?.action==SCHEDULE_ACTION)1 else 0)}
    var date by rememberSaveable{mutableLongStateOf(activity?.intent.widgetDay(today))}
    var edit by remember{mutableStateOf<Meeting?>(null)}
    var detail by remember{mutableStateOf<ClassPeriod?>(null)}
    var overlay by rememberSaveable{mutableStateOf(if ((ctx as? MainActivity)?.intent?.action == UTILITY_ACTION) "utilities" else "")}
    var calendarTab by rememberSaveable{mutableStateOf(false)}
    LaunchedEffect(activity?.widgetRoute){
        val action=activity?.widgetRoute?.action?:return@LaunchedEffect
        if(action==UTILITY_ACTION||action==SCHEDULE_ACTION){
            edit=null;detail=null
            overlay=if(action==UTILITY_ACTION)"utilities" else ""
            if(action==SCHEDULE_ACTION){
                tab=1;date=activity.widgetRoute.widgetDay(today)
                fromDesk=true;deskRequest++
            }
        }
    }
    val add:(Long)->Unit={day->
        val h=if(day==today.toEpochDay())(clock.hour+1).coerceIn(7,22)*60 else 480
        edit=Meeting(0,"新日程","","课程",day,h,h+90)
    }
    val select:(Meeting)->Unit={m->
        if(m.id>=0)edit=m else if(m.category=="考试") overlay="exams"
        else detail=classes?.timetable?.rows?.getOrNull(((-m.id-2).mod(1_000_000L)/64).toInt())
    }
    val open:(String)->Unit={overlay=it}
    StartupUpdateHost(updates,homeClear=tab==0&&overlay.isEmpty()&&edit==null&&detail==null)
    BackHandler(enabled=tab!=0||overlay!=""){if(overlay!="")overlay="" else tab=0}
    Scaffold(containerColor=MaterialTheme.colorScheme.background,bottomBar={if(overlay=="")BottomStrip(tab){if(it!=1)fromDesk=false;tab=it}}){pad->
        Box(Modifier.fillMaxSize().padding(pad),contentAlignment=Alignment.TopCenter){
            AnimatedContent(overlay.ifEmpty{tab.toString()},modifier=Modifier.widthIn(max=640.dp).fillMaxSize(),
                transitionSpec={(fadeIn(tween(180))+slideInVertically(spring(.74f,380f)){it/22}) togetherWith fadeOut(tween(95))},label="页面切换"){key->
                if(key=="feedback") FeedbackPage(close={overlay=""})
                else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp).padding(bottom=20.dp)){
                    when(key){
                        "0"->Home(clock,classes,calendar,all,feed,voice,add,select,{tab=1;date=today.toEpochDay()},{calendarTab=false;tab=2},open)
                        "1"->key(deskRequest){WeekView(vm,LocalDate.ofEpochDay(date),today,classes,calendar,manual+exams,
                            {date=it.toEpochDay()},add,select,{detail=it},open,initialDaily=fromDesk)}
                        "2"->Academic(feed,calendarTab,{calendarTab=it},vm::refresh,open)
                        "3"->MyPage(vm,manual,preferences,voice,{calendarTab=true;tab=2},open)
                        "bells"->BellEditor(vm.calendar,classes?.timetable?.period?:currentTerm(),classes,{overlay=""},{overlay="";calendarTab=true;tab=2})
                        "exams"->ExamList(exams,manual,{overlay=""}){edit=Meeting(0,"新日程","","考试",today.toEpochDay(),540,640)}
                        "reminders"->ReminderSettings{overlay=""}
                        "utilities"->UtilityPage{overlay=""}
                        "widgets"->WidgetPicker{overlay=""}
                        "update"->UpdatePage(updates){overlay=""}
                        "network"->ConnectionPage(vm){overlay=""}
                    }
                }
            }
        }
    }
    edit?.let{m-> EditLesson(m,all,{edit=null}){v,remove->vm.change(v,remove);date=v.day;edit=null} }
    detail?.let{row->ModalBottomSheet(onDismissRequest={detail=null},containerColor=MaterialTheme.colorScheme.background){
        Column(Modifier.navigationBarsPadding().padding(horizontal=20.dp).padding(bottom=26.dp).verticalScroll(rememberScrollState())){
            Text(row.course,fontFamily=Hand,fontSize=26.sp)
            val clockRanges=calendar.spans(row)
            for(range in clockRanges)Text(range.text,Modifier.padding(vertical=5.dp),fontSize=25.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
            if(clockRanges.size>1)Hint("已分开显示午间或晚间休息前后的上课时间。")
            Hint("星期"+"一二三四五六日"[row.weekday-1]+"  ·  第"+row.sections+"节    "+row.campusLabel)
            Choice(Icons.Outlined.Place,"地点",row.place.ifBlank{"学校未提供"},Blush)
            Choice(Icons.Outlined.Person,"教师",row.teacher.ifBlank{"学校未提供"},Sky)
            Choice(Icons.Outlined.DateRange,"教学周次",row.weeks,Mint)
            Choice(Icons.Outlined.Notifications,"课前提醒","设置提醒时间",Lemon){detail=null;overlay="reminders"}
            YellowButton("返回课表"){detail=null}
        }
    }}
}

@Composable private fun Home(clock:ZonedDateTime,data:LocalClasses?,cal:CampusCalendar,all:List<Meeting>,feed:FeedState,voice:EgretVoice,add:(Long)->Unit,
    select:(Meeting)->Unit,week:()->Unit,news:()->Unit,open:(String)->Unit) {
    val ctx=LocalContext.current
    val day=clock.toLocalDate().toEpochDay()
    val weekNo=cal.week(day)
    val hello=when(clock.hour){in 5..10->"早呀，同学！";in 11..13->"中午好呀！";in 14..17->"下午好呀！";in 18..22->"晚上好呀！";else->"夜深啦！"}
    PageHead(hello,clock.toLocalDate().shortDate()+if(weekNo!=null)"  ·  第 "+weekNo+" 周" else ""){
        CircleAction(Icons.Outlined.School,"查成绩"){ctx.school()}
        CircleAction(Icons.Outlined.Add,"添加日程",true){add(day)}
    }
    val upcoming=nextMeeting(all,day,clock.minuteOfDay())
    val m=upcoming?.meeting
    val rows=all.filter{it.on(day)}.sortedBy{it.from}
    val unscheduled=data?.timetable?.rows.orEmpty().filter { r->cal.monday!=null&&cal.academicTerm==data?.timetable?.period&&r.on(day,cal.monday!!)&&cal.time(r)==null }
    val empty=m==null||upcoming.date>day
    val pending=data!=null&&(cal.monday==null||cal.academicTerm!=data.timetable.period)
    val title=when{pending->"核对教学周";unscheduled.isNotEmpty()&&empty->"今天有课";m==null->"空闲时光";empty->"今天收工啦";m.from<=clock.minuteOfDay()->if(m.category=="考试")"考试中" else "进行中";else->"还有 "+(m.from-clock.minuteOfDay())+" 分钟"}
    val prompt=when{pending->"已收到学校课表";unscheduled.isNotEmpty()&&empty->"第 "+unscheduled.first().sections+" 节";m==null->"慢慢来呀";empty->if(upcoming.date==day+1)"明天" else LocalDate.ofEpochDay(upcoming.date).shortDate();else->clockText(m.from)}
    val picture=if(empty&&!pending&&unscheduled.isEmpty())R.drawable.egret_nap else R.drawable.egret_run
    val wink=remember{Animatable(0f)}
    var cheer by remember{mutableIntStateOf(0)}
    var greeting by remember{mutableStateOf("")}
    LaunchedEffect(cheer){
        if(cheer>0){
            val scene=greetingMoment(clock.minuteOfDay(),m?.takeIf{!empty},pending||unscheduled.isNotEmpty())
            greeting=voice.next(scene)
            wink.snapTo(1f)
            wink.animateTo(0f,spring(.33f,280f))
            delay(2100)
            greeting=""
        }
    }
    val shape=RoundedCornerShape(25.dp)
    Box(Modifier.fillMaxWidth().heightIn(min=194.dp).clip(shape).border(1.8.dp,ink,shape).bounce {
        when{pending->open("bells");unscheduled.isNotEmpty()&&empty->week();m!=null->select(m);else->add(day)}
    }){
        Image(painterResource(picture),null,Modifier.matchParentSize(),contentScale=ContentScale.FillBounds)
        Column(Modifier.fillMaxWidth(.56f).padding(start=17.dp,end=2.dp,top=18.dp,bottom=17.dp)){
            Surface(Modifier.graphicsLayer{rotationZ=-3f+wink.value*9f;translationY=wink.value*(-8).dp.toPx()}
                .semantics{liveRegion=androidx.compose.ui.semantics.LiveRegionMode.Polite},shape=RoundedCornerShape(16.dp),color=Color.White,border=BorderStroke(1.3.dp,Ink)){
                AnimatedContent(greeting.ifEmpty{title},label="小鹭的问候"){
                    Text(it,fontWeight=FontWeight.SemiBold,fontSize=12.sp,lineHeight=17.sp,modifier=Modifier.padding(horizontal=11.dp,vertical=5.dp),color=Ink)
                }
            }
            Spacer(Modifier.height(12.dp))
            AnimatedContent(prompt,label="时间变化",transitionSpec={fadeIn()+slideInVertically{it/4} togetherWith fadeOut()}){
                Text(it,fontFamily=if(it.contains(':'))FontFamily.Default else Hand,fontWeight=FontWeight.Bold,fontSize=if(it.contains(':'))40.sp else 21.sp,lineHeight=43.sp,color=Ink)
            }
            Text(when{pending->"设置第一周";unscheduled.isNotEmpty()&&empty->unscheduled.first().course;m==null->"加个小计划";else->m.title},
                fontFamily=Hand,fontSize=21.sp,lineHeight=26.sp,maxLines=2,overflow=TextOverflow.Ellipsis,color=Ink)
            Spacer(Modifier.height(12.dp))
            if(m!=null&&!pending&&!empty)Text("至 "+clockText(m.until),fontSize=13.sp,color=Ink,fontWeight=FontWeight.SemiBold)
            Text(when{pending->"选择校区与作息 →";unscheduled.isNotEmpty()&&empty->unscheduled.first().place;m==null->"＋ 添加日程";empty->clockText(m.from)+" – "+clockText(m.until);else->m.place.ifBlank{m.category}},
                fontSize=13.sp,lineHeight=17.sp,color=Ink,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Box(Modifier.matchParentSize(),contentAlignment=Alignment.CenterEnd) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(.43f)
                .semantics {contentDescription="和小鹭打招呼"}
                .clickable(interactionSource=remember{MutableInteractionSource()},indication=null){cheer++}) {
                if(cheer>0)Icon(Icons.Outlined.Favorite,null,Modifier.align(Alignment.TopStart).padding(7.dp)
                    .graphicsLayer{alpha=(kotlin.math.abs(wink.value)*2).coerceAtMost(1f);translationY=-16.dp.toPx()*(1-wink.value);rotationZ=-18f},tint=Color(0xffed6654))
            }
        }
    }
    HomeUtilities(clock.toEpochSecond()){open("utilities")}
    Label("今天的安排","看周课表 ›",week)
    if(rows.isEmpty()&&unscheduled.isEmpty()) {
        if(pending)Hint("确认第一教学周后，小鹭会把学校课程排到对应日期。")
        else if(data==null)Choice(Icons.Outlined.CalendarMonth,"同步学校课表","登录后获取本学期安排",Mint){ctx.school(timetable=true)}
        else Hint("今天还没有定时日程。")
    }
    Timeline(rows,clock.minuteOfDay(),select)
    for(r in unscheduled)Choice(Icons.Outlined.Schedule,r.course,"第 "+r.sections+" 节 · "+r.place,Sky,week)
    if(unscheduled.isNotEmpty())TextButton(onClick={open("bells")}){Text("校准上课时间，加入提醒")}
    val first=feed.feed?.notices?.firstOrNull()
    Spacer(Modifier.height(19.dp))
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(MaterialTheme.colorScheme.primaryContainer).clickable(onClick=news).padding(16.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Icon(Icons.Outlined.Campaign,null,tint=MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)){Text("教务小纸条",color=MaterialTheme.colorScheme.primary,fontSize=12.sp,fontWeight=FontWeight.Bold)
            Text(first?.title?:"查看学校通知",maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=14.sp,lineHeight=20.sp)}
        Icon(Icons.Outlined.NorthEast,null,Modifier.size(17.dp))
    }
}
@Composable fun Timeline(rows:List<Meeting>,minute:Int,select:(Meeting)->Unit){
    val next=rows.firstOrNull{it.until>minute}
    rows.forEachIndexed{i,m->
        val ended=minute>=m.until
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable{select(m)}.padding(vertical=13.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Column(Modifier.width(53.dp)){Text(clockText(m.from),fontWeight=FontWeight.SemiBold,fontSize=16.sp);Hint(clockText(m.until))}
            Sticker(when{m.category=="考试"->Icons.Outlined.Assignment;m.category=="实验"||m.title.contains("实验")->Icons.Outlined.Science;else->Icons.Outlined.MenuBook},
                if(next==m)Lemon else pastels[(i+2)%pastels.size],if(i%2==0)-5f else 5f)
            Column(Modifier.weight(1f)){
                Text(m.title,fontSize=16.sp,fontWeight=FontWeight.SemiBold,color=if(ended)MaterialTheme.colorScheme.onSurfaceVariant else ink)
                Hint(listOf(m.category,m.place,m.note).filter(String::isNotBlank).joinToString(" · "))
                if(rows.any{it!=m&&it.from<m.until&&it.until>m.from})Text("时间重叠",fontSize=12.sp,color=MaterialTheme.colorScheme.error)
            }
            if(m==next&&minute>=0)Text(if(m.from<=minute)"进行中" else "下一项",Modifier.background(Color(0xfffff1bb),CircleShape).padding(horizontal=10.dp,vertical=4.dp),fontSize=12.sp,color=Ink)
            else Icon(if(ended)Icons.Outlined.CheckCircle else Icons.Outlined.KeyboardArrowRight,null,Modifier.size(18.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(i<rows.lastIndex)HorizontalDivider(Modifier.padding(start=116.dp),color=MaterialTheme.colorScheme.outlineVariant)
    }
}
