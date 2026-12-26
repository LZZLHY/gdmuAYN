package cn.gdmuayn.campus

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import cn.gdmuayn.core.*
import kotlinx.coroutines.flow.first
import java.time.LocalDate

class NextClassReceiver: GlanceAppWidgetReceiver(){
    override val glanceAppWidget: GlanceAppWidget = NextClassWidget()
}
class NextClassWidget:GlanceAppWidget(){
    override suspend fun provideGlance(context:Context,id:GlanceId){
        val flow=context.dao().schedule()
        val initial=flow.first()
        provideContent {
            val rows by flow.collectAsState(initial)
            val current=now()
            val today=current.toLocalDate().toEpochDay()
            val app=context.applicationContext as CampusApplication
            val classes by app.classes.cached.collectAsState()
            val cal by app.calendar.current.collectAsState()
            val exams by app.exams.items.collectAsState()
            val next=nextMeeting(rows.map(Lesson::model)+cal.resolved(classes).meetings(classes?.timetable)+exams,today,current.minuteOfDay())
            val m=next?.meeting
            val hide=context.getSharedPreferences("settings",Context.MODE_PRIVATE).getBoolean("hidePlace",false)
            val label=when {
                next==null -> "有课咩"
                next.date==today -> "今天"
                next.date==today+1 -> "明天"
                else -> LocalDate.ofEpochDay(next.date).shortDate()
            }
            val small=TextStyle(color=ColorProvider(androidx.compose.ui.graphics.Color(0xff343451)),fontSize=13.sp)
            Column(GlanceModifier.fillMaxSize().cornerRadius(22.dp).background(androidx.compose.ui.graphics.Color(0xffffe886))
                .clickable(actionStartActivity<MainActivity>()).padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(if(m==null)label else label+"   "+clockText(m.from)+" – "+clockText(m.until),style=small,maxLines=1)
                Spacer(GlanceModifier.height(4.dp))
                Text(m?.title?:if(classes!=null)"暂无已定时日程" else "暂无待办日程",style=TextStyle(color=ColorProvider(androidx.compose.ui.graphics.Color(0xff242743)),fontSize=19.sp,fontWeight=FontWeight.Bold),maxLines=1)
                Text(when {m==null->"轻触打开课表";hide->m.category;else->m.place.ifBlank { m.category }},style=small,maxLines=1)
            }
        }
    }
}
