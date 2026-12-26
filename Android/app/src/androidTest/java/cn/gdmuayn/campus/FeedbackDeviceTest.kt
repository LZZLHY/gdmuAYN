package cn.gdmuayn.campus

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class FeedbackDeviceTest{
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun open(){
        ui.onNodeWithText("我的").performClick()
        ui.onNodeWithText("意见反馈").performScrollTo().performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("发送反馈").fetchSemanticsNodes().isNotEmpty()}
    }
    @Test fun emptyAndDiscard(){
        open()
        ui.onNodeWithText("发送反馈").assertIsNotEnabled()
        ui.onNodeWithText("功能建议").performClick()
        ui.onNodeWithContentDescription("反馈内容").performTextInput("希望能调整日期")
        ui.onNodeWithText("发送反馈").assertIsEnabled()
        ui.onNodeWithContentDescription("关闭反馈").performClick()
        ui.onNodeWithText("继续编辑").performClick()
        ui.onNodeWithContentDescription("反馈内容").assertTextContains("希望能调整日期")
        ui.onNodeWithContentDescription("关闭反馈").performClick()
        ui.onNodeWithText("放弃反馈").performClick()
        ui.onNodeWithText("意见反馈").assertExists()
    }
    @Test fun strictLimits(){
        checkFeedbackSize(100_000_000L,true,120_000_000L)
        assertThrows(FeedbackProblem::class.java){checkFeedbackSize(100_000_001L,true,120_000_000L)}
        assertThrows(FeedbackProblem::class.java){checkFeedbackSize(12_000_001L,false,120_000_000L)}
        assertThrows(FeedbackProblem::class.java){checkFeedbackSize(3L,true,2L)}
        val temp=File.createTempFile("feedback-test-",".tmp",ui.activity.cacheDir)
        try{
            assertThrows(FeedbackProblem::class.java){runBlocking{stageFeedback(ByteArrayInputStream(ByteArray(15)),temp,true,14)}}
            assertEquals(0L,temp.length())
        }finally{temp.delete()}
    }
    @Test fun realUploadToIsolatedService(){
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("feedbackDevice")=="yes")
        check(BuildConfig.CAMPUS_API=="http://127.0.0.1:18781")
        val inst=InstrumentationRegistry.getInstrumentation()
        val context=inst.targetContext
        val resolver=context.contentResolver
        val inserted=mutableListOf<Uri>()
        fun newFile(video:Boolean):Uri{
            val store=if(video)MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val uri=checkNotNull(resolver.insert(store,ContentValues().apply{
                put(MediaStore.MediaColumns.DISPLAY_NAME,"GdmuSample-"+System.nanoTime()+if(video)".mp4" else ".png")
                put(MediaStore.MediaColumns.MIME_TYPE,if(video)"video/mp4" else "image/png")
            }))
            inserted+=uri
            resolver.openOutputStream(uri)!!.use{out->
                if(video)ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("cat /data/local/tmp/gdmu-feedback-sample.mp4")).use{it.copyTo(out)}
                else{
                    val bmp=Bitmap.createBitmap(420,660,Bitmap.Config.ARGB_8888)
                    val canvas=android.graphics.Canvas(bmp)
                    canvas.drawColor(Color.rgb(242,244,255))
                    val paint=android.graphics.Paint().apply{color=Color.rgb(36,39,67);textSize=36f;isAntiAlias=true}
                    canvas.drawText("小组件预览",32f,70f,paint)
                    paint.color=Color.rgb(255,227,116);canvas.drawRoundRect(32f,104f,388f,278f,28f,28f,paint)
                    paint.color=Color.rgb(36,39,67);canvas.drawText("08:00   生理学",60f,174f,paint)
                    paint.textSize=26f;canvas.drawText("周三 · 第 1–2 节",60f,225f,paint)
                    check(bmp.compress(Bitmap.CompressFormat.PNG,100,out))
                }
            }
            return uri
        }
        try{
            open()
            ui.onNodeWithText("功能建议").performClick()
            ui.onNodeWithContentDescription("反馈内容").performTextInput("希望桌面小组件能同时显示下一节课和明天的第一节课，早上出门前就能看到了。")
            ui.runOnIdle{ui.activity.currentFocus?.clearFocus()}
            val vm=ui.runOnIdle{ViewModelProvider(ui.activity)[FeedbackModel::class.java]}
            for(video in listOf(false,true)){
                val uri=newFile(video)
                ui.runOnIdle{vm.pick(listOf(uri),video)}
                ui.waitUntil(20000){!vm.busy}
                check(vm.problem.isBlank()){vm.problem}
            }
            check(vm.files.size==2)
            val video=vm.files[1]
            check(video.video&&video.bytes<video.sourceBytes&&video.duration>0)
            android.util.Log.i("FeedbackQA","packetMatch=true videoBefore="+video.sourceBytes+" videoAfter="+video.bytes)
            ui.onNodeWithContentDescription("移除视频").performScrollTo()
            Thread.sleep(2300)
            ui.onNodeWithText("发送反馈").performClick()
            ui.waitUntil(30000){vm.ticket.isNotBlank()||vm.problem.isNotEmpty()}
            check(vm.problem.isBlank()){vm.problem}
            check(vm.files.isEmpty()&&!video.file.exists())
            ui.onNodeWithText("小鹭收到啦！").assertExists()
            ui.onNodeWithText("完成").performClick()
        }finally{inserted.forEach{resolver.delete(it,null,null)}}
    }
}
