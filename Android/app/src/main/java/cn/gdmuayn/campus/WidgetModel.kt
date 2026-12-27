package cn.gdmuayn.campus

import cn.gdmuayn.core.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class CardSize(val title:String,val width:Int,val height:Int) {
    Small("2 × 2",162,162), Wide("4 × 2",338,170), Large("4 × 3",338,254);
    companion object {
        fun fit(width:Int,height:Int):CardSize=when{
            width<222 -> Small
            height>=229 -> Large
            else -> Wide
        }
    }
}
internal enum class CardKind(val title:String) { Classes("课表日程"), Meters("宿舍水电") }
internal data class ScheduleLine(val whenText:String,val time:String,val title:String,val detail:String,val active:Boolean=false,
                                val day:Long?=null,val exam:Boolean=false)
internal data class ScheduleCard(val items:List<ScheduleLine>,val untimed:Boolean=false){
    val first get()=items.firstOrNull()
}
internal data class MeterSample(val age:Long,val value:Double)
internal data class BalanceLine(val value:String,val unit:String,val low:Boolean,val delta:String?,val samples:List<MeterSample> = emptyList())
internal data class BalanceCard(
    val bound:Boolean,val power:BalanceLine?=null,val water:BalanceLine?=null,
    val stamp:String="",val stale:Boolean=false
){
    val hasReadings get()=power!=null||water!=null
    val canCompare get()=!stale&&(power?.delta!=null||water?.delta!=null)
    val low get()=!stale&&(power?.low==true||water?.low==true)
}

private fun dayName(day:Long,today:Long):String=when(day-today){
    0L->"今天"
    1L->"明天"
    2L->"后天"
    else->LocalDate.ofEpochDay(day).let{it.monthValue.toString()+"月"+it.dayOfMonth+"日"}
}

// Same ordering, local dates, repetitions and end-exclusive clock as nextMeeting().
internal fun scheduleCard(
    rows:List<Meeting>,today:Long,minute:Int,hidePlace:Boolean,untimed:Boolean=false
):ScheduleCard{
    val queue=rows.flatMap{m->
        (0 until m.repeats).asSequence().map{m.day+it*m.interval*7L}
            .filter{it>today||it==today&&minute<m.until}
            .take(3).map{Occurrence(it,m)}.toList()
    }.sortedWith(compareBy({it.date},{it.meeting.from},{it.meeting.id})).take(3)
    return ScheduleCard(queue.map{(date,m)->
        val active=date==today&&minute in m.from until m.until
        ScheduleLine(
            if(active)"进行中" else dayName(date,today),
            clockText(m.from)+" – "+clockText(m.until),
            m.title,
            if(hidePlace)m.category else m.place.ifBlank{m.category},
            active,date,m.category=="考试"
        )
    },untimed)
}

private val meterDate=DateTimeFormatter.ofPattern("MM/dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
internal fun balanceCard(bound:Boolean,data:UtilitySnapshot?,limits:Thresholds,now:Long):BalanceCard{
    if(!bound||data==null||data.history.isEmpty())return BalanceCard(bound)
    val latest=data.history.first()
    val before=data.history.getOrNull(1)
    val stale=data.pending||!usablePoint(latest.at,now,0)||!usablePoint(latest.at,data.time,0)
    fun line(value:BigDecimal,previous:BigDecimal?,unit:String,threshold:String):BalanceLine{
        val delta=previous?.let{value-it}
        val change=delta?.let{(if(it.signum()>0)"+" else "")+it.stripTrailingZeros().toPlainString()}
        val samples=data.history.filter{latest.at-it.at in 0..86400L}.asReversed().map{
            MeterSample(latest.at-it.at,if(unit=="度")it.power.toDouble() else it.water.toDouble())
        }
        return BalanceLine(value.stripTrailingZeros().toPlainString(),unit,
            !stale&&(value.signum()<0||meterAlert(value,threshold,false).low),change,samples)
    }
    return BalanceCard(true,
        if(data.hasPower)line(latest.power,before?.power,"度",limits.power)else null,
        if(data.hasWater)line(latest.water,before?.water,"吨",limits.water)else null,
        meterDate.format(Instant.ofEpochSecond(latest.at)),stale)
}

internal object WidgetExamples {
    val classes=ScheduleCard(listOf(
        ScheduleLine("今天","09:45 – 11:15","生理学实验","实验楼 305"),
        ScheduleLine("今天","14:30 – 16:00","医学统计学","B302"),
        ScheduleLine("明天","08:00 – 09:30","医学英语","A204")
    ))
    private val sample=listOf(41.5,41.3,40.7,40.6,40.2,39.3,39.2,39.1,38.5,38.1,37.4,36.8)
        .mapIndexed{i,n->MeterSample((11-i)*1800L,n)}
    val meters=BalanceCard(true,BalanceLine("36.8","度",false,"-0.6",sample),
        BalanceLine("5.24","吨",false,"-0.08",sample.map{it.copy(value=it.value/7)}),"09/16 09:10")
}
