package cn.gdmuayn.campus

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.*
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

// Explicit opt-in for a fresh test emulator. Reads only a boolean, never form values.
@RunWith(AndroidJUnit4::class)
class PublicLoginTest {
    private fun find(v:View):WebView? {
        if(v is WebView)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)find(v.getChildAt(i))?.let{return it}
        return null
    }
    @Test fun publicForm(){
        Assume.assumeTrue(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("publicLogin")=="yes")
        val ok=AtomicBoolean(false)
        ActivityScenario.launch(SchoolActivity::class.java).use { scenario->
            val deadline=System.currentTimeMillis()+35000
            while(!ok.get()&&System.currentTimeMillis()<deadline){
                scenario.onActivity { a->
                    find(a.window.decorView)?.takeIf { it.isShown }?.evaluateJavascript(
                      """location.origin==='https://authserver.gdmu.edu.cn' && document.readyState==='complete' && !!document.querySelector('input[type="password"],input[type="tel"]')"""
                    ){value->ok.set(value=="true")}
                }
                Thread.sleep(350)
            }
            Assert.assertTrue("Expected the school login form in the WebView",ok.get())
        }
    }
}
