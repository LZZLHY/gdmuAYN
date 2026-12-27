package cn.gdmuayn.campus

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import androidx.core.os.BundleCompat
import kotlin.math.roundToInt

internal const val SCHEDULE_ACTION="cn.gdmuayn.campus.WIDGET_SCHEDULE"
internal const val SCHEDULE_DAY="widget_date"
internal const val TURN_CARD="cn.gdmuayn.campus.TURN_CARD"
internal const val CARD_PAGE="widget_page"

internal data class CardTarget(val id:Int,val component:ComponentName,val page:Int=0)
internal data class CardBounds(val width:Int,val height:Int,val density:Float)

internal object WidgetCards{
    fun schedule(ctx:Context,bounds:CardBounds,model:ScheduleCard,target:CardTarget?=null,previewPage:Int=0):RemoteViews{
        val current=if(model.items.isNotEmpty())(target?.page?:previewPage).mod(model.items.size) else 0
        val line=model.items.getOrNull(current)
        val art=WidgetPainter(ctx,bounds.width,bounds.height,bounds.density)
        art.schedule(model,current)
        val info=if(line==null) {
            if(model.untimed)"需要核对课程时间" else "暂无定时安排"
        }else listOf(line.whenText,line.time,line.title,line.detail).joinToString("，")
        val extra=if(CardSize.fit(bounds.width,bounds.height)==CardSize.Large)
            model.items.filterIndexed{i,_->i!=current}.joinToString("；"){it.whenText+it.time+"，"+it.title+"，"+it.detail}
            else ""
        val next=if(model.items.size>1)(current+1)%model.items.size else null
        return render(ctx,art,CardKind.Classes,if(line==null)R.drawable.widget_free else R.drawable.widget_agenda,
            listOf(info,extra,"打开课表").filter(String::isNotEmpty).joinToString("，"),target,next,if(next==0)"回到第一项" else "切换到下一项",line?.day)
    }

    fun meters(ctx:Context,bounds:CardBounds,model:BalanceCard,target:CardTarget?=null,previewPage:Int=0):RemoteViews{
        val alternate=(target?.page?:previewPage)==1&&model.canCompare
        val art=WidgetPainter(ctx,bounds.width,bounds.height,bounds.density)
        art.meters(model,alternate)
        val info=buildList{
            add(when{!model.bound->"绑定宿舍";!model.hasReadings->"等待读数";model.stale->"上次读数";alternate->"较上次变化";else->"宿舍水电"})
            listOfNotNull(model.power,model.water).forEach{line->
                add((if(line.unit=="度")"余电" else "余水")+(if(alternate)line.delta else line.value)+line.unit+
                    if(line.low)"，余量偏低" else "")
            }
            if(model.hasReadings)add(model.stamp+" 采集")
        }.joinToString("，")
        return render(ctx,art,CardKind.Meters,R.drawable.widget_water,"$info，打开宿舍水电",target,
            if(model.canCompare)if(alternate)0 else 1 else null,if(alternate)"查看最新余量" else "对比上次读数")
    }

    private fun render(ctx:Context,art:WidgetPainter,kind:CardKind,bird:Int,description:String,
                       target:CardTarget?,next:Int?,tapLabel:String,day:Long?=null):RemoteViews{
        val meter=kind==CardKind.Meters
        val d=ctx.resources.displayMetrics.density
        val area=art.bird
        return RemoteViews(ctx.packageName,if(meter)R.layout.wc_pool else R.layout.wc_card).apply{
            setImageViewBitmap(R.id.wc_back,art.base)
            setImageViewResource(R.id.wc_bird_a,bird)
            setImageViewResource(R.id.wc_bird_b,bird)
            setImageViewBitmap(R.id.wc_front,art.foreground)
            fun px(v:Float)=(v*d).roundToInt().coerceAtLeast(0)
            setViewPadding(R.id.wc_motion,px(area.left),px(area.top),px(art.w-area.right),px(art.h-area.bottom))
            setContentDescription(R.id.wc_card,description)
            setContentDescription(R.id.wc_bird,if(next==null)null else "点小鹭，$tapLabel")
            if(target!=null){
                val activity=Intent(ctx,MainActivity::class.java).setAction(if(meter)UTILITY_ACTION else SCHEDULE_ACTION)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if(day!=null)activity.putExtra(SCHEDULE_DAY,day)
                val details=PendingIntent.getActivity(ctx,target.id,activity,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                setOnClickPendingIntent(R.id.wc_card,details)
                val toggle=if(next==null)details else {
                    val action=Intent(TURN_CARD).setComponent(target.component)
                        .setData(Uri.parse("gdmu-widget://switch/"+target.id+"/"+next))
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,target.id).putExtra(CARD_PAGE,next)
                    PendingIntent.getBroadcast(ctx,target.id,action,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                }
                setOnClickPendingIntent(R.id.wc_bird,toggle)
            }
        }
    }

    fun responsive(ctx:Context,o:Bundle,fallback:CardSize,build:(CardBounds)->RemoteViews):RemoteViews{
        val dm=ctx.resources.displayMetrics
        fun bounds(w:Int,h:Int,count:Int=1):CardBounds{
            val x=w.coerceIn(92,650);val y=h.coerceIn(88,550)
            // Leave room for the foreground and all orientations in the host's bitmap budget.
            val maxPixels=dm.widthPixels.toDouble()*dm.heightPixels*.8/count
            val density=minOf(dm.density,2.75f,kotlin.math.sqrt(maxPixels/(x*y)).toFloat())
            return CardBounds(x,y,density)
        }
        if(Build.VERSION.SDK_INT>=31){
            val sizes=BundleCompat.getParcelableArrayList(o,AppWidgetManager.OPTION_APPWIDGET_SIZES,SizeF::class.java)
                .orEmpty().filter{it.width>0&&it.height>0}.distinct().take(4)
            if(sizes.size>1)return RemoteViews(sizes.associateWith{build(bounds(it.width.roundToInt(),it.height.roundToInt(),sizes.size))})
            if(sizes.size==1)return build(bounds(sizes[0].width.roundToInt(),sizes[0].height.roundToInt()))
        }
        val portraitW=o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,fallback.width)
        val portraitH=o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,fallback.height)
        val landscapeW=o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,portraitW)
        val landscapeH=o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,portraitH)
        if(landscapeW!=portraitW||landscapeH!=portraitH)
            return RemoteViews(build(bounds(landscapeW,landscapeH,2)),build(bounds(portraitW,portraitH,2)))
        return build(bounds(portraitW,portraitH))
    }
}
