package cn.gdmuayn.campus

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume

/** WebView manages persistent cookies. Only retain session-only cookies of this app's
 * own school sites. No password, MFA input, QR content or page data is read here. */
class SchoolAccount(context:Context) {
    private val schoolClasses by lazy { (context.applicationContext as CampusApplication).classes }
    private val file=AtomicFile(File(context.noBackupFilesDir,"school-session.v1"))
    private val prefs=context.getSharedPreferences("school",Context.MODE_PRIVATE)
    private val mutex=Mutex()
    private val _saved=MutableStateFlow(prefs.getBoolean("connected",false))
    val saved=_saved.asStateFlow()
    private var restored=false
    private val urls=listOf("https://jw.gdmu.edu.cn/xtgl/index_initMenu.html",
        "https://jw.gdmu.edu.cn/cjcx/","https://jw.gdmu.edu.cn/kbcx/","https://authserver.gdmu.edu.cn/authserver/login")
    private val alias="gdmu.web.session.v1"
    private fun key():SecretKey{
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun write(text:String){
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val data=cipher.iv+cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        val out=file.startWrite()
        try{ out.write(data);file.finishWrite(out) } catch(e:Exception){file.failWrite(out);throw e}
    }
    private fun read():JSONArray {
        val b=file.readFully()
        require(b.size in 29..262144)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,b,0,12))
        return JSONArray(String(c.doFinal(b,12,b.size-12),Charsets.UTF_8))
    }

    suspend fun prepare()=mutex.withLock {
        if(restored)return@withLock
        if(prefs.getBoolean("clearing",false)) clearLocked()
        if(_saved.value&&file.baseFile.exists()){
            val session=withContext(Dispatchers.IO){runCatching{read()}.getOrElse{file.delete();JSONArray()}}
            val manager=CookieManager.getInstance()
            for(i in 0 until session.length()){
                val pair=session.getJSONArray(i)
                val url=pair.getString(0)
                val value=pair.getString(1)
                if(url !in urls||!isSession(value))continue
                val name=value.substringBefore('=')
                val already=manager.getCookie(url).orEmpty().split(';').any{it.trim().substringBefore('=')==name}
                if(!already)suspendCancellableCoroutine { c-> manager.setCookie(url,value){ if(c.isActive)c.resume(Unit) } }
            }
        }
        restored=true
    }
    suspend fun remember()=mutex.withLock {
        if(prefs.getBoolean("clearing",false))return@withLock
        val cookies=CookieManager.getInstance()
        val session=JSONArray()
        if(WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)){
            val unique=mutableSetOf<String>()
            for(url in urls){
                for(line in CookieManagerCompat.getCookieInfo(cookies,url)){
                    if(!isSession(line))continue
                    if(unique.add(url.substringAfter("://").substringBefore('/')+" "+line))
                        session.put(JSONArray().put(url).put(line))
                }
            }
        }
        withContext(Dispatchers.IO){
            cookies.flush()
            runCatching { if(session.length()==0)file.delete() else write(session.toString()) }.onFailure {file.delete()}
            prefs.edit().putBoolean("connected",true).commit()
        }
        _saved.value=true
    }
    suspend fun clear()=withContext(NonCancellable+Dispatchers.Main.immediate){mutex.withLock { clearLocked() }}
    /** The school has opened a new sign-in form. Drop the previous account's cache
     * without deleting the in-progress authentication challenge in this WebView. */
    suspend fun beginSignIn()=mutex.withLock {
        if(!_saved.value)return@withLock
        _saved.value=false
        schoolClasses.clear()
        withContext(NonCancellable+Dispatchers.IO){
            file.delete()
            prefs.edit().putBoolean("connected",false).commit()
        }
    }
    private suspend fun clearLocked(){
        _saved.value=false
        schoolClasses.clear()
        withContext(Dispatchers.IO){
            prefs.edit().putBoolean("clearing",true).putBoolean("connected",false).commit()
            file.delete()
            runCatching {KeyStore.getInstance("AndroidKeyStore").apply {load(null)}.deleteEntry(alias)}
        }
        WebStorage.getInstance().deleteAllData()
        val manager=CookieManager.getInstance()
        suspendCancellableCoroutine { c->manager.removeAllCookies { if(c.isActive)c.resume(Unit) } }
        withContext(Dispatchers.IO){ manager.flush();prefs.edit().remove("clearing").commit() }
        restored=true
    }

    companion object {
        fun isSession(line:String):Boolean {
            if(line.length>8192||line.contains('\r')||line.contains('\n')||!line.substringBefore(';').contains('='))return false
            val attrs=line.split(';').drop(1).map{it.trim().substringBefore('=').lowercase()}
            return "expires" !in attrs && "max-age" !in attrs && "partitioned" !in attrs
        }
    }
}
