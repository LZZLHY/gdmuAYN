package cn.gdmuayn.core

import kotlinx.serialization.json.*

data class ClassPeriod(
    val course:String, val place:String, val teacher:String, val weekday:Int,
    val sections:String, val weeks:String, val first:Int, val last:Int,
    val fromMinute:Int?=null, val untilMinute:Int?=null,
    val campusKey:String="", val campusLabel:String=""
) {
    val index:Set<Int> get()=teachingWeeks(weeks)
    fun on(date:Long,firstMonday:Long):Boolean {
        val diff=date-firstMonday
        return diff in 0..363 && diff%7==weekday-1L && (diff/7+1).toInt() in index
    }
}

private val rangePattern=Regex("""(\d{1,2})(?:[-~至](\d{1,2}))?(?:[(]?(单|双)[)]?)?""")
fun teachingWeeks(label:String):Set<Int>{
    val normalized=label.replace("周","").replace("第","").replace(" ","")
        .replace('（','(').replace('）',')').replace('—','-').replace('–','-').replace('－','-')
    val out=mutableSetOf<Int>()
    for (chunk in normalized.split('，',',','、',';','；')){
        val groups=rangePattern.matchEntire(chunk)?.groupValues?:return emptySet()
        val from=groups[1].toInt()
        val to=groups[2].toIntOrNull()?:from
        if(from !in 1..52||to !in from..52)return emptySet()
        for (n in from..to) if(when(groups[3]){"单"->n%2!=0;"双"->n%2==0;else->true})out+=n
    }
    return out
}

data class Timetable(val period:Term,val rows:List<ClassPeriod>,val undated:Int)
private fun JsonObject.v(vararg names:String):String=names.firstNotNullOfOrNull{
    (get(it) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
}.orEmpty()

/** Preserve original week/section labels. Missing or irregular weeks are never invented. */
fun parseTimetable(term:Term,body:String):Timetable {
    val obj=try{Json.parseToJsonElement(body).jsonObject}catch(_:IllegalArgumentException){throw GradeIssue(Reason.INVALID)}
    if(obj.v("success")=="false"||obj.v("flag")=="0")throw GradeIssue(if("权限" in obj.v("msg","message"))Reason.PERMISSION else Reason.INVALID)
    val list=obj["kbList"] as? JsonArray ?: throw GradeIssue(Reason.INVALID)
    if(list.size>1600)throw GradeIssue(Reason.INVALID)
    val who=mutableSetOf<String>()
    val check:(JsonObject)->Unit={ r->
        r.v("xh","XH").takeIf{it.isNotBlank()}?.let(who::add)
        if(who.size>1)throw GradeIssue(Reason.IDENTITY)
        if(r.v("xnm","XNM").let{it.isNotEmpty()&&it!=term.year.toString()}||
            r.v("xqm","XQM").let{it.isNotEmpty()&&it!=term.code})throw GradeIssue(Reason.INVALID)
    }
    check(obj)
    (obj["xsxx"] as? JsonObject)?.let(check)
    val rows=list.map { r->
        val row=r as? JsonObject ?:throw GradeIssue(Reason.INVALID)
        check(row)
        val name=row.v("kcmc").take(100)
        val weekday=row.v("xqj").toIntOrNull()
        val section=row.v("jcs","jc").take(48).replace("第","").removeSuffix("节")
        val week=row.v("zcd").take(500)
        val nums=Regex("""\d{1,2}""").findAll(section).map{it.value.toInt()}.toList()
        if(name.isBlank()||weekday==null||weekday !in 1..7||nums.isEmpty()||nums.any{it !in 1..40}||nums.first()>nums.last()||week.isBlank())
            throw GradeIssue(Reason.INVALID)
        ClassPeriod(name,row.v("cdmc","jasmc").take(100),row.v("xm","jsxm").take(60),
            weekday,section,week,nums.first(),nums.last(),
            parseClock(row.v("kssj","sksj_start").take(5)),parseClock(row.v("jssj","sksj_end").take(5)),
            row.v("xqh_id").takeIf{it.matches(Regex("[a-zA-Z0-9_-]{1,80}"))}.orEmpty(),
            when {
                "东莞" in row.v("xqmc")->"东莞校区"
                "湛江" in row.v("xqmc")->"湛江校区"
                else->row.v("xqmc").take(24)
            })
    }.distinct().sortedWith(compareBy({it.weekday},{it.first},{it.course}))
    return Timetable(term,rows,(obj["sjkList"] as? JsonArray)?.size?:0)
}
