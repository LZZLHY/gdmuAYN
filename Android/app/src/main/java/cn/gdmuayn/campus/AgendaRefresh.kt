package cn.gdmuayn.campus

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cn.gdmuayn.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.*

/** Keep one replaceable alarm. Re-read the database at delivery, never put a course in a PendingIntent. */
object AgendaRefresh {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val lock=Mutex()
    fun run(ctx:Context,delivery:Boolean=false,done:()->Unit={}) {
        val app=ctx.applicationContext as CampusApplication
        scope.launch {
            try {
                lock.withLock {
                    val current=now()
                    val date=current.toLocalDate().toEpochDay()
                    val prefs=app.getSharedPreferences("reminders",0)
                    val lead=prefs.getInt("lead",0)
                    val alarm=app.getSystemService(AlarmManager::class.java)
                    val intent=PendingIntent.getBroadcast(app,20,Intent(app,ReminderReceiver::class.java).setAction("cn.gdmuayn.campus.TICK"),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    alarm.cancel(intent)
                    val classes=app.classes.cached.value
                    val meetings=app.dao().schedule().first().map(Lesson::model)+
                        app.calendar.current.value.resolved(classes).meetings(classes?.timetable)+app.exams.items.value
                    val instant=current.toInstant().toEpochMilli()
                    val pending=mutableListOf<Long>()
                    // Keep relative labels correct across midnight without a repeating minute alarm.
                    if(meetings.isNotEmpty()&&CampusWidgets.hasClasses(app))
                        pending+=current.toLocalDate().plusDays(1).atStartOfDay(china).toInstant().toEpochMilli()
                    val notices=mutableListOf<String>()
                    val sent=prefs.getStringSet("sent",emptySet()).orEmpty().toMutableSet()
                    sent.removeAll{it.substringBefore(':').toLongOrNull()?.let{day->day<date-1}!=false}
                    for(m in meetings)for(i in 0 until m.repeats){
                        val day=m.day+i*m.interval*7L
                        if(day<date)continue
                        val midnight=LocalDate.ofEpochDay(day).atStartOfDay(china).toInstant().toEpochMilli()
                        val start=midnight+60000L*m.from
                        val end=midnight+60000L*m.until
                        if(end>instant)pending+=end
                        if(start>instant)pending+=start
                        if(lead==0)continue
                        val whenToRing=start-60000L*lead
                        if(whenToRing>instant)pending+=whenToRing
                        else if(delivery&&start>instant&&sent.add("$day:"+m.from+":"+m.title.hashCode())){
                            notices+=clockText(m.from)+"  "+m.title
                        }
                    }
                    if(notices.isNotEmpty()&&canNotify(app)){
                        val manager=app.getSystemService(NotificationManager::class.java)
                        manager.createNotificationChannel(NotificationChannel("day","课程和考试",NotificationManager.IMPORTANCE_DEFAULT))
                        val open=PendingIntent.getActivity(app,1,Intent(app,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
                        val note=NotificationCompat.Builder(app,"day").setSmallIcon(R.drawable.campus_icon)
                            .setContentTitle("小鹭提醒你，准备出发啦").setContentText(notices.joinToString(" · "))
                            .setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open).build()
                        manager.notify(108,note)
                        prefs.edit().putStringSet("sent",sent).apply()
                    } else if(!delivery) app.getSystemService(NotificationManager::class.java).cancel(108)
                    pending.minOrNull()?.let{alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,it,intent)}
                }
                CampusWidgets.updateClasses(app)
            } finally {done()}
        }
    }
    fun canNotify(ctx:Context)= (Build.VERSION.SDK_INT<33||ContextCompat.checkSelfPermission(ctx,android.Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED) &&
        ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
}
class ReminderReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val result=goAsync()
        val delivery=intent.action=="cn.gdmuayn.campus.TICK"
        AgendaRefresh.run(context,delivery){
            if(delivery)result.finish()
            else CampusWidgets.refresh(context,CardKind.Meters,manageWorker=true){result.finish()}
        }
    }
}
