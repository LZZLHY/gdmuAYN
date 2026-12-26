package cn.gdmuayn.campus

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.gdmuayn.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

fun currentTerm(today:LocalDate=now().toLocalDate()):Term =
    Term(if(today.monthValue>=9)today.year else today.year-1,if(today.monthValue in 2..8)2 else 1)

/** Cache only normalized course details. Never save the source response, student number or exam marks. */
class SchoolTimetable(private val ctx:Context){
    private val prefs=ctx.getSharedPreferences("class-list-v1",Context.MODE_PRIVATE)
    private val _cached=MutableStateFlow(load())
    val cached=_cached.asStateFlow()
    val status=MutableStateFlow("")
    val differences=MutableStateFlow(prefs.getString("diff","").orEmpty())
    @Volatile private var epoch=0L
    private val writes=Any()

    private fun load():LocalClasses?=runCatching {
        val root=JSONObject(prefs.getString("data",null)?:return null)
        val term=Term(root.getInt("year"),root.getInt("semester"))
        val a=root.getJSONArray("items")
        val list=List(a.length()) {i->
            val r=a.getJSONArray(i)
            ClassPeriod(r.getString(0),r.getString(1),r.getString(2),r.getInt(3),r.getString(4),r.getString(5),r.getInt(6),r.getInt(7),
                r.optInt(8,-1).takeIf{it>=0},r.optInt(9,-1).takeIf{it>=0},r.optString(10),r.optString(11))
        }
        val hours=mutableMapOf<String,CampusHours>()
        val mapping=root.optJSONObject("hours")?:JSONObject()
        for(key in mapping.keys()){
            val obj=mapping.getJSONObject(key)
            val slots=obj.getJSONObject("slots")
            hours[key]=CampusHours(obj.getString("label"),slots.keys().asSequence().associate{n->
                val b=slots.getJSONArray(n);n.toInt() to Bell(b.getInt(0),b.getInt(1))
            })
        }
        val dates=if(root.has("first")&&root.has("last"))TermDates(root.getLong("first"),root.getLong("last"))else null
        LocalClasses(Timetable(term,list,root.getInt("other")),root.getString("synced"),hours,dates,root.optBoolean("restoredHours"))
    }.getOrNull()

    fun clear(){
        epoch++
        synchronized(writes) { prefs.edit().clear().commit() }
        _cached.value=null;status.value="";differences.value=""
        (ctx.applicationContext as CampusApplication).exams.clear()
        AgendaRefresh.run(ctx)
    }
    suspend fun fetch(term:Term, post:SchoolPost):String {
        val version=++epoch
        status.value="正在同步学校课表…"
        val msg=try{
            val body=post(Source.TIMETABLE,mapOf("xnm" to term.year.toString(),"xqm" to term.code))
            val raw=withContext(Dispatchers.Default){parseTimetable(term,body)}
            val old=_cached.value?.takeIf{it.timetable.period==term}
            val locations=raw.rows.filter{it.campusKey.isNotBlank()}.groupBy{it.campusKey}
            val hours=mutableMapOf<String,CampusHours>()
            var restored=false
            var denied=false
            suspend fun supplementary(source:Source,fields:Map<String,String>):String? {
                if(denied)return null
                return try { post(source,fields) }catch(e:GradeIssue) {
                    if(e.reason==Reason.SIGN_IN)throw e
                    if(e.reason==Reason.PERMISSION)denied=true
                    null
                }
            }
            for((id,records)in locations.entries.take(6)){
                val label=records.map{it.campusLabel}.filter(String::isNotBlank).distinct()
                if(label.size>1)continue
                val res=supplementary(Source.BELLS,mapOf("xnm" to term.year.toString(),"xqm" to term.code,"xqh_id" to id))
                val slots=res?.let(::parseDayHours).orEmpty()
                val previous=old?.hours?.get(id)
                if(slots.isNotEmpty()&&records.all{it.first in slots&&it.last in slots})
                    hours[id]=CampusHours(label.singleOrNull().orEmpty(),slots)
                else if(previous!=null&&previous.label==label.singleOrNull().orEmpty()){
                    hours[id]=previous;restored=true
                }
            }
            val calendarHtml=if(locations.isNotEmpty())supplementary(Source.TERM_CALENDAR,emptyMap()) else null
            val dates=calendarHtml?.let{withContext(Dispatchers.Default){parseTermDates(it,term)}}?:old?.dates
            val table=withContext(Dispatchers.Default){raw.withHours(hours.mapValues{it.value.slots},schoolBellMap(body))}
            if(version!=epoch)return "同步已取消"
            if(table.rows.isEmpty())"所选学期暂无可排课程，已保留本机日程"
            else {
                val stamp=now().toLocalDate().toString()
                val rows=JSONArray()
                for(r in table.rows)rows.put(JSONArray().put(r.course).put(r.place).put(r.teacher).put(r.weekday).put(r.sections).put(r.weeks).put(r.first).put(r.last).put(r.fromMinute?:-1).put(r.untilMinute?:-1).put(r.campusKey).put(r.campusLabel))
                val mapping=JSONObject()
                for((key,value)in hours){
                    val slots=JSONObject()
                    for((n,b)in value.slots)slots.put(n.toString(),JSONArray().put(b.from).put(b.until))
                    mapping.put(key,JSONObject().put("label",value.label).put("slots",slots))
                }
                val json=JSONObject().put("year",term.year).put("semester",term.semester).put("other",table.undated)
                    .put("synced",stamp).put("items",rows).put("hours",mapping).put("first",dates?.monday)
                    .put("last",dates?.lastDay).put("restoredHours",restored)
                val prior=_cached.value?.timetable
                val diff=changes(prior,table)
                val summary=if(diff.isNotEmpty()||prior?.period!=table.period)diff.joinToString("\n\n") else differences.value
                val saved=withContext(Dispatchers.IO){
                    synchronized(writes){
                        version==epoch && prefs.edit().putString("data",json.toString()).putString("diff",summary).commit()
                    }
                }
                if(version!=epoch)return "同步已取消"
                check(saved)
                differences.value=summary
                _cached.value=LocalClasses(table,stamp,hours,dates,restored)
                AgendaRefresh.run(ctx)
                if(BuildConfig.DEBUG)android.util.Log.i("CampusCheck","schedule_timed="+table.rows.count{it.fromMinute!=null}+" valid_weeks="+table.rows.count{it.index.isNotEmpty()}+" slots="+hours.values.sumOf{it.slots.size}+" first="+dates?.monday?.let(LocalDate::ofEpochDay)+" last="+dates?.lastDay?.let(LocalDate::ofEpochDay)+" restored="+restored)
                "已同步 "+table.rows.size+" 条上课安排"
            }
        }catch(e:CancellationException){if(version==epoch)status.value="";throw e}
        catch(e:GradeIssue){
            if(e.reason==Reason.SIGN_IN) {status.value="学校登录已失效";throw e}
            when(e.reason){
                Reason.PERMISSION->"学校未授权查看个人课表"
                Reason.NETWORK->"暂时无法连接教务系统，已保留原课表"
                else->"学校课表格式待核对，已保留本机日程"
            }
        }catch(_:Exception){"暂未能读取课表，请打开学校教务系统核对"}
        if(version==epoch)status.value=msg
        if(BuildConfig.DEBUG)android.util.Log.i("CampusCheck","timetable "+msg)
        return msg
    }
}

@Composable fun SchoolRows(data:LocalClasses?,day:LocalDate,start:Long?,full:Boolean){
    if(data==null)return
    val table=data.timetable
    val dated=start!=null && day.toEpochDay()-start in 0..363 &&
        currentTerm(LocalDate.ofEpochDay(start).plusDays(10))==table.period
    val today=if(dated)table.rows.filter{it.on(day.toEpochDay(),start!!)} else emptyList()
    var all by remember(data,day,dated){mutableStateOf(!dated)}
    if(!full && today.isEmpty())return
    if(full)Label("学校课表",if(!dated)"" else if(all)"只看当天" else "全部安排"){all=!all}
    else Label("今日学校课程")
    Panel{
        Hint(table.period.label+"  ·  "+data.synced+" 同步",Modifier.padding(vertical=8.dp))
        if(!dated)Hint("按学校节次和周次列出。请在课表设置里核对本学期第一周周一。",Modifier.padding(bottom=8.dp))
        val show=if(all)table.rows else today
        if(show.isEmpty())Hint("当天没有已排定的学校课程",Modifier.padding(vertical=12.dp))
        for(r in show){
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(vertical=12.dp)){
                Text(r.course,fontSize=16.sp,fontWeight=FontWeight.Bold)
                Text("周"+"一二三四五六日"[r.weekday-1]+" · 第"+r.sections+"节　"+r.weeks, fontSize=13.sp,color=MaterialTheme.colorScheme.primary)
                val details=listOf(r.place,r.teacher).filter(String::isNotBlank).joinToString(" · ")
                if(details.isNotEmpty())Hint(details)
            }
        }
        if(table.rows.any{it.index.isEmpty()} || table.undated>0)Hint("存在未排时段或特殊周次，请在教务系统核对。",Modifier.padding(vertical=8.dp))
    }
}
