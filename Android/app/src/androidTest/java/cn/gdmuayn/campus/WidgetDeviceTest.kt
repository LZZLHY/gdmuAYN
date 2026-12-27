package cn.gdmuayn.campus

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import android.widget.ViewFlipper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

private val widgetArgs get()=InstrumentationRegistry.getArguments()
private val widgetApp get()=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampusApplication

@RunWith(AndroidJUnit4::class)
class WidgetDeviceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    @Test fun pickerSelectsBothKindsAndEverySize(){
        ui.onNodeWithText("我的").performClick()
        ui.onNodeWithText("添加桌面小组件").performScrollTo().performClick()
        ui.onNodeWithText("小鹭在桌面").assertExists()
        for(kind in CardKind.entries){
            ui.onNodeWithText(kind.title).performClick()
            for(size in CardSize.entries){
                ui.onNodeWithText(size.title).performScrollTo().performClick()
                ui.onNodeWithText(size.title).assertIsSelected()
            }
        }
        ui.onNodeWithText("点小鹭，看余量变化  ›").performClick()
        ui.onNodeWithText("点小鹭，回到余量  ›").assertExists()
        ui.onNodeWithText("添加到桌面").performScrollTo().assertIsEnabled()
        ui.onNodeWithContentDescription("返回").performScrollTo().performClick()
        ui.onNodeWithText("我的口袋").assertExists()
    }

    @Test fun resizeAndAccessibility(){
        val app=widgetApp
        val d=app.resources.displayMetrics.density
        val manager=AppWidgetManager.getInstance(app)
        val providers=manager.installedProviders.map{it.provider}.toSet()
        for(kind in CardKind.entries)for(size in CardSize.entries){
            assertTrue(widgetComponent(app,kind,size) in providers)
        }
        ui.runOnIdle{
            for(kind in CardKind.entries)for(size in CardSize.entries){
                val b=CardBounds(size.width,size.height,d)
                val card=if(kind==CardKind.Classes)WidgetCards.schedule(app,b,WidgetExamples.classes)
                    else WidgetCards.meters(app,b,WidgetExamples.meters)
                val view=card.apply(ui.activity,FrameLayout(ui.activity))
                val width=(size.width*d).roundToInt()
                val height=(size.height*d).roundToInt()
                view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                view.layout(0,0,width,height)
                val bird=view.findViewById<ViewFlipper>(R.id.wc_bird)
                assertTrue(bird.width>0&&bird.height>0&&bird.childCount==2)
                assertTrue(bird.contentDescription.contains("小鹭"))
                assertTrue(view.contentDescription.contains(if(kind==CardKind.Classes)"生理学实验" else "36.8"))
                if(widgetArgs.getString("widgetCapture")=="yes"){
                    val image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(image))
                    File(app.cacheDir,"preview-"+kind.name+"-"+size.name+".png").outputStream().use{
                        check(image.compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                    image.recycle()
                }
            }
        }
    }
}

/** Explicit local-only fixture. No account, network or payment data is required. */
@RunWith(AndroidJUnit4::class)
class WidgetSampleTest {
    @Test fun desk(){
        val phase=widgetArgs.getString("widgetSample")
        Assume.assumeTrue(phase in listOf("show","clear")&&Build.MODEL.contains("sdk_gphone"))
        check(BuildConfig.CAMPUS_API=="http://127.0.0.1:18781")
        val app=widgetApp
        val fake="00000000-0000-4000-8000-000000000054"
        val fixture=RoomBinding(fake,"示例校区 · 测试楼 · 000 · 水电")
        val prefs=app.getSharedPreferences("dorm_utilities",Context.MODE_PRIVATE)
        val privacy=app.getSharedPreferences("settings",Context.MODE_PRIVATE)
        val previous=app.getSharedPreferences("widget_sample",Context.MODE_PRIVATE)
        val sampleNote="widget-qa-only"
        runBlocking{
            val records=app.dao().schedule().first()
            check(!app.account.saved.value&&app.classes.cached.value==null&&app.exams.items.value.isEmpty())
            check(UtilityStore.binding(app)==null||UtilityStore.binding(app)==fixture)
            val fixtureRows=records.filter{it.id in 980001L..980003L}
            check(fixtureRows.all{it.note==sampleNote})
            check(records.filterNot{it in fixtureRows}.none{m->
                (0 until m.count).any{i->m.date+i*m.interval*7L>=now().toLocalDate().toEpochDay()}
            }){"Other scheduled items must not appear in the synthetic preview"}
            if(phase=="show"){
                if(!previous.contains("original")){
                    check(previous.edit().putBoolean("original",privacy.getBoolean("hidePlace",false))
                        .putBoolean("hadValue",privacy.contains("hidePlace")).commit())
                }
                check(privacy.edit().putBoolean("hidePlace",false).commit())
                val tomorrow=now().toLocalDate().plusDays(1).toEpochDay()
                val examples=listOf(Lesson(980001,"仪器分析（Ⅱ）","A3-5","课程",tomorrow,1170,1270,0,1,sampleNote),
                    Lesson(980002,"医学统计学","B302","课程",tomorrow+1,480,570,0,1,sampleNote),
                    Lesson(980003,"生理学实验","实验楼 305","实验",tomorrow+1,870,960,0,1,sampleNote))
                for(row in examples)app.dao().save(row)
                val timestamp=now().toEpochSecond()
                val history=JSONArray()
                for(i in 0..23){
                    history.put(JSONObject().put("at",timestamp-1800L*i)
                        .put("power",((368+i*4+if(i%2==1)2 else 0).toBigDecimal().movePointLeft(1)).toPlainString())
                        .put("water",(524+i*8).toBigDecimal().movePointLeft(2).toPlainString()))
                }
                val data=JSONObject().put("label",fixture.label).put("project","水电")
                    .put("serverTime",timestamp).put("history",history).toString()
                check(prefs.edit().putString("key",fake).putString("label",fixture.label).putString("cache",data).commit())
            }else{
                for(row in fixtureRows)app.dao().remove(row)
                if(UtilityStore.binding(app)==fixture)UtilityStore.select(app,null)
                if(previous.contains("original")){
                    val restore=privacy.edit()
                    if(previous.getBoolean("hadValue",false))restore.putBoolean("hidePlace",previous.getBoolean("original",false))
                    else restore.remove("hidePlace")
                    check(restore.commit())
                    check(previous.edit().clear().commit())
                }
            }
            CampusWidgets.updateClasses(app)
            CampusWidgets.updateMeters(app)
        }
    }
}
