package cn.gdmuayn.campus

import android.app.Application
import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.*
import cn.gdmuayn.core.Meeting
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.time.*

val china: ZoneId = ZoneId.of("Asia/Shanghai")
fun now(): ZonedDateTime = ZonedDateTime.now(china)
fun ZonedDateTime.minuteOfDay() = hour * 60 + minute
fun LocalDate.shortDate() = "${monthValue}月${dayOfMonth}日  周" + "一二三四五六日"[dayOfWeek.value - 1]

@Entity(tableName = "agenda")
data class Lesson(
    @PrimaryKey(autoGenerate = true) val id: Long=0,
    val title:String, val place:String, val kind:String, val date:Long,
    val start:Int, val end:Int, val interval:Int, val count:Int, val note:String
) {
    fun model()=Meeting(id,title,place,kind,date,start,end,interval,count,note)
}

@Entity(tableName = "public_catalog")
data class StoredCatalog(@PrimaryKey val key:Int=1, val payload:String)
@Dao interface CampusDao {
    @Query("SELECT * FROM agenda ORDER BY start,id") fun schedule():Flow<List<Lesson>>
    @Upsert suspend fun save(item:Lesson)
    @Delete suspend fun remove(item:Lesson)
    @Query("DELETE FROM agenda") suspend fun clearLessons()
    @Query("SELECT payload FROM public_catalog WHERE [key]=1") suspend fun cached():String?
    @Upsert suspend fun saveCatalog(row:StoredCatalog)
}
@Database(entities=[Lesson::class,StoredCatalog::class],version=1,exportSchema=true)
abstract class CampusDb:RoomDatabase() { abstract fun dao():CampusDao }

class CampusApplication:Application() {
    val db by lazy { Room.databaseBuilder(this,CampusDb::class.java,"campus.db").build() }
    val account by lazy { SchoolAccount(this) }
    val classes by lazy { SchoolTimetable(this) }
    val calendar by lazy { CalendarStore(this) }
    val exams by lazy { Exams(this) }
}
fun Context.dao()=(applicationContext as CampusApplication).db.dao()

data class News(val title:String,val date:String,val url:String)
data class Feed(val calendars:List<News>,val notices:List<News>,val synced:Instant,val calendarAt:Instant=synced,val noticesAt:Instant=synced)
data class FeedState(val feed:Feed?=null,val status:String="读取公共信息",val working:Boolean=true,val checkedAt:Instant?=null,val online:Boolean=false)

fun readFeed(text:String):Feed {
    val root=JSONObject(text)
    require(root.getInt("version")==1)
    fun rows(name:String):List<News>{
        val array=root.getJSONArray(name)
        require(array.length() in 1..24)
        return List(array.length()) { i ->
            val x=array.getJSONObject(i)
            val url=x.getString("url")
            require(Regex("""https://jwc\.gdmu\.edu\.cn/info/(1006|1007|1008|1010)/\d+\.htm""").matches(url))
            require(("/1010/" in url) == (name=="calendars"))
            val title=x.getString("title")
            require(title.isNotBlank() && title.length<=250)
            News(title,LocalDate.parse(x.getString("date")).toString(),url)
        }
    }
    val ts=Instant.parse(root.getString("syncedAt"))
    return Feed(rows("calendars"),rows("notices"),ts,Instant.parse(root.optString("calendarAt",ts.toString())),Instant.parse(root.optString("noticesAt",ts.toString())))
}

internal fun fetchPublic(tag:String?):Pair<String?,String?> {
    val url=URI(BuildConfig.CAMPUS_API+"/v1/campus").toURL()
    val c=url.openConnection() as HttpURLConnection
    return try {
        c.instanceFollowRedirects=false
        c.connectTimeout=4000
        c.readTimeout=6000
        c.useCaches=false
        c.setRequestProperty("Accept","application/json")
        if(tag!=null)c.setRequestProperty("If-None-Match",tag)
        if(c.responseCode==304&&tag!=null)return null to tag
        if(c.responseCode in 500..599)throw java.io.IOException("Unavailable")
        check(c.responseCode==200)
        c.inputStream.buffered().use { stream ->
            val out=java.io.ByteArrayOutputStream()
            val buf=ByteArray(4096)
            while(true){
                val count=stream.read(buf)
                if(count<0)break
                require(out.size()+count<=128*1024)
                out.write(buf,0,count)
            }
            out.toString("UTF-8") to c.getHeaderField("ETag")?.takeIf{it.length<=100}
        }
    } finally { c.disconnect() }
}

class CampusModel(app:Application):AndroidViewModel(app) {
    private val dao=app.dao()
    val account=(app as CampusApplication).account
    val classes=(app as CampusApplication).classes
    val calendar=(app as CampusApplication).calendar
    val exams=(app as CampusApplication).exams
    fun signOut(){viewModelScope.launch { account.clear() }}
    val lessons=dao.schedule().map { all->all.map(Lesson::model) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000),emptyList())
    private val _feed=MutableStateFlow(FeedState())
    val feed=_feed.asStateFlow()
    private val prefs=app.getSharedPreferences("settings",Context.MODE_PRIVATE)
    val hidePlace=MutableStateFlow(prefs.getBoolean("hidePlace",false))
    fun privacy(hide:Boolean){
        hidePlace.value=hide
        prefs.edit().putBoolean("hidePlace",hide).apply()
        viewModelScope.launch { NextClassWidget().updateAll(appContext()) }
    }
    private fun appContext()=getApplication<Application>()
    private var job:Job?=null
    init { refresh() }
    fun onForeground(){
        val checked=feed.value.checkedAt
        if(checked==null||java.time.Duration.between(checked,Instant.now()).seconds>if(feed.value.online)900L else 20L)refresh()
    }
    fun checkService(){refresh()}
    fun refresh(){
        if(job?.isActive==true)return
        job=viewModelScope.launch(Dispatchers.IO) {
            val cached=dao.cached()
            val snapshot=cached?.let {runCatching{readFeed(it)}.getOrNull()}
            val local=snapshot?:runCatching { appContext().assets.open("campus.json").bufferedReader().use{readFeed(it.readText())} }.getOrNull()
            val fallback=if(snapshot==null)"内置公开资料" else "本机缓存"
            _feed.value=FeedState(local,"正在连接公共服务",true)
            if(BuildConfig.CAMPUS_API.isEmpty()){ _feed.value=FeedState(local,fallback,false,Instant.now());return@launch }
            val oldTag=if(snapshot!=null&&prefs.getString("catalog_origin",null)==BuildConfig.CAMPUS_API&&prefs.getString("catalog_stamp",null)==snapshot.synced.toString())prefs.getString("catalog_etag",null) else null
            try {
                val (json,tag)=try{fetchPublic(oldTag)}catch(_:java.io.IOException){
                    _feed.value=FeedState(local,"正在重连",true)
                    delay(800);fetchPublic(oldTag)
                }
                val next=if(json==null)requireNotNull(snapshot) else readFeed(json)
                if(local!=null&&next.synced<local.synced) {
                    // A newly selected server may have polled earlier than the existing cache.
                    // A successful connection is still online. Do not roll data back.
                    _feed.value=FeedState(local,"已连接 · 本机资料较新",false,Instant.now(),true)
                    if(BuildConfig.DEBUG)android.util.Log.i("CampusPublic","catalog=200 newer_local=true")
                    return@launch
                }
                if(json!=null){
                    dao.saveCatalog(StoredCatalog(payload=json))
                    prefs.edit().putString("catalog_origin",BuildConfig.CAMPUS_API).putString("catalog_stamp",next.synced.toString()).putString("catalog_etag",tag).apply()
                }
                val stale=minOf(next.calendarAt,next.noticesAt).isBefore(Instant.now().minusSeconds(7*3600))
                val status=when{stale->"已连接 · 来源待更新";json==null->"已连接 · 内容无变化";else->"已同步"}
                _feed.value=FeedState(next,status,false,Instant.now(),true)
                if(BuildConfig.DEBUG)android.util.Log.i("CampusPublic","catalog="+if(json==null)"304" else "200")
            } catch(e:CancellationException){throw e}
            catch(_:Exception){
                _feed.value=FeedState(local,"离线 · "+fallback,false,Instant.now())
                if(BuildConfig.DEBUG)android.util.Log.i("CampusPublic","catalog=offline")
            }
        }
    }
    fun change(meeting:Meeting?,delete:Boolean=false){
        viewModelScope.launch {
            if(meeting==null) { dao.clearLessons();calendar.clear() }
            else {
                val row=with(meeting){Lesson(id,title,place,category,day,from,until,interval,repeats,note)}
                if(delete)dao.remove(row) else dao.save(row)
            }
            AgendaRefresh.run(appContext())
        }
    }
}
