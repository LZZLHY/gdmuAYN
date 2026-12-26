package cn.gdmuayn.core

import kotlinx.serialization.json.*

/** A day on the university's personal timetable is assembled from one row per section.
 * Never infer an end from a guessed lesson length or pair rows by their position. */
fun parseDayHours(text:String):Map<Int,Bell> {
    val raw=runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return emptyMap()
    if(raw.isEmpty()||raw.size>40)return emptyMap()
    val bySection=mutableMapOf<Int,Bell>()
    for(node in raw){
        val item=node as? JsonObject ?:return emptyMap()
        fun str(key:String)=(item[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        fun minutes(key:String):Int?{
            val time=str(key)
            if(!Regex("""\d{1,2}:\d{2}(:00)?""").matches(time))return null
            return parseClock(if(time.count{it==':'}==2) time.dropLast(3) else time)
        }
        val id=str("jcmc").removePrefix("第").removeSuffix("节").toIntOrNull()?.takeIf{it in 1..40}?:return emptyMap()
        val begin=minutes("qssj")?:return emptyMap()
        val end=minutes("jssj")?:return emptyMap()
        if(begin>=end||id in bySection)return emptyMap()
        bySection[id]=Bell(begin,end)
    }
    val ordered=bySection.entries.sortedBy{it.key}
    if(ordered.first().key!=1 || ordered.zipWithNext().any{(a,b)->a.key+1!=b.key||a.value.until>b.value.from})return emptyMap()
    return bySection
}

fun Timetable.withHours(tables:Map<String,Map<Int,Bell>>,legacy:Map<Int,Bell> = emptyMap()):Timetable {
    val single=rows.map{it.campusKey}.distinct().size==1
    return copy(rows=rows.map { row->
        val times=tables[row.campusKey] ?: if(single)legacy else emptyMap()
        val first=times[row.first]
        val last=times[row.last]
        if(first!=null&&last!=null&&first.from<last.until){
            row.copy(fromMinute=first.from,untilMinute=last.until)
        }else row
    })
}
