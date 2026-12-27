package cn.gdmuayn.campus

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.webkit.*
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.gdmuayn.core.*
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.jsoup.Jsoup

private const val AUTH="authserver.gdmu.edu.cn"
private const val JW="jw.gdmu.edu.cn"
private const val JW_ORIGIN="https://jw.gdmu.edu.cn"
private const val LOGIN="https://authserver.gdmu.edu.cn/authserver/login?service=https%3A%2F%2Fjw.gdmu.edu.cn%2Fsso%2Fjziotlogin"
private val qrHosts=setOf("res.wx.qq.com","lp.open.weixin.qq.com","long.open.weixin.qq.com")
private fun Uri.trustedHost():String? {
    val name=host?:return null
    if(scheme!="https"||port !in setOf(-1,443)||encodedAuthority !in setOf(name,"$name:443")) return null
    return name
}
private fun allowed(uri:Uri, main:Boolean, auth:Boolean):Boolean {
    val host=uri.trustedHost()
    if(host==JW||host==AUTH)return true
    if(main)return false
    return uri.scheme in setOf("data","blob")||uri.toString()=="about:blank"||
        auth && (host?.endsWith(".gdmu.edu.cn")==true || host in qrHosts ||
            (host=="open.weixin.qq.com"&&uri.path?.startsWith("/connect/")==true))
}

fun readHtmlParts(text:String):List<Component>{
    val doc=Jsoup.parse(text)
    val table=doc.selectFirst("table#subtab")?:doc.select("table").firstOrNull{
        it.text().contains("分项") && (it.text().contains("占比")||it.text().contains("比例"))
    }?:return emptyList()
    var name=0;var rate=1;var value=2
    return buildList {
        for(row in table.select("tr")){
            val cells=row.select("th,td").map{it.text().trim()}
            val label=cells.indexOfFirst { it in listOf("成绩分项","成绩项目","分项名称","项目名称","项目","分项") }
            if(label>=0){
                name=label
                rate=cells.indexOfFirst { s -> listOf("占比","权重","比例").any { it in s } }
                value=cells.indexOfFirst { it in listOf("成绩","分数","得分","分项成绩","分项分数") }
                continue
            }
            val one=cells.size==2 && value==2
            val percent=one && cells[1].contains(Regex("[%％]"))
            val points=if(one&&!percent)cells[1] else cells.getOrNull(value).orEmpty()
            val weight=if(one&&!percent)"" else cells.getOrNull(rate).orEmpty()
            part(cells.getOrNull(name).orEmpty(),points,weight)?.let { add(it) }
        }
    }
}

enum class SchoolPage { LOADING, FORM, GRADES, PORTAL, FAILED, UNSUPPORTED }

/** Only this Activity owns the WebView. No login form access, cookie export or generic JS bridge. */
class SchoolSession(private val view:WebView,private val portal:Boolean,private val scope:CoroutineScope,
                    private val evaluation:Boolean=false,private val show:(SchoolPage)->Unit){
    private val account=(view.context.applicationContext as CampusApplication).account
    private val classes=(view.context.applicationContext as CampusApplication).classes
    private val exams=(view.context.applicationContext as CampusApplication).exams
    private val requests=Mutex()
    private var syncStarted=false
    private var triedExisting=false
    @Volatile private var atAuth=true
    private var alive=true
    private var failedNavigation=-1
    private var navigation=0
    internal var failure=AccessIssue.OTHER
        private set
    internal var queryFailure:AccessIssue?=null
        private set
    private var retryMenu=false
    private val mobileAgent=view.settings.userAgentString
    private val desktopAgent=mobileAgent
        .replace(Regex("[(]Linux; Android[^)]*[)]"),"(X11; Linux x86_64)")
        .replace(" Mobile "," ").replace("Version/4.0 ","")
    private fun diagnostic(event:String,uri:Uri) {
        if(!BuildConfig.DEBUG || !atAuth)return
        val host=uri.host?.takeIf{it.matches(Regex("[a-zA-Z0-9.-]{1,80}"))}?: "local"
        // No paths, form fields, query strings, identifiers, response bodies or cookies.
        android.util.Log.i("CampusAuth",event+" origin="+host)
    }
    private var request:Pair<String,CompletableDeferred<Pair<Int,String>>>?=null
    private var failedTlsRequest:String?=null
    private var mainDocument:String?=null
    private var evaluationPage=false
    val readingSchoolForm get()=evaluation&&evaluationPage
    fun showSchoolForm(){
        if(!evaluation||!alive||Uri.parse(view.url.orEmpty()).trustedHost()!=JW)return
        evaluationPage=true
        abort()
        show(SchoolPage.LOADING)
        view.loadUrl(JW_ORIGIN+EvaluationRead.INDEX)
    }
    fun returnToEvaluations(){
        if(!evaluation||!alive)return
        evaluationPage=false
        abort();view.stopLoading()
        show(SchoolPage.LOADING)
        view.loadUrl("$JW_ORIGIN/xtgl/index_initMenu.html")
    }
    private val timer=Runnable{
        if(alive && failedNavigation!=navigation) {
            failPage(accessIssue(linkState(view.context),webError=WebViewClient.ERROR_TIMEOUT))
            view.stopLoading()
        }
    }
    private fun failPage(issue:AccessIssue){
        if(!alive)return
        failedNavigation=++navigation
        view.removeCallbacks(timer)
        retryMenu=!atAuth && issue!=AccessIssue.AUTH
        failure=issue
        abort(Reason.NETWORK)
        show(SchoolPage.FAILED)
    }
    /** Re-enter a known safe page. Never reload a form submission or SSO callback. */
    fun retryConnection(){
        if(!alive)return
        if(!retryMenu){login();return}
        abort();navigation++;view.stopLoading();view.removeCallbacks(timer)
        evaluationPage=false
        triedExisting=true
        show(SchoolPage.LOADING)
        view.loadUrl("$JW_ORIGIN/xtgl/index_initMenu.html")
    }
    private val supported=WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    private fun abort(reason:Reason=Reason.SIGN_IN){
        request?.second?.completeExceptionally(GradeIssue(reason))
        request=null
    }
    private fun activeDocument(r:WebResourceRequest):Boolean =
        alive && r.isForMainFrame && failedNavigation!=navigation &&
            r.url.trustedHost() in setOf(AUTH,JW) &&
            (mainDocument==r.url.toString()||view.url==r.url.toString())
    @SuppressLint("SetJavaScriptEnabled")
    fun start(){
        if(!supported&&!portal){show(SchoolPage.UNSUPPORTED);return}
        view.settings.apply {
            userAgentString=desktopAgent
            javaScriptEnabled=true
            domStorageEnabled=true
            allowFileAccess=false
            allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode=WebSettings.LOAD_NO_CACHE
            builtInZoomControls=true
            displayZoomControls=false
            useWideViewPort=true
            textZoom=100
            loadWithOverviewMode=true
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically=false
        }
        view.importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.webChromeClient=object:WebChromeClient(){
            override fun onConsoleMessage(message:ConsoleMessage):Boolean {
                if(BuildConfig.DEBUG && atAuth && message.messageLevel()==ConsoleMessage.MessageLevel.ERROR)
                    android.util.Log.i("CampusAuth","browser_script_error")
                return true
            }
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view,false)
        if(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) WebViewCompat.addWebMessageListener(view,"CampusGradeResult",setOf(JW_ORIGIN)){v,msg,origin,main,_->
            val pending=request ?:return@addWebMessageListener
            if(!alive || !main || origin.trustedHost()!=JW || Uri.parse(v.url.orEmpty()).trustedHost()!=JW)return@addWebMessageListener
            val obj=runCatching { JSONObject(msg.data?.takeIf {it.length<=8_000_000}?:return@addWebMessageListener) }.getOrNull()?:return@addWebMessageListener
            if(obj.optString("nonce")==pending.first)pending.second.complete(obj.optInt("status") to obj.optString("body"))
        }
        view.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean {
                val stop=!allowed(r.url,r.isForMainFrame,atAuth)
                if(stop)diagnostic(if(r.isForMainFrame)"navigation_block" else "frame_block",r.url)
                return stop
            }
            override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? {
                if(allowed(r.url,r.isForMainFrame,atAuth))return null
                diagnostic("resource_block",r.url)
                return WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
            }
            override fun onPageStarted(v:WebView,url:String,icon:Bitmap?){
                if(!alive)return
                abort();navigation++
                val uri=Uri.parse(url)
                if(!allowed(uri,true,atAuth)){failPage(AccessIssue.OTHER);v.stopLoading();return}
                mainDocument=url
                atAuth=uri.trustedHost()==AUTH
                show(if(atAuth)SchoolPage.FORM else SchoolPage.LOADING)
                v.removeCallbacks(timer);v.postDelayed(timer,40000L)
            }
            override fun onPageFinished(v:WebView,url:String){
                if(!alive||url!=v.url||failedNavigation==navigation)return
                val uri=Uri.parse(url)
                val nav=navigation
                v.removeCallbacks(timer)
                when(uri.trustedHost()){
                    AUTH->{
                        if(account.saved.value) {
                            v.evaluateJavascript("location.origin==='https://authserver.gdmu.edu.cn' && !!document.querySelector('input[type=password], #iframe, #phoneFromId')"){ result->
                                if(result=="true" && alive && navigation==nav && v.url==url) {
                                    syncStarted=false
                                    scope.launch { account.beginSignIn() }
                                }
                            }
                        }
                        show(SchoolPage.FORM)
                    }
                    JW->v.postDelayed({
                        if(alive&&navigation==nav&&v.url==url){
                            if(uri.path.orEmpty().startsWith("/xtgl/login")){
                                if(triedExisting)login() else failPage(AccessIssue.AUTH)
                            }else if(evaluation){
                                show(if(evaluationPage)SchoolPage.PORTAL else SchoolPage.GRADES)
                            }else if(portal){
                                if(!syncStarted)connected()
                                show(SchoolPage.PORTAL)
                            }else show(SchoolPage.GRADES)
                        }
                    },300L)
                }
            }
            override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){
                diagnostic("web_error_"+e.errorCode,r.url)
                if(activeDocument(r)){
                    failPage(accessIssue(linkState(v.context),webError=e.errorCode))
                }else if(!r.isForMainFrame&&e.errorCode==WebViewClient.ERROR_FAILED_SSL_HANDSHAKE&&r.url.trustedHost()==JW){
                    failedTlsRequest=request?.first
                }
            }
            override fun onReceivedHttpError(v:WebView,r:WebResourceRequest,response:WebResourceResponse){
                diagnostic("http_"+response.statusCode,r.url)
                if(activeDocument(r)&&response.statusCode>=400){
                    failPage(accessIssue(LinkState.UNCERTAIN,http=response.statusCode))
                }
            }
            override fun onReceivedSslError(v:WebView,handler:SslErrorHandler,error:android.net.http.SslError){
                handler.cancel()
                diagnostic("tls_error",error.url.toUri())
                if(alive&&(error.url==mainDocument||error.url==v.url))failPage(AccessIssue.TLS)
                else if(alive&&error.url.toUri().trustedHost()==JW)failedTlsRequest=request?.first
            }
        }
        scope.launch {
            account.prepare()
            if(!alive)return@launch
            triedExisting=account.saved.value
            if(triedExisting)view.loadUrl("$JW_ORIGIN/xtgl/index_initMenu.html") else login()
        }
    }
    /** Drop stale callbacks after a mode switch, redirect, teardown or navigation failure. */
    internal fun checkMobileLayout(result:(Boolean)->Unit){
        if(!alive||!atAuth||failedNavigation==navigation||!view.isShown||view.height==0)return
        val current=view.url?:return
        if(current.toUri().trustedHost()!=AUTH)return
        val nav=navigation
        view.evaluateJavascript(MFA_LAYOUT){value->
            if(alive&&atAuth&&nav==navigation&&view.url==current)result(value=="true")
        }
    }
    fun changeMode(desktop:Boolean) {
        if(!alive)return
        view.stopLoading()
        val nativeMobile=mobileAgent.replace("; wv)",")").replace("Version/4.0 ","")
        view.settings.userAgentString=if(desktop)desktopAgent else nativeMobile
        view.settings.loadWithOverviewMode=desktop
        login()
    }
    fun login(){
        if(!alive)return
        abort();navigation++;view.stopLoading();view.removeCallbacks(timer)
        triedExisting=false
        show(SchoolPage.LOADING)
        atAuth=true;view.loadUrl(LOGIN)
    }
    fun connected(){
        scope.launch {
            account.remember()
            if(!alive||syncStarted||!supported)return@launch
            syncStarted=true
            try{
                val term=currentTerm()
                val schedule=classes.fetch(term,::post)
                if(alive&&schedule.startsWith("已同步"))exams.refresh(term,::post)
            }catch(_:GradeIssue){ /* A failed schedule must not discard a successful transcript. */ }
        }
    }
    suspend fun sync(term:Term):String {
        syncStarted=true
        val result=classes.fetch(term,::post)
        if(queryFailure==null)account.remember()
        return result
    }
    suspend fun exams(term:Term):String {
        syncStarted=true
        val result=exams.refresh(term,::post)
        if(result.contains("已同步"))account.remember()
        return result
    }
    fun expired(){
        if(!alive)return
        scope.launch {
            account.clear()
            if(alive) login()
        }
    }
    suspend fun post(source:Source,params:Map<String,String>):String {
        if(evaluation||portal&&source !in setOf(Source.TIMETABLE,Source.BELLS,Source.TERM_CALENDAR,Source.EXAM_LIST))throw GradeIssue(Reason.PERMISSION)
        val fields=if(source !in setOf(Source.PARTS,Source.LIST))params else params+("nd" to System.currentTimeMillis().toString())
        val primary=source in setOf(Source.LIST,Source.TIMETABLE,Source.EXAM_LIST)
        return exchange(source.route,fields,source==Source.DETAIL||source==Source.TERM_CALENDAR,primary)
    }
    suspend fun evaluationQuery(query:EvaluationRead):String{
        if(!evaluation||evaluationPage)throw GradeIssue(Reason.PERMISSION)
        return exchange(query.path,query.fields,query is EvaluationRead.Form)
    }
    suspend fun evaluatedLogin(){ if(evaluation&&alive&&!evaluationPage)account.remember() }
    private suspend fun exchange(path:String,fields:Map<String,String>,html:Boolean,primary:Boolean=false):String=requests.withLock {
        if(primary)queryFailure=null
        if(!alive||request!=null||Uri.parse(view.url.orEmpty()).trustedHost()!=JW)throw GradeIssue(Reason.SIGN_IN)
        val token=UUID.randomUUID().toString()
        val pending=CompletableDeferred<Pair<Int,String>>()
        request=token to pending
        val body=fields.entries.joinToString("&"){URLEncoder.encode(it.key,"UTF-8")+"="+URLEncoder.encode(it.value,"UTF-8")}
        val script="""
          (function(){
            if (location.origin !== 'https://jw.gdmu.edu.cn' || window.top !== window) return;
            const nonce='$token', op=new AbortController();
            const timeout=setTimeout(()=>op.abort(),16000);
            const send=(status,body)=>window.CampusGradeResult.postMessage(JSON.stringify({nonce,status,body}));
            fetch(${JSONObject.quote(path)},{method:'POST',mode:'same-origin',credentials:'same-origin',redirect:'manual',cache:'no-store',
              headers:{'X-Requested-With':'XMLHttpRequest','Content-Type':'application/x-www-form-urlencoded; charset=UTF-8','Accept':'${if(html)"text/html" else "application/json"}'},
              body:${JSONObject.quote(body)},signal:op.signal}).then(async r=>{
                const data=await r.text();
                send(r.type==='opaqueredirect'?302:r.status,data.length<=4000000?data:'');
              }).catch(()=>send(0,'')).finally(()=>clearTimeout(timeout));
          })()
        """.trimIndent()
        try{
            view.evaluateJavascript(script,null)
            val (status,text)=withTimeoutOrNull(19000L){pending.await()}?:(0 to "")
            if(primary&&status!=200)queryFailure=if(status==0&&failedTlsRequest==token) AccessIssue.TLS
                else accessIssue(linkState(view.context),http=status)
            checkReply(status,text)
            text
        } finally {
            if(failedTlsRequest==token)failedTlsRequest=null
            if(request?.first==token)request=null
        }
    }
    fun close(){
        alive=false;abort()
        view.removeCallbacks(timer);view.stopLoading()
        if(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))WebViewCompat.removeWebMessageListener(view,"CampusGradeResult")
        view.webViewClient=WebViewClient()
        view.clearHistory()
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.destroy()
    }
}
