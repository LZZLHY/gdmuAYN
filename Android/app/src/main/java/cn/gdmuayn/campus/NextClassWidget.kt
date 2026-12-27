package cn.gdmuayn.campus

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import androidx.work.*
import cn.gdmuayn.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

// Preserve the original receiver's component name, including for existing Glance installations.
class NextClassReceiver:CampusCardProvider()
class SmallNextClassReceiver:CampusCardProvider()
class LargeNextClassReceiver:CampusCardProvider()
class UtilityReceiver:CampusCardProvider()
class SmallUtilityReceiver:CampusCardProvider()
class LargeUtilityReceiver:CampusCardProvider()

internal fun widgetComponent(ctx:Context,kind:CardKind,size:CardSize)=ComponentName(ctx,
    when(kind){
        CardKind.Classes->when(size){
            CardSize.Small->SmallNextClassReceiver::class.java
            CardSize.Wide->NextClassReceiver::class.java
            CardSize.Large->LargeNextClassReceiver::class.java
        }
        CardKind.Meters->when(size){
            CardSize.Small->SmallUtilityReceiver::class.java
            CardSize.Wide->UtilityReceiver::class.java
            CardSize.Large->LargeUtilityReceiver::class.java
        }
    })

open class CampusCardProvider:AppWidgetProvider(){
    private fun kind(ctx:Context)=if(CardSize.entries.any{
        widgetComponent(ctx,CardKind.Meters,it).className==javaClass.name
    })CardKind.Meters else CardKind.Classes

    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=TURN_CARD){super.onReceive(context,intent);return}
        val id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,-1)
        val page=intent.getIntExtra(CARD_PAGE,-1)
        if(id<=0||page !in 0..2)return
        val component=ComponentName(context,javaClass)
        if(AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider!=component)return
        val pending=goAsync()
        CampusWidgets.refresh(context,kind(context),target=CardTarget(id,component,page)){pending?.finish()}
    }

    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        val type=kind(context)
        val pending=goAsync()
        if(type==CardKind.Classes)AgendaRefresh.run(context){pending?.finish()}
        else CampusWidgets.refresh(context,type,manageWorker=true){pending?.finish()}
    }
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,options:Bundle){
        val pending=goAsync()
        CampusWidgets.refresh(context,kind(context)){pending?.finish()}
    }
    override fun onDisabled(context:Context){
        if(kind(context)==CardKind.Meters){
            val pending=goAsync()
            CampusWidgets.refresh(context,CardKind.Meters,manageWorker=true){pending?.finish()}
        }
    }
}

internal object CampusWidgets {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val classLock=Mutex()
    private val meterLock=Mutex()
    private const val FOREGROUND_READ="dorm-widget-first-read"

    private fun widgets(ctx:Context,kind:CardKind):List<Pair<Int,CardSize>>{
        val manager=AppWidgetManager.getInstance(ctx)
        return CardSize.entries.flatMap{size->
            manager.getAppWidgetIds(widgetComponent(ctx,kind,size)).map{id->id to size}
        }
    }
    fun hasMeters(ctx:Context)=widgets(ctx,CardKind.Meters).isNotEmpty()
    fun hasClasses(ctx:Context)=widgets(ctx,CardKind.Classes).isNotEmpty()

    private fun render(ctx:Context,kind:CardKind,targets:List<Pair<Int,CardSize>>,target:CardTarget?,build:(CardBounds,CardTarget)->RemoteViews){
        val manager=AppWidgetManager.getInstance(ctx)
        for((id,fallback) in targets){
            if(target!=null&&id!=target.id)continue
            val o=manager.getAppWidgetOptions(id)
            val recipient=target?:CardTarget(id,widgetComponent(ctx,kind,fallback))
            // One unsupported host size must not prevent the other pinned cards from refreshing.
            try{
                manager.updateAppWidget(id,WidgetCards.responsive(ctx,o,fallback){build(it,recipient)})
            }catch(_:IllegalArgumentException){
                manager.updateAppWidget(id,build(CardBounds(fallback.width,fallback.height,1f),recipient))
            }
        }
    }
    fun refresh(ctx:Context,kind:CardKind,manageWorker:Boolean=false,target:CardTarget?=null,done:()->Unit={}){
        val app=ctx.applicationContext
        scope.launch{
            try{
                if(kind==CardKind.Classes)updateClasses(app,target) else {
                    updateMeters(app,target)
                    if(manageWorker)syncMeterWorker(app)
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){android.util.Log.w("CampusWidgets","Unable to refresh "+kind.name)}
            finally{done()}
        }
    }

    suspend fun updateClasses(ctx:Context,target:CardTarget?=null)=classLock.withLock{
        val app=ctx.applicationContext as CampusApplication
        val targets=widgets(app,CardKind.Classes)
        if(targets.isEmpty())return@withLock
        val manual=app.dao().schedule().first().map(Lesson::model)
        val classes=app.classes.cached.value
        val cal=app.calendar.current.value.resolved(classes)
        val school=cal.meetings(classes?.timetable)
        val rows=manual+school+app.exams.items.value
        val hide=app.getSharedPreferences("settings",Context.MODE_PRIVATE).getBoolean("hidePlace",false)
        val current=now()
        val model=scheduleCard(rows,current.toLocalDate().toEpochDay(),current.minuteOfDay(),hide,
            classes?.timetable?.rows?.isNotEmpty()==true&&(cal.monday==null||classes.timetable.rows.any{cal.time(it)==null}))
        render(app,CardKind.Classes,targets,target){size,dest->WidgetCards.schedule(app,size,model,dest)}
    }
    suspend fun updateMeters(ctx:Context,target:CardTarget?=null)=meterLock.withLock{
        val targets=widgets(ctx,CardKind.Meters)
        if(targets.isEmpty())return@withLock
        val model=synchronized(UtilityStore){
            val bound=UtilityStore.binding(ctx)!=null
            balanceCard(bound,if(bound)UtilityStore.cached(ctx)else null,UtilityStore.limits(ctx),now().toEpochSecond())
        }
        render(ctx,CardKind.Meters,targets,target){size,dest->WidgetCards.meters(ctx,size,model,dest)}
    }
    // Share the utility reminder worker, even if several sizes are present.
    fun syncMeterWorker(ctx:Context){
        val active=hasMeters(ctx)
        val bound=UtilityStore.binding(ctx)!=null
        UtilityStore.schedule(ctx,active)
        if(!active||!bound){
            WorkManager.getInstance(ctx).cancelUniqueWork(FOREGROUND_READ)
            return
        }
        val stamp=UtilityStore.cached(ctx)?.history?.firstOrNull()?.at
        if(stamp!=null&&usablePoint(stamp,now().toEpochSecond(),0))return
        val request=OneTimeWorkRequestBuilder<UtilityWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(10,TimeUnit.SECONDS).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(FOREGROUND_READ,ExistingWorkPolicy.KEEP,request)
    }
}
