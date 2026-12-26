package cn.gdmuayn.campus

import android.content.Context
import cn.gdmuayn.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.time.LocalDate

class CalendarStore(private val ctx:Context) {
    private val prefs=ctx.getSharedPreferences("campus-calendar-v2",0)
    private val legacy=ctx.getSharedPreferences("settings",0)
    private val zoneNames=setOf("东莞校区","湛江校区","")
    private val _current=MutableStateFlow(load(prefs.getString("campus","").orEmpty()))
    val current=_current.asStateFlow()
    fun load(zone:String):CampusCalendar{
        require(zone in zoneNames)
        val saved=prefs.getString("data:$zone",null)
        if(saved==null){
            val day=legacy.getLong("firstMonday",Long.MIN_VALUE).takeIf{it!=Long.MIN_VALUE&&zone.isBlank()}
            return CampusCalendar(zone,day,emptyMap(),day?.let{currentTerm(LocalDate.ofEpochDay(it).plusDays(10))})
        }
        return runCatching{
            val obj=JSONObject(saved)
            val slots=obj.getJSONObject("bells")
            val times=slots.keys().asSequence().associate { id->
                val a=slots.getJSONArray(id);id.toInt() to Bell(a.getInt(0),a.getInt(1))
            }
            CampusCalendar(zone,obj.optLong("monday",Long.MIN_VALUE).takeUnless{it==Long.MIN_VALUE},times,
                if(obj.has("year"))Term(obj.getInt("year"),obj.getInt("sem")) else null)
        }.getOrDefault(CampusCalendar(zone))
    }
    fun save(cal:CampusCalendar){
        require(cal.campus in zoneNames)
        require(cal.monday==null||LocalDate.ofEpochDay(cal.monday!!).dayOfWeek.value==1)
        require(cal.bells.keys.all{it in 1..40} && cal.bells.toSortedMap().values.zipWithNext().all{(a,b)->a.until<=b.from})
        val times=JSONObject()
        for((k,v) in cal.bells)times.put(k.toString(),org.json.JSONArray().put(v.from).put(v.until))
        val obj=JSONObject().put("bells",times).put("monday",cal.monday).put("year",cal.academicTerm?.year).put("sem",cal.academicTerm?.semester)
        check(prefs.edit().putString("campus",cal.campus).putString("data:"+cal.campus,obj.toString()).commit())
        _current.value=cal
        AgendaRefresh.run(ctx)
    }
    fun clear(){
        check(prefs.edit().clear().commit())
        check(legacy.edit().remove("firstMonday").commit())
        _current.value=CampusCalendar()
        AgendaRefresh.run(ctx)
    }
}
