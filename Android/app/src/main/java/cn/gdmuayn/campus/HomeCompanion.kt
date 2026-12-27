package cn.gdmuayn.campus

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.gdmuayn.core.Meeting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

internal enum class Moment { DAWN, MORNING, NOON, BREAK, SOON, CLASS, LAB, EXAM, FREE, EVENING }

internal fun greetingMoment(minute:Int, nextToday:Meeting?, hasUntimed:Boolean):Moment = when {
    nextToday?.category=="考试" && nextToday.from-minute<=90 -> Moment.EXAM
    nextToday!=null && nextToday.from<=minute && nextToday.until>minute -> Moment.CLASS
    nextToday!=null && nextToday.from-minute in 1..45 &&
        (nextToday.category=="实验" || nextToday.title.contains("实验")) -> Moment.LAB
    nextToday!=null && nextToday.from-minute in 1..15 -> Moment.SOON
    minute<5*60 || minute>=23*60 -> Moment.DAWN
    minute<10*60 -> Moment.MORNING
    minute in 11*60 until 14*60 -> Moment.NOON
    minute>=18*60 -> Moment.EVENING
    nextToday==null && !hasUntimed -> Moment.FREE
    else -> Moment.BREAK
}

// Keep the same intent in both languages. Only the small, tappable speech bubble changes language.
private val phrases=mapOf(
    Moment.DAWN to listOf(
        "还没睡呀？" to "仲未瞓呀？", "枕头在等你" to "枕头等紧你",
        "小鹭先打个盹" to "小鹭瞓阵先", "明早再翻这页" to "听朝再睇啦"
    ),
    Moment.MORNING to listOf(
        "早八也要吃早饭" to "早八都要食早餐", "书包拉链拉好啦" to "书包拉链拉好喇",
        "带上校园卡呀" to "带埋校园卡呀", "小鹭陪你出门" to "小鹭陪你出门口"
    ),
    Moment.NOON to listOf(
        "饭堂见！" to "饭堂见喇！", "今天加个蛋？" to "今日加只蛋？",
        "留点时间午休" to "食饱瞓阵啦", "午饭想吃什么？" to "晏昼食咩好？"
    ),
    Moment.BREAK to listOf(
        "课间喝口水" to "饮啖水先", "去走廊吹吹风" to "去走廊吹下风",
        "笔记留一行给我" to "留行笔记畀我", "看会儿窗外吧" to "望下窗出面啦"
    ),
    Moment.SOON to listOf(
        "下节课在哪栋？" to "下堂喺边栋？", "别走错教室啦" to "咪行错课室呀",
        "笔和书都带了？" to "带齐书同笔未？", "小鹭先飞过去" to "小鹭飞过去先"
    ),
    Moment.CLASS to listOf(
        "我帮你守着课表" to "我帮你睇住课表", "下课再聊呀" to "落堂再倾呀",
        "先把重点圈起来" to "圈低重点先", "小鹭也在听课" to "小鹭都有听书"
    ),
    Moment.LAB to listOf(
        "实验服带了吗？" to "带咗实验袍未？", "先翻翻实验预习" to "睇下预习先",
        "别落下记录本" to "带埋记录簿呀", "小鹭也换白大褂" to "我都着白袍喇"
    ),
    Moment.EXAM to listOf(
        "证件带齐了吗？" to "证件带齐未？", "先看一眼考场" to "睇清楚考场先",
        "稳住，一题一题来" to "定啲，逐题嚟", "小鹭给你打气" to "小鹭撑你呀"
    ),
    Moment.FREE to listOf(
        "去操场散个步？" to "去操场行个圈？", "今天也能慢一点" to "慢慢嚟都得",
        "想去图书馆吗？" to "去图书馆咩？", "分你半朵云" to "分半朵云畀你"
    ),
    Moment.EVENING to listOf(
        "今晚早点休息" to "今晚早啲唞", "给明天留点电" to "留返啲电畀听日",
        "抬头看看月亮" to "抬头望下月光", "明早第一节是啥？" to "听朝第一堂咩课？"
    )
)
private val everyday=listOf(
    "有课咩？我看看" to "有课咩？我睇下", "今天也见到你啦" to "今日又见到你喇",
    "再戳就要起飞啦" to "再㩒就飞走喇", "借你一根羽毛" to "借条羽毛畀你",
    "小鹭报到！" to "小鹭到咗喇！", "我可没偷吃面包" to "我冇偷食面包呀"
)

internal class GreetingDeck(private val random:Random=Random.Default) {
    private var moment:Moment?=null
    private var remaining=emptyList<Pair<String,String>>()
    private var previous:Pair<String,String>?=null

    fun next(scene:Moment,cantonese:Boolean):String {
        if(scene!=moment||remaining.isEmpty()){
            moment=scene
            val relevant=phrases.getValue(scene).shuffled(random)
            val first=relevant.first{it!=previous}
            remaining=listOf(first)+((relevant-first)+everyday).shuffled(random)
        }
        val line=remaining.first()
        remaining=remaining.drop(1)
        previous=line
        return if(cantonese)line.second else line.first
    }
}

internal class EgretVoice(ctx:Context){
    private val prefs=ctx.getSharedPreferences("settings",Context.MODE_PRIVATE)
    private val deck=GreetingDeck()
    var cantonese by mutableStateOf(prefs.getBoolean("egretCantonese",false))
        private set
    fun setDialect(enabled:Boolean){
        cantonese=enabled
        prefs.edit().putBoolean("egretCantonese",enabled).apply()
    }
    fun next(scene:Moment)=deck.next(scene,cantonese)
}

@Composable internal fun VoiceSetting(voice:EgretVoice){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .toggleable(voice.cantonese,role=Role.Switch,onValueChange=voice::setDialect).padding(vertical=12.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
        Sticker(Icons.Outlined.ChatBubbleOutline,Lemon)
        Column(Modifier.weight(1f)){
            Text("粤语小鹭",fontWeight=FontWeight.SemiBold,fontSize=16.sp)
            Hint(if(voice.cantonese)"点下首页嘅小鹭，倾两句啦" else "点首页的小鹭，用粤语打招呼")
        }
        Switch(checked=voice.cantonese,onCheckedChange=null)
    }
}

internal data class MeterSummary(val text:String,val time:String?=null,val low:Boolean=false)
private val clockFormat=DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Asia/Shanghai"))

internal fun meterSummary(bound:Boolean,data:UtilitySnapshot?,limits:Thresholds,now:Long):MeterSummary{
    if(!bound)return MeterSummary("绑定宿舍")
    val point=data?.history?.firstOrNull()?:return MeterSummary("查看余量")
    if(data.pending)return MeterSummary("等待新读数")
    if(!usablePoint(point.at,now,0)||!usablePoint(point.at,data.time,0))return MeterSummary("查看上次读数")
    val readings=buildList{
        if(data.hasPower)add("余电 "+point.power.stripTrailingZeros().toPlainString()+" 度")
        if(data.hasWater)add("余水 "+point.water.stripTrailingZeros().toPlainString()+" 吨")
    }
    val low=data.hasPower&&(point.power.signum()<0||meterAlert(point.power,limits.power,false).low)||
        data.hasWater&&(point.water.signum()<0||meterAlert(point.water,limits.water,false).low)
    return MeterSummary(readings.joinToString("   "),clockFormat.format(Instant.ofEpochSecond(point.at)),low)
}

@Composable internal fun HomeUtilities(now:Long,open:()->Unit){
    val ctx=LocalContext.current.applicationContext
    // Opening Today never requests a room or uploads a binding. Only read the selected room's local snapshot.
    val summary by produceState(MeterSummary("查看余量"),now/60){
        value=withContext(Dispatchers.IO){
            synchronized(UtilityStore){
                val bound=UtilityStore.binding(ctx)!=null
                meterSummary(bound,if(bound)UtilityStore.cached(ctx)else null,UtilityStore.limits(ctx),Instant.now().epochSecond)
            }
        }
    }
    val shape=RoundedCornerShape(18.dp)
    val background=if(summary.low)MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface
    Row(Modifier.padding(top=12.dp).fillMaxWidth().clip(shape).background(background)
        .border(1.dp,MaterialTheme.colorScheme.outlineVariant,shape).bounce(open)
        .padding(horizontal=13.dp,vertical=10.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Box(Modifier.size(40.dp)){
            Sticker(Icons.Outlined.WaterDrop,Sky)
            Icon(Icons.Outlined.Bolt,null,Modifier.align(Alignment.BottomEnd).size(18.dp)
                .background(Lemon,CircleShape).border(1.dp,Ink,CircleShape),tint=Ink)
        }
        Column(Modifier.weight(1f)){
            Text("宿舍水电",fontSize=16.sp,fontWeight=FontWeight.SemiBold)
            if(summary.time!=null)Text(summary.text,fontSize=14.sp,lineHeight=20.sp)
        }
        if(summary.time==null)Hint(summary.text)
        else Column(horizontalAlignment=Alignment.End){
            if(summary.low)Text("余量偏低",fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.error)
            Hint(summary.time.orEmpty()+" 采集")
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight,null,Modifier.size(20.dp))
    }
}
