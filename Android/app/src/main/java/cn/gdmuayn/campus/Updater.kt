package cn.gdmuayn.campus

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val MAX_APK=80L*1024*1024
data class Release(val version:String,val code:Long,val bytes:Long,val digest:String,val notes:String,val channel:String,val cdn:Boolean=false)
internal const val UPDATE_ORIGIN="https://gdmu.naiwa.org.cn"
private const val APK_EDGE="https://dl.gdmu.naiwa.org.cn"
internal fun cdnEnabled(origin:String,header:String?)=origin==UPDATE_ORIGIN&&header=="cdn-v1"
internal fun apkSources(origin:String,sha:String,cdn:Boolean):List<String>{
    require(sha.matches(Regex("[a-f0-9]{64}")))
    val path="/v1/apk/"+sha
    return buildList{
        if(cdn&&origin==UPDATE_ORIGIN)add(APK_EDGE+path+".apk")
        add(origin+path)
    }
}
internal suspend fun <T> firstVerified(sources:List<String>,receive:suspend (String)->T):T{
    for(candidate in sources.dropLast(1)){
        currentCoroutineContext().ensureActive()
        try{return receive(candidate)}
        catch(cancel:CancellationException){throw cancel}
        catch(_:Exception){currentCoroutineContext().ensureActive()}
    }
    currentCoroutineContext().ensureActive()
    return receive(sources.last())
}
fun descriptor(text:String,channel:String,appId:String,current:Long):Release?{
    val obj=JSONObject(text)
    require(channel in setOf("beta","stable"))
    if(obj.opt("available")==false)return null
    require(obj.opt("available")==true)
    if(obj.has("state")&&obj.opt("state")!="live")return null
    require(obj.getString("package")==appId && obj.getString("channel")==channel)
    fun whole(name:String):Long=when(val n=obj.get(name)){is Long->n;is Int->n.toLong();else->error("Invalid integer")}
    val code=whole("code")
    if(code<=current)return null
    val sha=obj.getString("sha256")
    val size=whole("bytes")
    val version=obj.getString("version")
    require(sha.matches(Regex("[a-f0-9]{64}"))&&size in 1..MAX_APK&&version.matches(Regex("[A-Za-z0-9.+_-]{1,64}")))
    return Release(version,code,size,sha,(obj.opt("notes") as? String).orEmpty().take(4000),channel)
}

object PackageUpdate {
    private val storage=Mutex()
    private fun connect(address:String):HttpURLConnection {
        val base=BuildConfig.CAMPUS_API
        require(BuildConfig.DIRECT_UPDATES && (base.startsWith("https://")||BuildConfig.DEBUG&&base=="http://127.0.0.1:18781"))
        require(address.startsWith(base+"/") || base==UPDATE_ORIGIN&&address.startsWith(APK_EDGE+"/v1/apk/"))
        return (URL(address).openConnection() as HttpURLConnection).apply{
            connectTimeout=6000;readTimeout=20000;instanceFollowRedirects=false;useCaches=false
            setRequestProperty("Accept-Encoding","identity")
        }
    }
    suspend fun check(channel:String):Release?=withContext(Dispatchers.IO){
        require(channel in setOf("stable","beta"))
        val c=connect(BuildConfig.CAMPUS_API+"/v1/android/"+BuildConfig.APPLICATION_ID+"/"+channel)
        try{
            check(c.responseCode==200)
            val data=c.inputStream.use { input->
                val buffer=ByteArray(65536)
                var size=0
                while(size<buffer.size){
                    val n=input.read(buffer,size,buffer.size-size);if(n<0)break
                    size+=n
                }
                require(size<buffer.size)
                String(buffer,0,size,Charsets.UTF_8)
            }
            descriptor(data,channel,BuildConfig.APPLICATION_ID,BuildConfig.VERSION_CODE.toLong())
                ?.copy(cdn=cdnEnabled(BuildConfig.CAMPUS_API,c.getHeaderField("X-GDMU-Delivery")))
        }finally{c.disconnect()}
    }
    @Suppress("DEPRECATION")
    fun validate(ctx:Context,file:File,meta:Release) {
        require(file.isFile&&file.length()==meta.bytes)
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use{stream->
            val buffer=ByteArray(65536)
            while(true){val n=stream.read(buffer);if(n<0)break;digest.update(buffer,0,n)}
        }
        require(digest.digest().joinToString(""){"%02x".format(it)}==meta.digest)
        val flags=if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pm=ctx.packageManager
        val before=pm.getPackageInfo(ctx.packageName,flags)
        val after=requireNotNull(pm.getPackageArchiveInfo(file.absolutePath,flags))
        require(after.packageName==ctx.packageName && after.versionName==meta.version)
        require(PackageInfoCompat.getLongVersionCode(after)==meta.code && meta.code>PackageInfoCompat.getLongVersionCode(before))
        require((after.applicationInfo?.minSdkVersion?:Int.MAX_VALUE)<=Build.VERSION.SDK_INT)
        fun signers(p:PackageInfo)=if(Build.VERSION.SDK_INT>=28)p.signingInfo?.apkContentsSigners?.toSet() else p.signatures?.toSet()
        val allowed=signers(before)
        require(!allowed.isNullOrEmpty()&&signers(after)==allowed)
    }
    suspend fun download(ctx:Context,meta:Release,progress:(Float)->Unit):File=withContext(Dispatchers.IO){
        storage.withLock {
            val dir=File(ctx.cacheDir,"updates").apply{mkdirs()}
            val out=File(dir,meta.digest+".apk")
            val part=File(dir,meta.digest+".part")
            // Recheck an advertised CDN release before using a potentially cached object.
            val current=if(meta.cdn)check(meta.channel)else meta
            require(current!=null&&current.digest==meta.digest&&current.code==meta.code&&
                current.version==meta.version&&current.bytes==meta.bytes)
            firstVerified(apkSources(BuildConfig.CAMPUS_API,meta.digest,current.cdn)){address->
                val con=connect(address)
                try{
                    check(con.responseCode==200)
                    val length=con.contentLengthLong
                    require(length==meta.bytes||length==-1L)
                    withContext(Dispatchers.Main.immediate){progress(0f)}
                    con.inputStream.use{input->part.outputStream().use{dest->
                        val buf=ByteArray(65536)
                        var bytes=0L
                        var shown=-1L
                        while(true){
                            currentCoroutineContext().ensureActive()
                            val n=input.read(buf);if(n<0)break
                            bytes+=n;require(bytes<=meta.bytes);dest.write(buf,0,n)
                            val percent=bytes*100/meta.bytes
                            if(percent!=shown){
                                shown=percent
                                withContext(Dispatchers.Main.immediate){progress(bytes.toFloat()/meta.bytes)}
                            }
                        }
                        require(bytes==meta.bytes)
                    }}
                    currentCoroutineContext().ensureActive()
                    validate(ctx,part,meta)
                    currentCoroutineContext().ensureActive()
                    check(part.renameTo(out))
                    out
                } finally {con.disconnect();part.delete()}
            }
        }
    }
}

internal enum class UpdateStage { Idle, Checking, Current, Offline, Available, Downloading, Ready, Verifying, Failed }

/** One per MainActivity ViewModelStore. A configuration change is not a new launch. */
internal class UpdateModel internal constructor(
    app:Application,
    val enabled:Boolean,
    private val lookup:suspend (String)->Release?
):AndroidViewModel(app){
    constructor(app:Application):this(app,BuildConfig.DIRECT_UPDATES,PackageUpdate::check)

    private val prefs=app.getSharedPreferences("update_preferences",Context.MODE_PRIVATE)
    private val launch=StartupUpdatePolicy()
    var channel by mutableStateOf(updateChannel(prefs.getString("channel",null),BuildConfig.DEBUG))
        private set
    var release by mutableStateOf<Release?>(null)
        private set
    var stage by mutableStateOf(UpdateStage.Idle)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var prompting by mutableStateOf(false)
        private set
    private var file:File?=null
    private var task:Job?=null
    private var generation=0
    val busy get()=stage in setOf(UpdateStage.Checking,UpdateStage.Downloading,UpdateStage.Verifying)

    fun checkAtLaunch(){
        if(launch.begin(enabled)&&stage==UpdateStage.Idle)checkNow(automatic=true)
    }
    fun offerIfReady(homeClear:Boolean,foreground:Boolean){
        if(launch.claim(homeClear,foreground,stage==UpdateStage.Available && release!=null))prompting=true
    }
    fun later(){
        if(stage==UpdateStage.Downloading)cancelDownload()
        prompting=false
        launch.silence()
    }
    fun enterManualPage(){
        launch.silence()
        prompting=false
        // Join a running startup check. Preserve an existing download or a verified file.
        if(stage in setOf(UpdateStage.Idle,UpdateStage.Current,UpdateStage.Offline,UpdateStage.Failed))checkNow()
    }
    fun selectChannel(value:String){
        if(!enabled||busy||value==channel||value !in setOf("stable","beta"))return
        channel=value
        prefs.edit().putString("channel",value).apply()
        checkNow()
    }
    fun checkNow(automatic:Boolean=false){
        if(!enabled||busy)return
        if(!automatic)launch.silence()
        val request=++generation
        val target=channel
        release=null;file=null;stage=UpdateStage.Checking
        task=viewModelScope.launch{
            try {
                val found=lookup(target)
                ensureActive()
                if(request!=generation)return@launch
                release=found?.takeIf{it.channel==target&&it.code>BuildConfig.VERSION_CODE}
                stage=if(release==null)UpdateStage.Current else UpdateStage.Available
                if(release==null)launch.silence()
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                if(request==generation){launch.silence();stage=UpdateStage.Offline}
            }
        }
    }
    fun download(){
        val m=release?:return
        if(!enabled||stage !in setOf(UpdateStage.Available,UpdateStage.Failed))return
        val request=++generation
        progress=0f;file=null;stage=UpdateStage.Downloading
        task=viewModelScope.launch{
            try{
                val result=PackageUpdate.download(getApplication(),m){fraction->
                    if(generation==request)progress=fraction.coerceIn(0f,1f)
                }
                ensureActive()
                if(generation==request){file=result;stage=UpdateStage.Ready}
            }catch(e:CancellationException){throw e}
            catch(_:Exception){if(generation==request)stage=UpdateStage.Failed}
        }
    }
    fun cancelDownload(){
        if(stage!=UpdateStage.Downloading)return
        generation++
        task?.cancel()
        progress=0f;stage=UpdateStage.Available
    }
    fun installFailed(){if(stage==UpdateStage.Ready)stage=UpdateStage.Failed}
    suspend fun confirmInstall(open:(File)->Unit){
        if(stage!=UpdateStage.Ready)return
        val apk=file?:return
        val m=release?:return
        stage=UpdateStage.Verifying
        try{
            withContext(Dispatchers.IO){PackageUpdate.validate(getApplication(),apk,m)}
            currentCoroutineContext().ensureActive()
            open(apk)
            stage=UpdateStage.Ready
        }catch(e:CancellationException){stage=UpdateStage.Ready;throw e}
        catch(_:Exception){stage=UpdateStage.Failed}
    }
}

@Composable internal fun UpdateActions(vm:UpdateModel,dialog:Boolean){
    val ctx=LocalContext.current
    val owner=androidx.lifecycle.compose.LocalLifecycleOwner.current
    val scope=rememberCoroutineScope()
    var allowed by remember{mutableStateOf(ctx.packageManager.canRequestPackageInstalls())}
    val settings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
        allowed=ctx.packageManager.canRequestPackageInstalls()
    }
    when(vm.stage){
        UpdateStage.Downloading->{
            val p=vm.progress
            Text(if(p>=1f)"正在校验安装包…" else "正在下载  "+(p*100).toInt()+"%",fontWeight=FontWeight.SemiBold,fontSize=15.sp)
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress={p},modifier=Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)))
            TextButton(onClick=vm::cancelDownload){Text("取消下载")}
        }
        UpdateStage.Verifying,UpdateStage.Checking->LinearProgressIndicator(Modifier.fillMaxWidth())
        UpdateStage.Ready->{
            YellowButton(if(allowed)"交给系统安装" else "允许本应用安装更新"){
                try{
                    if(!ctx.packageManager.canRequestPackageInstalls()){
                        settings.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+ctx.packageName)))
                    }else scope.launch{
                        vm.confirmInstall{apk->
                            if(owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)){
                                val uri=FileProvider.getUriForFile(ctx,ctx.packageName+".updates",apk)
                                ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                            }
                        }
                    }
                }catch(_:Exception){vm.installFailed()}
            }
        }
        UpdateStage.Available->YellowButton(if(dialog)"立即更新" else "下载更新"){vm.download()}
        UpdateStage.Failed->YellowButton("重新下载"){vm.download()}
        else->YellowButton("重新检查"){vm.checkNow()}
    }
}

@Composable internal fun UpdatePage(vm:UpdateModel,close:()->Unit){
    LaunchedEffect(vm){vm.enterManualPage()}
    PageHead("小鹭来信","应用更新  ·  Android "+BuildConfig.VERSION_NAME){CircleAction(Icons.Outlined.Close,"返回",click=close)}
    if(!vm.enabled){Hint("请前往原下载渠道检查更新。");return}
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        for((c,n) in listOf("stable" to "稳定版","beta" to "测试版")){
            FilterChip(vm.channel==c,{vm.selectChannel(c)},{Text(n)},enabled=!vm.busy)
        }
    }
    val m=vm.release
    val status=when(vm.stage){
        UpdateStage.Checking,UpdateStage.Idle->"检查更新中"
        UpdateStage.Offline->"暂时连不上"
        UpdateStage.Current->"没有新版本"
        UpdateStage.Ready->"校验通过"
        UpdateStage.Failed->"更新未完成"
        UpdateStage.Verifying->"正在复核"
        UpdateStage.Downloading->"下载中"
        UpdateStage.Available->"发现新版本"
    }
    Box(Modifier.fillMaxWidth().padding(vertical=14.dp).heightIn(min=154.dp).clip(RoundedCornerShape(23.dp)).border(1.6.dp,ink,RoundedCornerShape(23.dp))){
        Image(painterResource(if(m!=null)R.drawable.egret_run else R.drawable.egret_nap),null,Modifier.matchParentSize(),contentScale=ContentScale.FillBounds)
        Column(Modifier.fillMaxWidth(.55f).padding(start=18.dp,top=25.dp,bottom=18.dp)){
            Text(status,fontFamily=Hand,fontSize=21.sp,color=Ink)
            Text(m?.version?:BuildConfig.VERSION_NAME,fontSize=27.sp,lineHeight=33.sp,fontWeight=FontWeight.Bold,color=Ink)
            if(m!=null)Text(m.sizeLabel(),color=Ink)
        }
    }
    if(m!=null){
        Label("这次更新")
        Text(m.notes.ifBlank{"开发者没有填写更新说明。"},modifier=Modifier.padding(bottom=16.dp),lineHeight=23.sp)
    }
    Hint(when(vm.stage){
        UpdateStage.Failed->"下载中断或安装包校验未通过，请重新下载。"
        UpdateStage.Offline->"更新服务不可用，仍可正常使用课表和成绩。"
        UpdateStage.Current->"该通道暂时没有比当前版本更新的安装包。"
        else->"只安装同包名、同签名且版本更高的应用。下载后由你确认安装。"
    },Modifier.padding(vertical=12.dp))
    UpdateActions(vm,dialog=false)
    if(!vm.busy){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
            TextButton(onClick=close){Text("稍后再说")}
            if(m!=null)TextButton(onClick={vm.checkNow()}){Text("重新检查")}
        }
    }
}
