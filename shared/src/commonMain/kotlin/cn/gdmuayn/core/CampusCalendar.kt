package cn.gdmuayn.core

import kotlinx.serialization.json.*

data class Bell(val from:Int,val until:Int) {
    init { require(from in 0..1438 && until in from+1..1439) }
    val text get()=clockText(from)+" – "+clockText(until)
}
data class CampusCalendar(val campus:String="",val monday:Long?=null,val bells:Map<Int,Bell> = emptyMap(),
                          val academicTerm:Term?=null,val lastDay:Long?=null,
                          val campusHours:Map<String,Map<Int,Bell>> = emptyMap()) {
    fun week(date:Long):Int?=monday?.let { start->(date-start).takeIf { it in 0..363 && (lastDay==null||date<=lastDay) }?.let { (it/7+1).toInt() } }
    fun time(r:ClassPeriod):Bell? {
        if(r.fromMinute!=null && r.untilMinute!=null && r.fromMinute<r.untilMinute)return Bell(r.fromMinute,r.untilMinute)
        if(r.campusLabel.isNotBlank() && campus!=r.campusLabel)return null
        val a=bells[r.first]?:return null
        val b=bells[r.last]?:return null
        if(a.from>=b.until || r.first>r.last)return null
        return Bell(a.from,b.until)
    }
    fun spans(row:ClassPeriod):List<Bell>{
        val full=time(row)?:return emptyList()
        val slots=campusHours[row.campusKey] ?: if(row.campusLabel.isEmpty()||row.campusLabel==campus)bells else emptyMap()
        if(slots[row.first]?.from!=full.from||slots[row.last]?.until!=full.until)return listOf(full)
        val periods=(row.first..row.last).map{slots[it]?:return listOf(full)}
        val blocks=mutableListOf<Bell>()
        var start=full.from
        for(i in 1 until periods.size){
            if(periods[i].from-periods[i-1].until>=45){
                blocks+=Bell(start,periods[i-1].until);start=periods[i].from
            }
        }
        blocks+=Bell(start,full.until)
        return blocks
    }
    fun meetings(table:Timetable?):List<Meeting>{
        if(table==null||monday==null||academicTerm!=table.period)return emptyList()
        return table.rows.flatMapIndexed { i,r->
            val blocks=spans(r)
            r.index.filter{week->lastDay==null||monday+7L*(week-1)+r.weekday-1<=lastDay}.flatMap { week->
                blocks.mapIndexed{index,time->
                    Meeting(-1L-i*64-week-index*1_000_000L,r.course,r.place,"第"+r.sections+"节",monday+7L*(week-1)+r.weekday-1,
                        time.from,time.until,note=r.teacher)
                }
            }
        }
    }
}
fun ClassPeriod.fingerprint()=listOf(course,teacher,weekday,sections,weeks,place)
fun changes(old:Timetable?,new:Timetable):List<String> {
    if(old==null||old.period!=new.period)return emptyList()
    val before=old.rows.associateBy{it.fingerprint()}
    val after=new.rows.associateBy{it.fingerprint()}
    val removed=(before.keys-after.keys).map{before.getValue(it)}
    val added=(after.keys-before.keys).map{after.getValue(it)}.toMutableList()
    fun ClassPeriod.info()="周"+"一二三四五六日"[weekday-1]+" 第"+sections+"节 · "+weeks+" "+place+
        (if(fromMinute!=null&&untilMinute!=null)" "+clockText(fromMinute)+"–"+clockText(untilMinute) else "")
    return buildList {
        for(r in removed) {
            val same:(ClassPeriod)->Boolean={it.course==r.course&&it.teacher==r.teacher}
            val match=if(removed.count(same)==1)added.singleOrNull(same)else null
            if(match!=null){add(r.course+"\n"+r.info()+" → "+match.info());added.remove(match)}
            else add("本次未列出 · "+r.course+"\n"+r.info())
        }
        for(r in added)add("新增 · "+r.course+"\n"+r.info())
        for((key,r) in before){
            val current=after[key]?:continue
            if(r.fromMinute!=null&&r.untilMinute!=null&&current.fromMinute!=null&&current.untilMinute!=null&&
                (r.fromMinute!=current.fromMinute||r.untilMinute!=current.untilMinute))add(r.course+"\n"+r.info()+" → "+current.info())
        }
    }
}

fun schoolBellMap(json:String):Map<Int,Bell>{
    val root=runCatching{Json.parseToJsonElement(json).jsonObject}.getOrNull()?:return emptyMap()
    val entries=listOf("jcList","jcsjList","jcszList","sjList").firstNotNullOfOrNull{root[it] as? JsonArray}?:return emptyMap()
    val result=mutableMapOf<Int,Bell>()
    for(node in entries){
        val row=node as? JsonObject?:continue
        fun v(key:String)=(row[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val num=(v("jc").ifEmpty{v("jcdm")}).toIntOrNull()?.takeIf{it in 1..40}?:continue
        val from=parseClock(v("kssj").take(5))?:continue
        val until=parseClock(v("jssj").take(5))?:continue
        if(from>=until)return emptyMap()
        val b=Bell(from,until)
        if(num in result && result[num]!=b)return emptyMap()
        result[num]=b
    }
    return result.takeIf{it.entries.sortedBy { row->row.key }.map{row->row.value}.zipWithNext().all{(a,b)->a.until<=b.from}}?:emptyMap()
}
