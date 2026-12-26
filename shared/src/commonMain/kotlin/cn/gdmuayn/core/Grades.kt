package cn.gdmuayn.core

import kotlinx.serialization.json.*

data class Term(val year: Int, val semester: Int) {
    init { require(year in 1900..2199 && semester in 1..2) }
    val code get() = if (semester == 1) "3" else "12"
    val label get() = "$year–${year + 1} · 第${if (semester == 1) "一" else "二"}学期"
}

enum class Source(val route: String) {
    TIMETABLE("/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151"),
    BELLS("/kbcx/xskbcx_cxRjc.html?gnmkdm=N2151"),
    TERM_CALENDAR("/xtgl/index_cxAreaSix.html?localeKey=zh_CN"),
    EXAM_LIST("/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105"),
    LIST("/cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005"),
    PARTS("/cjcx/cjjdcx_cxXsjdxmcjIndex.html?doType=query&gnmkdm=N305099"),
    DETAIL("/cjcx/cjcx_cxCjxqGjh.html?gnmkdm=N305005")
}

class GradeIssue(val reason: Reason) : Exception(reason.name)
enum class Reason { SIGN_IN, PERMISSION, INVALID, IDENTITY, NETWORK }
data class Component(val name: String, val score: String, val weight: String)
data class Mark(
    val course: String, val total: String, val credit: String, val gpa: String,
    val exam: String, val details: List<Component>
) {
    fun points(name: String): String {
        val values = details.filter { it.name == name && it.score.isNotEmpty() }.distinctBy { it.score.toDouble() }
        return when(values.size) { 0 -> "—"; 1 -> values[0].score; else -> "有冲突" }
    }
}
data class Transcript(val marks: List<Mark>, val note: String = "")

private fun invalid(reason: Reason = Reason.INVALID): Nothing = throw GradeIssue(reason)
private fun JsonObject.field(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.take(500)?.ifBlank { null }
}.orEmpty()
private fun JsonObject.standard() = JsonObject(entries.associate { it.key.lowercase() to it.value })
private fun JsonObject.name() = field("kcmc","kcmc_zh","kcmc_cn","kcmc_zw","kcmc_show","coursename","course_name","课程名称","课程名")
private val yearPair = Regex("""(\d{4})\s*[-~至—–]\s*(\d{4})""")
private val semesterPattern = Regex("""第?([一二12]|秋季?|春季?)学期""")
private fun JsonObject.matchesTerm(t: Term): Boolean {
    for (key in listOf("xnm","xnmc","xnmmc","xqm","xqmc","xqmmc")) {
        val s = field(key).replace(" ", "")
        if (s.isBlank()) continue
        val pair=yearPair.find(s)
        if(pair!=null && (pair.groupValues[1].toInt()!=t.year || pair.groupValues[2].toInt()!=t.year+1)) return false
        if(key.startsWith("xn") && pair==null && s.removeSuffix("学年").removeSuffix("年")!=t.year.toString()) return false
        val tail=if(pair!=null) s.substring(pair.range.last+1).removePrefix("学年").removePrefix("年度").trim('-','(',')','（','）') else s
        val number=semesterPattern.find(tail)?.groupValues?.get(1) ?: tail.removePrefix("第")
        if(key.startsWith("xn") && (pair==null || number.isEmpty())) continue
        val sem=when(number) {
            "1","01","3","03","一","秋","秋季" -> 1
            "2","02","12","二","春","春季" -> 2
            else -> return false
        }
        if(sem!=t.semester) return false
    }
    return true
}

private val numeric = Regex("""\d{1,3}(\.\d+)?""")
private fun clean(value: String): String = value.trim().removeSuffix("分").trim()
    .takeIf { numeric.matches(it) && it.toDouble() in 0.0..100.0 }.orEmpty()
private val ratio=Regex("""[（(]\s*(?:占\s*)?([\d.]+)\s*[%％]\s*[）)]""")
fun part(title:String, points:String, weight:String=""): Component? {
    val text=title.replace(ratio,"").trim(' ','[',']','【','】')
    val label=when(text) {
        "平时","平时分","平时成绩","平时考核","平时考核成绩" -> "平时分"
        "期末","期末分","期末成绩","卷面","卷面成绩","期末卷面成绩","期末卷面" -> "期末分"
        "","总评","总成绩","总评成绩","最终成绩" -> return null
        else -> text.take(45)
    }
    val number=clean(points.replace(ratio,""))
    val rate=clean(weight.trimEnd('%','％')).ifEmpty { clean(ratio.find(title+points)?.groupValues?.get(1).orEmpty()) }
    return if(number.isEmpty() && rate.isEmpty()) null else Component(label,number,rate)
}

private fun MutableList<Component>.mergePart(p: Component?) {
    if(p==null)return
    val i=indexOfFirst { it.name==p.name &&
        (it.score.isEmpty() || p.score.isEmpty() || it.score.toDouble()==p.score.toDouble()) &&
        (it.weight.isEmpty() || p.weight.isEmpty() || it.weight.toDouble()==p.weight.toDouble()) }
    if(i==-1) add(p) else this[i]=Component(p.name,this[i].score.ifEmpty{p.score},this[i].weight.ifEmpty{p.weight})
}
private fun json(raw: String): JsonElement = try { Json.parseToJsonElement(raw) }
    catch (_: IllegalArgumentException){invalid()}

fun checkReply(status: Int, body: String) {
    if (status in setOf(301,302,303,307,308,401,901) ||
        (body.trimStart().startsWith("<") && listOf("统一身份认证","authserver/login","用户登录","pwdFromId","login_slogin").any { body.contains(it,true) }))
        invalid(Reason.SIGN_IN)
    if (status==403 || listOf("没有访问权限","无操作权限","无权访问").any { it in body }) invalid(Reason.PERMISSION)
    if (status!=200) invalid(Reason.NETWORK)
    if (body.isBlank()||body.length>4_000_000) invalid()
}

typealias SchoolPost = suspend (Source, Map<String,String>) -> String

/** Read-only queries. The platform supplies a first-party transport, HTML parser and cancellation. */
class GradeReader(
    private val post: SchoolPost,
    private val htmlParts: (String)->List<Component> = { emptyList() },
    private val pause: suspend () -> Unit = {}
) {
    suspend fun read(t: Term, partial: (Transcript)->Unit = {}): Transcript {
        val fixed=mapOf("xnm" to t.year.toString(),"xqm" to t.code)
        suspend fun pages(source: Source): List<JsonObject> {
            val result=mutableListOf<JsonObject>()
            var expected: Int?=null
            val seen=mutableSetOf<Int>()
            for(page in 1..(if(source==Source.LIST) 52 else 10)) {
                val fields=fixed+mapOf("queryModel.showCount" to (if(source==Source.LIST) "99" else "100"),
                    "queryModel.currentPage" to page.toString())+
                    (if(source==Source.PARTS) mapOf("queryModel.sortName" to "","queryModel.sortOrder" to "asc","time" to "0") else emptyMap())
                var node=json(post(source,fields))
                var total:Int?=null
                for(depth in 0..3) {
                    val obj=node as? JsonObject ?:break
                    if(obj.field("flag")=="0"||obj.field("success")=="false")
                        invalid(if("权限" in obj.field("msg","message")) Reason.PERMISSION else Reason.INVALID)
                    val count=obj.field("totalResult","totalCount","recordsTotal","total")
                    if(count.isNotEmpty()&&total==null) total=count.toIntOrNull()?.takeIf { it in 0..5000 } ?: invalid()
                    val keys=if(source==Source.LIST) listOf("items") else listOf("items","records","rows","list","data")
                    node=keys.firstNotNullOfOrNull { obj[it] } ?: invalid()
                }
                val rows=node as? JsonArray ?: invalid()
                if(page==1) expected=total else if(rows.isEmpty() || (total!=null&&expected!=total)) invalid()
                if(!seen.add(rows.hashCode())||result.size+rows.size>(expected?:5000)) invalid()
                result+=rows.map { (it as? JsonObject)?.standard()?:invalid() }
                if(expected==null||result.size==expected) return result
                if(rows.isEmpty())invalid()
            }
            invalid()
        }
        val raw=pages(Source.LIST)
        val students=raw.map { it.field("xh") }.filter { it.isNotBlank() }.distinct()
        val opaque=raw.map { it.field("xh_id") }.filter { it.isNotBlank() }.distinct()
        val student=students.singleOrNull().orEmpty()
        if(students.size>1 || (opaque.size>1 && (student.isBlank()||raw.any { it.field("xh")!=student }))) invalid(Reason.IDENTITY)
        val rows=raw.filter { it.name().isNotEmpty() || (it.field("kch").isNotEmpty() && it.field("cj","jd","xf","pscj","qmcj").isNotEmpty()) }
        if(raw.isNotEmpty()&&rows.isEmpty()||rows.any { !it.matchesTerm(t) }) invalid()
        val pieces=List(rows.size){mutableListOf<Component>()}
        val notes=linkedSetOf<String>()
        val keys=listOf("jxb_id","kch_id","kch","ksxzdm")
        fun valid(i:Int, p:JsonObject):Boolean {
            val course=rows[i]
            val local=course.field("xh_id").ifEmpty { opaque.singleOrNull().orEmpty() }
            val id=p.field("xh_id")
            if(!p.matchesTerm(t) || (p.field("xh").isNotEmpty() && student.isNotEmpty() && p.field("xh")!=student)) return false
            if(id.isNotEmpty() && (local.isNotEmpty()||student.isNotEmpty()) && id!=local && id!=student) return false
            return keys.all { p.field(it).isEmpty() || course.field(it).isEmpty() || p.field(it)==course.field(it) }
        }
        fun collect(i:Int,n:JsonElement,depth:Int=0){
            if(depth>5) return
            if(n is JsonArray){n.forEach{collect(i,it,depth+1)};return}
            val obj=(n as? JsonObject)?.standard()?:return
            if(!valid(i,obj)){notes+="已忽略归属不一致的分项";return}
            val out=pieces[i]
            val title=obj.field("xmblmc","xmmc","xmblm","name")
            if(title.isNotBlank())out.mergePart(part(title,obj.field("xmcj","score","df").ifEmpty { if(depth>0)obj.field("cj") else "" },obj.field("xmbl","xmblzb","weight","ratio","bl")))
            for(key in listOf("pscj","pscjfs","psfs","平时成绩","平时分"))out.mergePart(part("平时分",obj.field(key)))
            for(key in listOf("qmcj","qmcjfs","qmfs","qmblzh","期末成绩","卷面成绩","期末卷面成绩"))out.mergePart(part("期末分",obj.field(key)))
            for(s in obj.field("cjfxzh").split('；',';',',','，','、')){
                val cleaned=s.replace(ratio,"").trim()
                val fields=cleaned.split('：',':','=','（','(',limit=2)
                out.mergePart(part(fields.first(),fields.getOrNull(1)?.trimEnd(')','）').orEmpty(),ratio.find(s)?.groupValues?.get(1).orEmpty()))
            }
            for(key in listOf("components","cjfx","cjfxlist","cjfx_list","cjmx","xmbl","xmbllist","xmbl_list","成绩细分","分项成绩","items","data","rows"))
                obj[key]?.let { if(it is JsonArray || it is JsonObject) collect(i,it,depth+1) }
        }
        rows.forEachIndexed { i,r->collect(i,r) }
        fun missing(i:Int)=pieces[i].none { it.name=="平时分"&&it.score.isNotBlank() }
        fun snapshot()=Transcript(rows.mapIndexed {i,r->Mark(r.name().ifEmpty { "课程 "+r.field("kch") },r.field("cj"),r.field("xf"),r.field("jd"),r.field("ksxz"),pieces[i].toList())},notes.joinToString("。"))
        if(rows.indices.none(::missing))return snapshot()
        partial(snapshot())
        try {
            for(p in pages(Source.PARTS)){
                val key=keys.take(3).firstOrNull{p.field(it).isNotEmpty()}
                val candidates=rows.indices.filter { i->
                    val matches=if(key==null) p.name().isNotEmpty()&&rows[i].name()==p.name() else rows[i].field(key)==p.field(key)
                    matches && valid(i,p)
                }
                val index=candidates.singleOrNull() ?: candidates.singleOrNull{ p.field("jxbmc").isNotEmpty()&&p.field("jxbmc")==rows[it].field("jxbmc") }
                if(index==null){notes+="部分分项无法唯一匹配";continue}
                collect(index,p,1)
            }
            partial(snapshot())
            for(i in rows.indices.filter { missing(it) && rows[it].field("jxb_id").isNotBlank() }.take(60)){
                pause()
                val r=rows[i]
                val fields=fixed+mapOf("jxb_id" to r.field("jxb_id"),"kcmc" to r.name(),"xh_id" to r.field("xh_id")).filterValues { it.isNotBlank() }
                val body=post(Source.DETAIL,fields)
                if(body.trimStart().startsWith("<")) htmlParts(body).forEach { pieces[i].mergePart(it) }
                else collect(i,json(body),1)
                partial(snapshot())
            }
        } catch(e: GradeIssue){
            if(e.reason==Reason.SIGN_IN)throw e
            notes+=if(e.reason==Reason.PERMISSION)"学校未授权查询更多分项，已保留可查看的成绩" else "有些明细暂时无法读取"
        }
        return snapshot()
    }
}
