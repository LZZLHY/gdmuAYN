package cn.gdmuayn.campus

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.coroutines.coroutineContext

private fun receiptKey()=UUID.randomUUID().toString().replace("-","")
internal data class FeedbackDraft(val key:String,val kind:String,val message:String,val contact:String,val files:List<FeedbackAttachment>)

internal suspend fun uploadFeedback(d:FeedbackDraft,progress:(Int)->Unit,active:(HttpURLConnection?)->Unit):String{
    val base=BuildConfig.CAMPUS_API
    if(!base.startsWith("https://")&&!(BuildConfig.DEBUG&&base=="http://127.0.0.1:18781"))
        throw FeedbackProblem("这个安装包尚未配置反馈服务。")
    if(d.message.isBlank()||d.message.length>2000||d.contact.length>100)throw FeedbackProblem("请核对反馈内容和联系方式。")
    if(d.files.count{it.video}>1||d.files.count{!it.video}>MAX_PHOTOS)throw FeedbackProblem("最多添加 6 张图片和 1 段视频。")
    var remaining=ATTACHMENT_BYTES
    for(f in d.files){
        if(!f.file.isFile||f.file.length()!=f.bytes)throw FeedbackProblem("附件已失效，请移除后重新添加。")
        checkFeedbackSize(f.bytes,f.video,remaining);remaining-=f.bytes
    }
    val boundary="gdmu"+receiptKey()
    fun head(name:String)="--"+boundary+"\r\nContent-Disposition: form-data; name=\""+name+"\""
    val fields=mapOf("key" to d.key,"kind" to d.kind,"message" to d.message.trim(),"contact" to d.contact.trim(),"version" to BuildConfig.VERSION_NAME)
    val preamble=fields.entries.joinToString(""){(k,v)->head(k)+"\r\n\r\n"+v+"\r\n"}.toByteArray()
    val headers=d.files.mapIndexed{i,f->
        val type=if(f.video)"video" else "image"
        (head(type)+"; filename=\"attachment-"+i+"."+f.type.substringAfter('/')+"\"\r\nContent-Type: "+f.type+"\r\n\r\n").toByteArray()
    }
    val tail=("--"+boundary+"--\r\n").toByteArray()
    val total=preamble.size+tail.size+headers.sumOf{it.size+2}+d.files.sumOf{it.bytes}
    val c=(URL(base+"/v1/feedback").openConnection() as HttpURLConnection).apply{
        instanceFollowRedirects=false;useCaches=false;requestMethod="POST";doOutput=true
        connectTimeout=15_000;readTimeout=90_000;setFixedLengthStreamingMode(total)
        setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary)
        setRequestProperty("Accept","application/json")
    }
    active(c)
    try{
        c.outputStream.buffered(64*1024).use{out->
            out.write(preamble)
            val buf=ByteArray(64*1024)
            var sent=0L;var last=-1
            d.files.forEachIndexed{i,f->
                out.write(headers[i])
                f.file.inputStream().use{input->
                    while(true){
                        coroutineContext.ensureActive()
                        val n=input.read(buf);if(n<0)break
                        out.write(buf,0,n);sent+=n
                        val percent=(sent*100/total).toInt()
                        if(percent!=last){last=percent;progress(percent)}
                    }
                }
                out.write(13);out.write(10)
            }
            out.write(tail)
        }
        progress(100)
        when(c.responseCode){
            201->{
                val buf=ByteArray(1024)
                val text=c.inputStream.use{input->
                    var len=0
                    while(len<buf.size){val n=input.read(buf,len,buf.size-len);if(n<0)break;len+=n}
                    String(buf,0,len,Charsets.UTF_8)
                }
                return JSONObject(text).getString("ticket").also{check(it.matches(Regex("[0-9a-f]{24}")))}
            }
            400,415->throw FeedbackProblem("请检查反馈内容，附件支持图片和 MP4 录屏。")
            413->throw FeedbackProblem("附件超过上限，请裁短视频或减少图片。")
            429->throw FeedbackProblem("短时间内提交较多，请稍后再试。")
            507->throw FeedbackProblem("反馈收件箱暂时已满，请稍后再试。")
            503->throw FeedbackProblem("收件服务正忙，内容已保留，请稍后重试。")
            else->throw FeedbackProblem("收件状态未确认，稍后可以重试同一条反馈。")
        }
    }finally{active(null);c.disconnect()}
}

internal class FeedbackModel(app:Application):AndroidViewModel(app){
    var idea by mutableStateOf(false)
    var message by mutableStateOf("")
    var contact by mutableStateOf("")
    var files by mutableStateOf(listOf<FeedbackAttachment>())
        private set
    var status by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(-1)
        private set
    var problem by mutableStateOf("")
    var ticket by mutableStateOf("")
        private set
    private var key=receiptKey()
    private var job:Job?=null
    @Volatile private var connection:HttpURLConnection?=null
    val busy get()=status.isNotBlank()
    val dirty get()=files.isNotEmpty()||message.isNotBlank()||contact.isNotBlank()
    private val folder=File(app.cacheDir,"feedback-"+key).apply{mkdirs()}
    init{
        viewModelScope.launch(Dispatchers.IO){
            app.cacheDir.listFiles()?.filter{it!=folder&&it.name.matches(Regex("feedback-[a-f0-9]{32}"))&&
                it.lastModified()<System.currentTimeMillis()-86_400_000L}?.forEach{it.deleteRecursively()}
        }
    }
    fun remove(f:FeedbackAttachment){
        if(busy)return
        files=files-f;f.file.delete();problem=""
    }
    fun pick(uris:List<Uri>,video:Boolean){
        if(busy||uris.isEmpty())return
        if((video&&(uris.size>1||files.any{it.video}))||(!video&&uris.size+files.count{!it.video}>MAX_PHOTOS)){
            problem="一条反馈最多附 6 张图和 1 段视频，请减少选择。";return
        }
        job=viewModelScope.launch{
            problem="";status=if(video)"正在检查录屏…" else "正在准备图片…"
            try{
                for(uri in uris){
                    val left=ATTACHMENT_BYTES-files.sumOf{it.bytes}
                    val file=withContext(Dispatchers.IO){prepareAttachment(getApplication(),uri,folder,video,left)}
                    files=files+file
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){problem=(e as? FeedbackProblem)?.hint?:"附件无法处理，请尝试其他图片或 MP4 录屏。"}
            finally{status=""}
        }
    }
    fun send(){
        if(busy||message.isBlank()||ticket.isNotEmpty())return
        val d=FeedbackDraft(key,if(idea)"idea" else "issue",message,contact,files)
        job=viewModelScope.launch{
            status="正在发送";progress=0;problem=""
            try{
                val result=withContext(Dispatchers.IO){
                    uploadFeedback(d,{p->progress=p},{connection=it})
                }
                clearInput();ticket=result
            }catch(e:CancellationException){problem="发送已取消。如未收到回执，可以重试。";throw e}
            catch(e:Exception){problem=(e as? FeedbackProblem)?.hint?:"暂时没有收到回执。请检查网络后重试，内容会留在这里。"}
            finally{status="";progress=-1}
        }
    }
    fun cancel(){
        job?.cancel()
        connection?.let{c->viewModelScope.launch(Dispatchers.IO){c.disconnect()}}
    }
    private fun clearInput(){
        folder.listFiles()?.forEach{it.delete()};files=emptyList();message="";contact="";key=receiptKey();idea=false;problem=""
    }
    fun reset(){if(!busy){clearInput();ticket=""}}
    override fun onCleared(){job?.cancel();folder.deleteRecursively();super.onCleared()}
}
