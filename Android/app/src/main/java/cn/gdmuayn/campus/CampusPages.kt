package cn.gdmuayn.campus

import android.appwidget.AppWidgetManager
import android.content.*
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.gdmuayn.core.*
import java.time.LocalDate

@Composable fun Academic(feed:FeedState,calendar:Boolean,setCalendar:(Boolean)->Unit,refresh:()->Unit,open:(String)->Unit){
    val ctx=LocalContext.current
    PageHead("教务小站","个人教务由本机直连学校"){CircleAction(Icons.Outlined.Refresh,"刷新",click=refresh)}
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(23.dp)).border(1.8.dp,ink,RoundedCornerShape(23.dp)).background(Lilac).bounce{ctx.school()}.padding(16.dp),verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.weight(1f)){
            Text("看看成绩",fontSize=25.sp,fontFamily=Hand,color=Ink)
            Text("总评、平时分与更多分项",fontSize=13.sp,color=Ink)
            Spacer(Modifier.height(8.dp))
            Icon(Icons.Outlined.NorthEast,"成绩查询",tint=Ink)
        }
        Image(painterResource(R.drawable.egret_peek),null,Modifier.width(100.dp).height(90.dp).rotate(-5f).clip(CircleShape).background(Color.White))
    }
    Spacer(Modifier.height(10.dp))
    Choice(Icons.Outlined.Assignment,"考试安排","校方考试表与个人考试",Lemon){open("exams")}
    Choice(Icons.Outlined.RateReview,"评教助手","查看进度 · 一键整理未评问卷",Blush){
        ctx.startActivity(Intent(ctx,SchoolActivity::class.java).putExtra("evaluation",true))
    }
    Choice(Icons.Outlined.AccountBalance,"学校教务系统","课表、考试、选课与更多服务",Mint){ctx.school(true)}
    Label("教务小纸条",if(feed.working)"同步中" else "刷新",refresh)
    Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
        FilterChip(!calendar,{setCalendar(false)},{Text("教务通知")},shape=CircleShape)
        FilterChip(calendar,{setCalendar(true)},{Text("学校校历")},shape=CircleShape)
    }
    val updated=if(calendar)feed.feed?.calendarAt else feed.feed?.noticesAt
    Hint(feed.status+(updated?.let{" · "+it.shortStamp()}.orEmpty()),Modifier.clickable{open("network")}.padding(vertical=5.dp))
    val entries=if(calendar)feed.feed?.calendars.orEmpty() else feed.feed?.notices.orEmpty()
    for(entry in entries){
        Row(Modifier.fillMaxWidth().clickable{ctx.article(entry.url)}.padding(vertical=17.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Text(entry.date.substring(5).replace('-','.'),fontSize=13.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)){
                Text(entry.title,fontSize=15.sp,lineHeight=22.sp)
                Hint(entry.date.take(4)+" · 教务部")
            }
            Icon(Icons.Outlined.NorthEast,null,Modifier.size(16.dp))
        }
        HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
    }
}
@Composable fun MyPage(vm:CampusModel,manual:List<Meeting>,cal:CampusCalendar,calendar:()->Unit,open:(String)->Unit){
    val ctx=LocalContext.current
    val active by vm.account.saved.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    val courses by vm.classes.cached.collectAsStateWithLifecycle()
    val hide by vm.hidePlace.collectAsStateWithLifecycle()
    var dialog by remember{mutableStateOf("")}
    PageHead("我的口袋","有课咩  ·  gdmuAYN"){CircleAction(Icons.Outlined.Settings,"校园设置"){open("bells")}}
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.6.dp,ink,RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface)
        .bounce{ctx.school(true)}.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
        Image(painterResource(R.drawable.egret_peek),null,Modifier.width(91.dp).height(78.dp).clip(RoundedCornerShape(30.dp)))
        Column(Modifier.weight(1f)){Text("学校账号",fontFamily=Hand,fontSize=22.sp);Hint(if(active)"本机会话已保存" else "点击登录学校账号")}
        Icon(Icons.Outlined.KeyboardArrowRight,null)
    }
    Label("校园设置")
    Choice(Icons.Outlined.Place,"校区与作息",cal.campus.ifEmpty{if(courses?.hours?.isNotEmpty()==true)"跟随学校课程 · 未预选校区" else "未选择校区"},Lemon){open("bells")}
    Choice(Icons.Outlined.Notifications,"课前提醒","设置课程和考试的提醒时间",Blush){open("reminders")}
    Choice(Icons.Outlined.CalendarMonth,"学校校历","查看教务部校历原文",Lilac,calendar)
    Choice(Icons.Outlined.Widgets,"添加桌面小组件","按已确认的上课时间显示下一项",Sky){
        val m=AppWidgetManager.getInstance(ctx)
        if(!m.isRequestPinAppWidgetSupported||!m.requestPinAppWidget(ComponentName(ctx,NextClassReceiver::class.java),null,null))
            Toast.makeText(ctx,"长按桌面，选择有课咩小组件",Toast.LENGTH_LONG).show()
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text("桌面隐藏地点",Modifier.weight(1f));Switch(hide,vm::privacy)
    }
    Label("应用设置")
    Choice(Icons.Outlined.MarkEmailUnread,"意见反馈","遇到问题，或有新功能想法",Blush){open("feedback")}
    Choice(Icons.Outlined.CloudQueue,"服务连接",feed.status,Sky){open("network")}
    Choice(Icons.Outlined.SystemUpdate,"检查更新","当前版本 "+BuildConfig.VERSION_NAME,Lilac){open("update")}
    Choice(Icons.Outlined.Shield,"数据与隐私","手动日程 "+manual.size+" 条",Mint){dialog="privacy"}
    if(active)Choice(Icons.Outlined.Logout,"退出学校账号 / 换号","清除会话、校方课程和考试",Lemon){dialog="logout"}
    Hint("非校方官方应用  ·  仅供内部测试",Modifier.padding(vertical=16.dp))
    if(dialog.isNotEmpty()){
        val privacy=dialog=="privacy";val logout=dialog=="logout"
        AlertDialog(onDismissRequest={dialog=""},title={Text(when{privacy->"数据与隐私";logout->"退出学校账号？";else->"清除手动日程和作息？"},fontFamily=Hand)},
            text={Text(when{privacy->"学校账号只在校方页面登录。会话、课程和考试保留在设备中，分数只在查询时显示。发送反馈时，开发团队会收到你填写的内容、所选附件和应用版本。手动日程和作息可单独清除。";logout->"清除本机学校会话、学校课表和已导入的考试。手动日程与校区设置会保留。";else->"将删除所有手动日程和本机校区时间设置，不能恢复。不会修改学校数据。"})},
            confirmButton={TextButton(onClick={if(privacy)dialog="clear" else {if(logout)vm.signOut() else vm.change(null);dialog=""}}){Text(if(privacy)"清除本机日程与作息" else if(logout)"退出登录" else "确认清除")}},
            dismissButton={TextButton(onClick={dialog=""}){Text(if(privacy)"关闭" else "取消")}})
    }
}
@Composable fun ReminderSettings(close:()->Unit){
    val ctx=LocalContext.current
    val prefs=remember {ctx.getSharedPreferences("reminders",0)}
    var lead by remember{mutableIntStateOf(prefs.getInt("lead",0))}
    var info by remember{mutableStateOf("")}
    fun save(n:Int){prefs.edit().putInt("lead",n).apply();AgendaRefresh.run(ctx);info=if(n==0)"已关闭提醒" else "已保存，提前 "+n+" 分钟提醒"}
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        if(granted)save(lead) else {lead=prefs.getInt("lead",0);info="没有通知权限，日程仍可在应用内查看。"}
    }
    PageHead("课前提醒","仅对有明确时间的安排生效"){CircleAction(Icons.Outlined.Close,"返回",click=close)}
    for(n in listOf(0,5,10,15,30,60))Row(Modifier.fillMaxWidth().clickable{lead=n}.padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
        RadioButton(lead==n,{lead=n});Text(if(n==0)"关闭" else "提前 "+n+" 分钟")
    }
    Hint("提醒在本机安排，省电模式可能延后通知。没有钟点的课程请先校准节次。",Modifier.padding(vertical=15.dp))
    YellowButton("保存提醒"){
        if(lead==0||AgendaRefresh.canNotify(ctx))save(lead)
        else if(Build.VERSION.SDK_INT>=33)ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else info="请在系统设置中允许通知。"
    }
    Hint(info,Modifier.padding(vertical=14.dp))
}
@Composable fun ExamList(exams:List<Meeting>,manual:List<Meeting>,close:()->Unit,add:()->Unit){
    val ctx=LocalContext.current
    PageHead("考试安排","以学校公布的考场和时间为准"){CircleAction(Icons.Outlined.Close,"返回",click=close)}
    val message by (ctx.applicationContext as CampusApplication).exams.message.collectAsStateWithLifecycle()
    YellowButton("同步本学期考试"){ctx.school(exams=true)}
    Hint(message.ifEmpty{"使用学校现有登录状态同步，手动考试不会被覆盖。"},Modifier.padding(vertical=12.dp))
    val today=now().toLocalDate().toEpochDay()
    val all=(exams+manual.filter{it.category=="考试"}).sortedWith(compareBy({it.day<today},{it.day},{it.from}))
    if(all.isEmpty())Hint("还没有考试安排。")
    for(m in all)Choice(Icons.Outlined.Assignment,m.title,LocalDate.ofEpochDay(m.day).shortDate()+"  "+clockText(m.from)+"–"+clockText(m.until)+" "+m.place,if(m.day<today)Lilac else Blush)
    TextButton(onClick={ctx.school(portal=true,exams=true)}){Text("校方原页核对与导入")}
    TextButton(onClick=add){Text("＋ 手动添加考试")}
}
