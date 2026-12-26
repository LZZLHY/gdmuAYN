package cn.gdmuayn.campus

import android.content.Context
import cn.gdmuayn.core.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONTokener
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/** Read just the three relevant columns of a school-provided personal exam table, on request. */
const val examTableScript = """
(() => {
 if(location.origin !== "https://jw.gdmu.edu.cn")return "[]";
 const docs=[document];
 for(const f of document.querySelectorAll('iframe')){try{if(f.contentDocument&&f.contentWindow.location.origin===location.origin)docs.push(f.contentDocument)}catch(e){}}
 const result=[];
 for(const doc of docs)for(const table of doc.querySelectorAll("table")){
  const rows=Array.from(table.rows);
  for(let i=0;i<Math.min(rows.length,4);i++){
   const names=Array.from(rows[i].cells).map(c=>c.textContent.replace(/\s/g,""));
   const find=(vals)=>names.findIndex(x=>vals.includes(x));
   const a=find(["课程名称","考试科目","课程名"]),b=find(["考试时间","考试日期及时间","考试起止时间"]),c=find(["考试地点","考试场地","考场名称","考场","考试教室"]);
   if(a<0||b<0)continue;
   for(let row of rows.slice(i+1,101)){
    const cell=(j)=>(row.cells[j]?.innerText||"").trim().slice(0,100);
    if(cell(a)&&cell(b))result.push([cell(a),cell(b),cell(c)]);
   }
   break;
  }
 }
 return JSON.stringify(result);
})()
"""
private val examDates=Regex("""(20\d{2})[-年/.](\d{1,2})[-月/.](\d{1,2})日?.{0,18}?(\d{1,2}:\d{2})\s*[-~—至–]\s*(\d{1,2}:\d{2})""")
fun parseExams(array:JSONArray):List<Meeting> = (0 until array.length()).mapNotNull { i->
    val row=array.getJSONArray(i)
    val parts=examDates.find(row.getString(1).replace("：",":").replace("\n"," "))?.groupValues?:return@mapNotNull null
    val date=runCatching {LocalDate.of(parts[1].toInt(),parts[2].toInt(),parts[3].toInt())}.getOrNull()?:return@mapNotNull null
    val start=parseClock(parts[4])?:return@mapNotNull null
    val end=parseClock(parts[5])?:return@mapNotNull null
    val name=row.getString(0).trim()
    if(name.isEmpty()||end<=start)return@mapNotNull null
    Meeting(-2000000L-i,name,row.optString(2),"考试",date.toEpochDay(),start,end)
}.distinctBy {listOf(it.day,it.title,it.from,it.until,it.place)}

class Exams(private val ctx:Context) {
    private val prefs=ctx.getSharedPreferences("personal-exams",0)
    private val _items=MutableStateFlow(runCatching {parseExams(JSONArray(prefs.getString("rows","[]")))}.getOrDefault(emptyList()))
    val items=_items.asStateFlow()
    val message=MutableStateFlow(prefs.getString("sync","").orEmpty())
    private var epoch=0L
    fun clear(){epoch++;prefs.edit().clear().commit();_items.value=emptyList();message.value=""}
    suspend fun refresh(term:Term,post:SchoolPost):String{
        val version=++epoch
        val rows=JSONArray()
        val students=mutableSetOf<String>()
        var expected:Int?=null
        val pages=mutableSetOf<String>()
        val result=try{
            for(page in 1..12){
                val fields=mapOf("xnm" to term.year.toString(),"xqm" to term.code,
                    "ksmcdmb_id" to "","kch" to "","kc" to "","ksrq" to "","kkbm_id" to "",
                    "queryModel.showCount" to "30","queryModel.currentPage" to page.toString())
                val root=JSONObject(post(Source.EXAM_LIST,fields))
                require(root.optString("success")!="false"&&root.optString("flag")!="0")
                val data=root.getJSONArray("items")
                val count=root.optInt("totalResult",-1)
                require(count in 0..360&&(expected==null||expected==count))
                expected=count
                require(pages.add(data.toString())&&rows.length()+data.length()<=count)
                for(i in 0 until data.length()){
                    val row=data.getJSONObject(i)
                    require(row.optString("xnm")==term.year.toString()&&row.optString("xqm")==term.code)
                    val who=row.optString("xh").trim()
                    require(who.isNotEmpty() && who!="null")
                    students+=who
                    require(students.size==1)
                    val title=row.optString("kcmc").trim().take(100)
                    val place=row.optString("cdmc","").take(120)
                    val time=row.optString("kssj").trim().take(90)
                    val date=row.optString("ksrq").trim().take(14)
                    require(title.isNotBlank()&&title!="null")
                    val full=if(examDates.containsMatchIn(time))time else date+" "+time
                    rows.put(JSONArray().put(title).put(full).put(place))
                }
                if(rows.length()==count)break
                require(data.length()>0)
            }
            check(expected==rows.length())
            val parsed=parseExams(rows)
            if(version!=epoch)return "已取消"
            when {
                rows.length()==0->"本学期暂无考试安排，已保留之前的记录"
                parsed.size!=rows.length()->"有考试时间待确认，未覆盖已有记录"
                else->{
                    val stamp=now().toLocalDate().toString()+" · 已同步 "+parsed.size+" 场考试"
                    check(prefs.edit().putString("rows",rows.toString()).putString("sync",stamp).commit())
                    _items.value=parsed
                    AgendaRefresh.run(ctx)
                    stamp
                }
            }
        }catch(e:CancellationException){throw e}
        catch(e:GradeIssue){if(e.reason==Reason.SIGN_IN)throw e else if(e.reason==Reason.PERMISSION)"校方暂未开放考试查询" else "考试同步失败，仍保留原记录"}
        catch(_:Exception){"考试记录不完整或学期不符，未替换旧数据"}
        if(epoch==version)message.value=result
        if(BuildConfig.DEBUG)android.util.Log.i("CampusCheck","exam_sync="+result)
        return result
    }
    fun importPage(raw:String):Int{
        val rows=JSONArray(JSONTokener(raw).nextValue() as String)
        val parsed=parseExams(rows)
        if(parsed.isEmpty()||parsed.size!=rows.length())return 0
        epoch++
        message.value="由校方原页导入 "+parsed.size+" 场考试"
        prefs.edit().putString("rows",rows.toString()).putString("sync",message.value).apply()
        _items.value=parsed
        AgendaRefresh.run(ctx)
        return parsed.size
    }
}
