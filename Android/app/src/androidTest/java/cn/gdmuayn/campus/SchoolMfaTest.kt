package cn.gdmuayn.campus

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A local, script-free layout fixture with no real account data, requests or form submission. */
@RunWith(AndroidJUnit4::class)
class SchoolMfaTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private lateinit var view:WebView
    private var inset by mutableIntStateOf(0)
    private val localChallenge="https://authserver.gdmu.edu.cn/authserver/layout-fixture"

    @SuppressLint("SetJavaScriptEnabled")
    private fun attach(legacy:Boolean=false) {
        ui.runOnIdle{
            view=if(legacy)WebView(ui.activity)else schoolWebView(ui.activity)
            view.settings.apply{
                blockNetworkLoads=true
                javaScriptEnabled=true
                domStorageEnabled=true
                useWideViewPort=true
                loadWithOverviewMode=false
            }
        }
        ui.setContent{
            Column(Modifier.fillMaxSize().safeDrawingPadding()){
                Spacer(Modifier.height((94+inset).dp))
                Box(Modifier.fillMaxWidth().weight(1f)){
                    AndroidView(factory={view},modifier=Modifier.fillMaxSize())
                }
            }
        }
        ui.waitUntil(5000){view.height>0}
    }
    private fun js(expression:String):String{
        val result=AtomicReference<String>()
        val finished=CountDownLatch(1)
        ui.runOnUiThread{view.evaluateJavascript(expression){value->result.set(value);finished.countDown()}}
        check(finished.await(5,TimeUnit.SECONDS)){"No response from synthetic layout"}
        return result.get()
    }
    private fun fixture(title:String="Multifactor Authorization",after:String="",origin:String="https://renderer.example.invalid/"){
        val html="""<!doctype html>
        <html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <style>
        *{margin:0;box-sizing:border-box}
        header{height:44px}
        .mobile-page-center-box{display:flex;flex-direction:column;justify-content:center;height:calc(100vh - 44px);overflow-y:hidden}
        .mobile-page-content-box{padding:16px;max-height:calc(100vh - 44px);overflow:auto}
        .mobile-page-white-box{min-height:calc(100vh - 112px);padding:12px}
        .trust-device-modal,.bind-guide-modal{position:absolute;top:0;left:0;width:100%;height:100vh;background:white;display:none}
        .trust-device-wrapper,.bind-guide-wrapper{height:100vh;display:flex;justify-content:center;align-items:center}
        button,input{display:block;height:40px;width:155px}
        #probe{position:fixed;height:100vh;visibility:hidden}
        $after
        </style></head><body class="common-mobile-img-bg">
        <header><h2>$title</h2></header>
        <div class="mobile-page-center-box"><div class="mobile-page-content-box">
        <div class="mobile-page-white-box"><div style="height:90px"></div>
        <input id="dynamicCode" disabled><button type="button" id="reAuthSubmitBtn">Test</button></div>
        </div></div>
        <div class="trust-device-modal"><div class="trust-device-wrapper"><div>
        <button type="button" id="first">Option A</button><button type="button" id="second">Option B</button>
        </div></div></div><div id="probe"></div></body></html>"""
        ui.runOnIdle{view.loadDataWithBaseURL(origin,html,"text/html","utf-8",null)}
        ui.waitUntil(9000){js("document.readyState==='complete'&&!!document.getElementById('probe')")=="true"}
    }
    private fun dimensions():JSONObject=JSONObject(js("""
        (function(){
            const q=s=>document.querySelector(s);
            const hit=s=>{const e=q(s),b=e.getBoundingClientRect();return b.width>0&&b.height>0&&e.contains(document.elementFromPoint(b.left+b.width/2,b.top+b.height/2))};
            return {web:innerHeight,vh:q('#probe').offsetHeight,box:q('.mobile-page-center-box').offsetHeight,
                entry:hit('#dynamicCode'),button:hit('#reAuthSubmitBtn'),a:hit('#first'),b:hit('#second')};
        })()
    """))
    private fun revealModal(){js("document.querySelector('.trust-device-modal').style.display='block';true")}
    private fun close(){
        ui.runOnIdle{
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
    }

    @Test fun mobileViewportAndFollowUpBothHaveHeight(){
        attach()
        try{
            fixture()
            val before=dimensions()
            android.util.Log.i("MfaLayoutTest","MATCH_PARENT synthetic="+before)
            assertTrue(before.getInt("web")>150)
            assertTrue(kotlin.math.abs(before.getInt("vh")-before.getInt("web"))<=2)
            assertTrue(before.getBoolean("entry")&&before.getBoolean("button"))
            revealModal()
            assertTrue(dimensions().let{it.getBoolean("a")&&it.getBoolean("b")})
            ui.runOnIdle{inset=130}
            ui.waitUntil(6000){dimensions().let{it.getInt("web")<before.getInt("web")-40&&
                kotlin.math.abs(it.getInt("web")-it.getInt("vh"))<=2&&it.getBoolean("a")&&it.getBoolean("b")}}
            ui.runOnIdle{inset=0}
            ui.waitUntil(6000){dimensions().getInt("vh")==before.getInt("vh")}
        }finally{close()}
    }

    @Test fun compareLegacyViewport(){
        attach(legacy=true)
        try{
            fixture()
            val old=dimensions()
            revealModal()
            val dialog=dimensions()
            android.util.Log.i("MfaLayoutTest","old synthetic="+old+" dialogVisible="+dialog.getBoolean("a"))
            // Newer WebViews may already have corrected the behavior.
            if(old.getInt("vh")==0){
                assertFalse(old.getBoolean("button"))
                assertFalse(dialog.getBoolean("a")&&dialog.getBoolean("b"))
            }
        }finally{close()}
    }

    @Test fun englishChallengeAndLateConfirmationRecoverInPlace(){
        attach()
        try{
            fixture(origin=localChallenge,after="""
                .mobile-page-center-box,.trust-device-modal,.trust-device-wrapper{height:0}
                .mobile-page-content-box{max-height:0}
            """)
            assertFalse(dimensions().getBoolean("button"))
            assertEquals("false",js(MFA_LAYOUT))
            assertTrue(dimensions().let{it.getBoolean("entry")&&it.getBoolean("button")})
            assertEquals("none",js("getComputedStyle(document.querySelector('.trust-device-modal')).display").trim('"'))
            revealModal()
            assertFalse(dimensions().getBoolean("a"))
            assertEquals("false",js(MFA_LAYOUT))
            assertTrue(dimensions().let{it.getBoolean("a")&&it.getBoolean("b")})
            val initial=dimensions().getInt("web")
            ui.runOnIdle{inset=145}
            ui.waitUntil(5000){dimensions().getInt("web")<initial-50}
            assertEquals("false",js(MFA_LAYOUT))
            assertEquals("true",js("document.querySelector('.trust-device-modal').offsetHeight===innerHeight"))
            assertTrue(dimensions().let{it.getBoolean("a")&&it.getBoolean("b")})
        }finally{close()}
    }

    @Test fun healthyChallengeHasNoInlineOverrides(){
        attach()
        try{
            fixture("多因子验证",origin=localChallenge)
            assertEquals("false",js(MFA_LAYOUT))
            revealModal()
            assertEquals("false",js(MFA_LAYOUT))
            assertEquals("false",js("!!document.querySelector('[data-campus-height]')"))
            assertTrue(dimensions().getBoolean("b"))
        }finally{close()}
    }

    @Test fun otherOriginCannotEnterLayoutFallback(){
        attach()
        try{
            fixture(after=".mobile-page-center-box{height:0}")
            assertEquals("false",js(MFA_LAYOUT))
            assertEquals(0,dimensions().getInt("box"))
            assertEquals("false",js("!!document.querySelector('[data-campus-height]')"))
        }finally{close()}
    }

    @Test fun recognizesBilingualEmptyStateWithoutReadingFormValues(){
        attach()
        try{
            fixture(origin=localChallenge)
            js("document.querySelector('.mobile-page-center-box').remove();true")
            for(title in listOf("Multifactor Authorization","多因子验证","多因素认证","双因素认证")){
                js("document.querySelector('h2').textContent='$title';true")
                assertEquals("true",js(MFA_LAYOUT))
            }
            js("document.querySelector('h2').textContent='Sign in';true")
            assertEquals("false",js(MFA_LAYOUT))
        }finally{close()}
    }
}
