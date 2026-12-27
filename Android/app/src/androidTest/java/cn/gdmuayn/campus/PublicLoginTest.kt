package cn.gdmuayn.campus

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Log

// Explicit opt-in for a fresh test emulator. Reads only a boolean, never form values.
@RunWith(AndroidJUnit4::class)
class PublicLoginTest {
    @get:Rule val ui=createEmptyComposeRule()
    private fun find(v:View):WebView? {
        if(v is WebView)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)find(v.getChildAt(i))?.let{return it}
        return null
    }
    @Test fun publicForm(){
        Assume.assumeTrue(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("publicLogin")=="yes")
        ActivityScenario.launch(SchoolActivity::class.java).use { scenario->
            fun checkMode(mobile:Boolean){
                val ok=AtomicBoolean(false)
                var nextProbe=0L
                ui.waitUntil(40000){
                    if(ok.get())return@waitUntil true
                    val time=android.os.SystemClock.elapsedRealtime()
                    if(time<nextProbe)return@waitUntil false
                    nextProbe=time+350
                    scenario.onActivity { a->
                        val web=find(a.window.decorView)?.takeIf { it.isShown }?:return@onActivity
                        Assert.assertEquals(ViewGroup.LayoutParams.MATCH_PARENT,web.layoutParams.height)
                        Assert.assertEquals(ViewGroup.LayoutParams.MATCH_PARENT,web.layoutParams.width)
                        web.evaluateJavascript("""
                            (() => {
                                if (location.origin!=='https://authserver.gdmu.edu.cn' || document.readyState!=='complete'
                                    || navigator.userAgent.includes('Mobile')!==$mobile
                                    || !document.querySelector('input[type="password"],input[type="tel"]')) return false;
                                const probe=document.createElement('div');
                                probe.style.cssText='position:fixed;visibility:hidden;pointer-events:none;height:100vh;width:1px;inset:0 auto auto 0';
                                document.body.appendChild(probe);
                                const usable=probe.offsetHeight>100 && innerHeight>100;
                                probe.remove();
                                return usable;
                            })()
                        """){value->if(value=="true")ok.set(true)}
                    }
                    ok.get()
                }
                Assert.assertTrue("Expected the school login form and a nonzero viewport, mobile=$mobile",ok.get())
                Log.i("MfaLayoutTest","school public form viewport valid mobile=$mobile")
            }
            checkMode(false)
            ui.onNodeWithText("手机版").performClick()
            checkMode(true)
            ui.onNodeWithText("微信扫码 / 电脑版").performClick()
            checkMode(false)
        }
    }
}
