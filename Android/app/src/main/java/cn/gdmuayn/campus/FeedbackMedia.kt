package cn.gdmuayn.campus

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.*
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.graphics.scale
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.coroutineContext

internal const val IMAGE_BYTES=12_000_000L
internal const val VIDEO_BYTES=100_000_000L
internal const val ATTACHMENT_BYTES=120_000_000L
internal const val MAX_PHOTOS=6
internal class FeedbackProblem(val hint:String):Exception()
internal data class FeedbackAttachment(val file:File,val type:String,val preview:Bitmap?,val sourceBytes:Long,val duration:Long=0){
    val video get()=type=="video/mp4"
    val bytes=file.length()
}
internal fun attachmentSize(bytes:Long)=if(bytes<1_000_000L)"${(bytes+999)/1000} KB" else String.format(Locale.ROOT,"%.1f MB",bytes/1_000_000.0)
internal fun checkFeedbackSize(length:Long,video:Boolean,remaining:Long){
    if(length>if(video)VIDEO_BYTES else IMAGE_BYTES)
        throw FeedbackProblem(if(video)"视频超过 100 MB，请先裁短录屏。" else "图片超过 12 MB，请选择较小的图片。")
    if(length>remaining)throw FeedbackProblem("附件合计不能超过 120 MB，请移除部分附件。")
}
internal suspend fun stageFeedback(input:InputStream,out:File,video:Boolean,remaining:Long){
    out.outputStream().use{stream->
        val buf=ByteArray(64*1024)
        var n=0L
        while(true){
            coroutineContext.ensureActive()
            val read=input.read(buf)
            if(read<0)break
            n+=read
            checkFeedbackSize(n,video,remaining)
            stream.write(buf,0,read)
        }
        if(n==0L)throw FeedbackProblem("文件是空的，请重新选择。")
    }
}
internal suspend fun prepareAttachment(context:Context,uri:Uri,folder:File,video:Boolean,remaining:Long):FeedbackAttachment{
    val resolver=context.contentResolver
    if(uri.scheme!="content")throw FeedbackProblem("请使用系统相册选择附件。")
    val size=runCatching{resolver.query(uri,arrayOf(OpenableColumns.SIZE),null,null,null)?.use{
        val column=it.getColumnIndex(OpenableColumns.SIZE)
        if(column>=0&&it.moveToFirst()&&!it.isNull(column))it.getLong(column)else null
    }}.getOrNull()
    if(size!=null)checkFeedbackSize(size,video,remaining)
    val raw=File.createTempFile("pick-",".tmp",folder)
    var result:FeedbackAttachment?=null
    try{
        resolver.openInputStream(uri)?.use{stageFeedback(it,raw,video,remaining)}
            ?:throw FeedbackProblem("无法打开这个附件，请重新选择。")
        result=if(video)prepareRecording(raw) else prepareImage(raw)
        checkFeedbackSize(result.bytes,video,remaining)
        return result
    }catch(e:Exception){result?.file?.delete();throw e}
    finally{if(result?.file!=raw)raw.delete()}
}

internal fun prepareImage(raw:File):FeedbackAttachment{
    val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeFile(raw.path,opts)
    if(opts.outWidth<=0||opts.outHeight<=0)throw FeedbackProblem("无法识别这张图片，请换用截图或照片。")
    var sample=1
    while(opts.outWidth/sample>4096||opts.outHeight/sample>4096||
        opts.outWidth.toLong()*opts.outHeight/sample/sample>8_000_000L)sample*=2
    val src=BitmapFactory.decodeFile(raw.path,BitmapFactory.Options().apply{inSampleSize=sample})
        ?:throw FeedbackProblem("图片读取失败。")
    val orientation=runCatching{ExifInterface(raw.path).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)}.getOrDefault(1)
    val transform=Matrix().apply{
        when(orientation){
            2->setScale(-1f,1f)
            3->setRotate(180f)
            4->setScale(1f,-1f)
            5->{setRotate(90f);postScale(-1f,1f)}
            6->setRotate(90f)
            7->{setRotate(-90f);postScale(-1f,1f)}
            8->setRotate(-90f)
        }
    }
    val bitmap=if(transform.isIdentity)src else Bitmap.createBitmap(src,0,0,src.width,src.height,transform,true)
    if(bitmap!==src)src.recycle()
    val out=File.createTempFile("image-",".tmp",raw.parentFile)
    try{
        val png=opts.outMimeType=="image/png"||bitmap.hasAlpha()
        val fmt=if(png)Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        out.outputStream().use{if(!bitmap.compress(fmt,94,it))throw FeedbackProblem("无法处理这张图片。")}
        checkFeedbackSize(out.length(),false,ATTACHMENT_BYTES)
        val scale=minOf(1f,384f/maxOf(bitmap.width,bitmap.height))
        val thumb=bitmap.scale(maxOf(1,(bitmap.width*scale).toInt()),maxOf(1,(bitmap.height*scale).toInt()))
        if(thumb!==bitmap)bitmap.recycle()
        return FeedbackAttachment(out,if(png)"image/png" else "image/jpeg",thumb,raw.length())
    }catch(e:Exception){out.delete();throw e}
}

// No encoder is involved. Keep the exact compressed audio/video packets and check both tracks again.
private suspend fun copyPackets(source:File,mux:MediaMuxer?):Map<String,String>{
    val extractor=MediaExtractor()
    try{
        extractor.setDataSource(source.path)
        val tracks=mutableMapOf<Int,Pair<String,Int>>()
        val hashes=mutableMapOf<String,MessageDigest>()
        for(i in 0 until extractor.trackCount){
            val fmt=extractor.getTrackFormat(i)
            val mime=fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            if(!mime.startsWith("video/")&&!mime.startsWith("audio/"))continue
            if(mime !in listOf("video/avc","video/hevc","audio/mp4a-latm")||mime in hashes)throw FeedbackProblem("请使用 H.264 或 HEVC 编码的 MP4 录屏。")
            if(mime.startsWith("video/")&&fmt.containsKey(MediaFormat.KEY_ROTATION))
                mux?.setOrientationHint(fmt.getInteger(MediaFormat.KEY_ROTATION))
            tracks[i]=mime to (mux?.addTrack(fmt)?:0)
            extractor.selectTrack(i);hashes[mime]=MessageDigest.getInstance("SHA-256")
        }
        if(hashes.keys.count{it.startsWith("video/")}!=1)throw FeedbackProblem("没有可用的视频轨道。")
        mux?.start()
        val buffer=ByteBuffer.allocateDirect(4*1024*1024)
        val info=MediaCodec.BufferInfo()
        var frames=0
        while(extractor.sampleTrackIndex>=0){
            coroutineContext.ensureActive()
            val (mime,index)=tracks.getValue(extractor.sampleTrackIndex)
            buffer.clear()
            val n=extractor.readSampleData(buffer,0)
            check(n>0&&n<=buffer.capacity()&&extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED==0)
            buffer.position(0);buffer.limit(n)
            hashes.getValue(mime).update(buffer.duplicate())
            if(mime.startsWith("video/"))frames++
            info.set(0,n,extractor.sampleTime,if(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC!=0)MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            mux?.writeSampleData(index,buffer,info)
            if(!extractor.advance())break
        }
        check(frames>0)
        mux?.stop()
        return hashes.mapValues{android.util.Base64.encodeToString(it.value.digest(),android.util.Base64.NO_WRAP)}
    }finally{extractor.release()}
}
internal suspend fun prepareRecording(raw:File):FeedbackAttachment{
    checkFeedbackSize(raw.length(),true,ATTACHMENT_BYTES)
    val info=MediaMetadataRetriever()
    val thumb:Bitmap?
    val ms:Long
    val located:Boolean
    try{
        info.setDataSource(raw.path)
        if(info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)!="video/mp4"||
           info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)!="yes")throw FeedbackProblem("请选择 MP4 格式的录屏。")
        ms=info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:0
        if(ms<=0)throw FeedbackProblem("无法识别视频时长，请重新选择。")
        located=!info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION).isNullOrEmpty()
        // API 26 has no bounded frame extraction, so use the built-in play icon on that version.
        thumb=if(Build.VERSION.SDK_INT>=27)runCatching{
            info.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,300,300)
        }.getOrNull()else null
    }finally{info.release()}
    val out=File.createTempFile("clip-",".mp4",raw.parentFile)
    var keep=false
    try{
        try{
            val mux=MediaMuxer(out.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val before=try{copyPackets(raw,mux)}finally{mux.release()}
            if(out.length() in 1 until raw.length()&&copyPackets(out,null)==before)keep=true
        }catch(e:CancellationException){throw e}
        catch(e:FeedbackProblem){throw e}
        catch(_:Exception){
            // Some device muxers reject otherwise valid recordings. Verify their packets before falling back.
            copyPackets(raw,null)
        }
        if(!keep&&located)throw FeedbackProblem("视频包含位置信息，请先移除位置再上传。")
        return FeedbackAttachment(if(keep)out else raw,"video/mp4",thumb,raw.length(),ms)
    }finally{if(!keep)out.delete()}
}
