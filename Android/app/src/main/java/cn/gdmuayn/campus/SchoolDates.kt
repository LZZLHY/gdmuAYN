package cn.gdmuayn.campus

import cn.gdmuayn.core.*
import org.jsoup.Jsoup
import java.time.LocalDate

data class TermDates(val monday:Long,val lastDay:Long)

/** The first header is a calendar range, not necessarily week 1. The table splits
 * month boundaries into two columns repeating the same week (including week zero). */
fun parseTermDates(html:String,term:Term):TermDates?=runCatching {
    val table=Jsoup.parse(html).selectFirst("#xlyq table")?:return null
    val rows=table.select("tr")
    if(rows.size<10)return null
    val title=rows[0].select("th,td").last()?.text()?.replace(Regex("\\s+"),"")?:return null
    val hit=Regex("""(\d{4})[–—-](\d{4})学年(?:第)?([一二12])学期[（(](\d{4}-\d{2}-\d{2})至(\d{4}-\d{2}-\d{2})[）)]""").matchEntire(title)?.groupValues?:return null
    if(hit[1].toInt()!=term.year || hit[2].toInt()!=term.year+1||
        (if(hit[3] in setOf("1","一"))1 else 2)!=term.semester)return null
    val start=LocalDate.parse(hit[4])
    val end=LocalDate.parse(hit[5])
    if(end.toEpochDay()-start.toEpochDay() !in 30..363)return null
    val months=rows[1].select("td,th").flatMap{cell->
        val month=cell.text().removeSuffix("月").toIntOrNull()?:return null
        val width=cell.attr("colspan").toIntOrNull()?:1
        if(width !in 1..8||month !in 1..12)return null
        List(width){month}
    }
    val weeks=rows[2].select("td,th").map{it.text().trim().removePrefix("第").removeSuffix("周").toIntOrNull()?:return null}
    if(weeks.size!=months.size||weeks.size<5||weeks.any{it !in 0..52}||weeks.zipWithNext().any{(a,b)->b-a !in 0..1})return null
    val anchors=mutableSetOf<Long>()
    var firstSeen=false
    var count=0
    for(index in 0..6){
        val cells=rows[index+3].select("td,th")
        if(cells.size!=months.size+1||cells.first()?.text()?.trim()?.removePrefix("星期")?.removePrefix("周")!="一二三四五六日"[index].toString())return null
        for(col in months.indices){
            val n=cells[col+1].text().trim().toIntOrNull()?:continue
            val d=LocalDate.of(if(months[col]<start.monthValue)start.year+1 else start.year,months[col],n)
            if(d<start||d>end||d.dayOfWeek.value!=index+1)return null
            if(weeks[col]==1&&index==0)firstSeen=true
            anchors+=d.toEpochDay()-7L*(weeks[col]-1)-index
            count++
        }
    }
    val first=anchors.singleOrNull()?:return null
    if(!firstSeen||count<20||first !in start.toEpochDay()..end.toEpochDay())return null
    TermDates(first,end.toEpochDay())
}.getOrNull()

data class CampusHours(val label:String,val slots:Map<Int,Bell>)
data class LocalClasses(
    val timetable:Timetable,val synced:String,
    val hours:Map<String,CampusHours> = emptyMap(),val dates:TermDates?=null,
    val restoredHours:Boolean=false
) {
    val timedCount get()=timetable.rows.count{it.fromMinute!=null&&it.untilMinute!=null}
    fun calendar(saved:CampusCalendar):CampusCalendar {
        val manual=saved.academicTerm==timetable.period && saved.monday!=null
        val anchor=if(manual)saved.monday else dates?.monday
        val axis=hours.values.singleOrNull()?:hours.values.singleOrNull{it.label==saved.campus}
        val personal=if(saved.academicTerm==timetable.period)saved.bells else emptyMap()
        val bells=if(axis==null)personal else if(axis.label==saved.campus)personal+axis.slots else axis.slots
        return CampusCalendar(axis?.label?.ifBlank{null}?:saved.campus,anchor,bells,timetable.period,
            if(anchor==dates?.monday)dates?.lastDay else null,hours.mapValues{it.value.slots})
    }
    fun axis(row:ClassPeriod?,cal:CampusCalendar):Map<Int,Bell> =
        row?.let{hours[it.campusKey]?.slots}?:if(hours.size>1)emptyMap()else cal.bells
}
fun CampusCalendar.resolved(data:LocalClasses?)=data?.calendar(this)?:this
