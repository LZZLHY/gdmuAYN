package cn.gdmuayn.campus

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import kotlin.coroutines.resume

/** Dedicated clean emulator only. Test phases run under separate instrumentation processes. */
@RunWith(AndroidJUnit4::class)
class SessionDeviceTest {
    @Test fun syntheticSession(){
        val step=InstrumentationRegistry.getArguments().getString("syntheticPhase")
        Assume.assumeTrue(step=="save"||step=="resume")
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CampusApplication
        runBlocking { withContext(Dispatchers.Main) {
            val web=WebView(app)
            val store=app.account
            val manager=CookieManager.getInstance()
            val url="https://jw.gdmu.edu.cn/xtgl/index_initMenu.html"
            val sample="gdmu_qa_ephemeral=synthetic"
            if(step=="save"){
                store.clear()
                assertFalse(store.saved.value)
                suspendCancellableCoroutine { c->manager.setCookie(url,"$sample; Path=/; Secure; HttpOnly; SameSite=Lax"){ c.resume(Unit) } }
                store.remember()
                assertTrue(store.saved.value)
                assertTrue(java.io.File(app.noBackupFilesDir,"school-session.v1").isFile)
                suspendCancellableCoroutine { c->manager.removeSessionCookies {c.resume(Unit)} }
                assertFalse(manager.getCookie(url).orEmpty().contains(sample))
            }else{
                assertTrue(store.saved.value)
                store.prepare()
                assertTrue("Expected test session to be restored",manager.getCookie(url).orEmpty().contains(sample))
                store.clear()
                assertFalse(store.saved.value)
                assertFalse(manager.getCookie(url).orEmpty().contains(sample))
                assertFalse(java.io.File(app.noBackupFilesDir,"school-session.v1").exists())
            }
            web.destroy()
        } }
    }
    @Test fun respectServerExpiry(){
        assertTrue(SchoolAccount.isSession("example=value; HttpOnly; Path=/; Secure"))
        assertFalse(SchoolAccount.isSession("example=value; Max-Age=100"))
        assertFalse(SchoolAccount.isSession("example=value; expires=Wed, 1 Jan 2025 10:00:00 GMT"))
        assertFalse(SchoolAccount.isSession("example=value; Partitioned; Secure"))
    }
}
