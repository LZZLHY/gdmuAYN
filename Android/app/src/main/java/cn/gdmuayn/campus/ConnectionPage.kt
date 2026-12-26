package cn.gdmuayn.campus

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

fun Instant.shortStamp()=atZone(china).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

@Composable fun ConnectionPage(vm:CampusModel,close:()->Unit){
    val ctx=LocalContext.current
    val feed by vm.feed.collectAsStateWithLifecycle()
    val table by vm.classes.cached.collectAsStateWithLifecycle()
    val logged by vm.account.saved.collectAsStateWithLifecycle()
    val exam by vm.exams.message.collectAsStateWithLifecycle()
    val local=BuildConfig.CAMPUS_API=="http://127.0.0.1:18781"
    PageHead("服务连接","个人教务与公共服务分别连接"){CircleAction(Icons.Outlined.Close,"返回",click=close)}
    Box(Modifier.fillMaxWidth().animateContentSize().background(if(feed.online)Mint else if(feed.working)Lilac else Lemon,RoundedCornerShape(22.dp))
        .border(1.6.dp,ink,RoundedCornerShape(22.dp)).padding(18.dp)){
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            AnimatedContent(feed.status,label="服务状态"){Text(it,color=Ink,fontFamily=Hand,fontSize=23.sp)}
            Text(when{feed.working->"正在检查公告与校历…";local&&!feed.online->"没有连接到开发电脑。仍可直连学校和查看本机资料。"
                    local->"已通过开发电脑连接校园公共服务。";BuildConfig.CAMPUS_API.isBlank()->"未配置联网服务。";!feed.online->"公共服务连接暂时中断，课表和学校直连仍可使用。";else->"公共服务 · "+java.net.URI(BuildConfig.CAMPUS_API).host},color=Ink,fontSize=14.sp)
            if(feed.working)LinearProgressIndicator(Modifier.fillMaxWidth())
            else Text("最近检查  "+(feed.checkedAt?.shortStamp()?:"—"),color=Ink,fontSize=12.sp)
        }
    }
    Label("公共服务","重新连接",vm::checkService)
    Panel{
        Choice(Icons.Outlined.CalendarMonth,"学校校历",feed.feed?.let{""+it.calendars.size+" 条 · "+it.calendarAt.shortStamp()}?:"暂无校历",Lilac)
        Choice(Icons.Outlined.Campaign,"教务通知",feed.feed?.let{""+it.notices.size+" 条 · "+it.noticesAt.shortStamp()}?:"暂无通知",Lemon)
    }
    Label("学校直连",if(logged)"同步课表" else "登录学校"){ctx.school(timetable=true)}
    Panel{
        val school=table
        Choice(Icons.Outlined.Schedule,"课表与节次",school?.let{""+it.timedCount+" / "+it.timetable.rows.size+" 条已匹配时间 · "+it.synced} ?:"暂无缓存",Sky)
        Choice(Icons.Outlined.DateRange,"校方第一教学周",school?.dates?.let{LocalDate.ofEpochDay(it.monday).toString()}?:"尚未确认",Mint)
        Choice(Icons.Outlined.Assignment,"考试安排",exam.ifEmpty{"尚未同步"},Blush){ctx.school(exams=true)}
    }
    Hint("登录是否有效由学校判定。公共服务断开时不会清除校方登录和本机课表。",Modifier.padding(top=14.dp))
    Label("校外访问")
    Panel {
        Choice(Icons.Outlined.VpnKey,"学校 VPN","在校外无法连接教务时使用。由学校和深信服完成认证。",Lilac)
        SchoolAccessActions()
    }
}
