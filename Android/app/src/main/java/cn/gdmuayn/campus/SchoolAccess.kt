package cn.gdmuayn.campus

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.security.MessageDigest

internal const val ATRUST_PACKAGE = "com.sangfor.atrust"
internal const val SCHOOL_VPN = "https://vpn.gdmu.edu.cn"
internal const val SCHOOL_VPN_HELP = "https://nic.gdmu.edu.cn/info/1324/1301.htm"
private const val SIGNER = "efd6a18e970b8d729c27d8a05870cf2b6a2fd129bb2ac08e0777ef5cb8c0257f"

internal enum class LinkState { OFFLINE, CAPTIVE, ONLINE, UNCERTAIN }
internal enum class AccessIssue { OFFLINE, CAPTIVE, OFF_CAMPUS_POSSIBLE, UNREACHABLE, TLS, AUTH, PERMISSION, SERVICE, OTHER }
internal val retryableIssues = setOf(AccessIssue.OFFLINE, AccessIssue.CAPTIVE, AccessIssue.OFF_CAMPUS_POSSIBLE,
    AccessIssue.UNREACHABLE, AccessIssue.SERVICE, AccessIssue.TLS)

internal fun linkState(ctx: Context): LinkState {
    val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return LinkState.UNCERTAIN
    return try {
        val network = cm.activeNetwork ?: return LinkState.OFFLINE
        val caps = cm.getNetworkCapabilities(network) ?: return LinkState.UNCERTAIN
        when {
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) -> LinkState.CAPTIVE
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> LinkState.ONLINE
            else -> LinkState.UNCERTAIN
        }
    } catch (_: SecurityException) { LinkState.UNCERTAIN }
}

// Only a failed school request is evidence. Neither the SSID nor an arbitrary VPN
// connection proves that the school is reachable. Do not send separate probes.
internal fun accessIssue(link: LinkState, webError: Int? = null, http: Int? = null): AccessIssue {
    if (webError == WebViewClient.ERROR_FAILED_SSL_HANDSHAKE) return AccessIssue.TLS
    if (http != null && http != 0) return when (http) {
        401, 901 -> AccessIssue.AUTH
        403 -> AccessIssue.PERMISSION
        429, in 500..599 -> AccessIssue.SERVICE
        else -> AccessIssue.OTHER
    }
    if (webError !in setOf(WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT,
            WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO) && http != 0) return AccessIssue.OTHER
    return when (link) {
        LinkState.OFFLINE -> AccessIssue.OFFLINE
        LinkState.CAPTIVE -> AccessIssue.CAPTIVE
        LinkState.ONLINE -> AccessIssue.OFF_CAMPUS_POSSIBLE
        LinkState.UNCERTAIN -> AccessIssue.UNREACHABLE
    }
}

internal enum class ClientState { READY, ABSENT, UNVERIFIED, UNAVAILABLE }
internal data class ClientTarget(val state: ClientState, val intent: Intent? = null)

@Suppress("DEPRECATION")
internal fun aTrustTarget(pm: PackageManager): ClientTarget {
    val digest = SIGNER.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    return try {
        val app = pm.getApplicationInfo(ATRUST_PACKAGE, 0)
        if (!app.enabled) return ClientTarget(ClientState.UNAVAILABLE)
        val valid = if (Build.VERSION.SDK_INT >= 28) {
            pm.hasSigningCertificate(ATRUST_PACKAGE, digest, PackageManager.CERT_INPUT_SHA256)
        } else {
            val cert = pm.getPackageInfo(ATRUST_PACKAGE, PackageManager.GET_SIGNATURES)
                .signatures?.singleOrNull() ?: return ClientTarget(ClientState.UNVERIFIED)
            MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).contentEquals(digest)
        }
        if (!valid) return ClientTarget(ClientState.UNVERIFIED)
        val component = pm.getLaunchIntentForPackage(ATRUST_PACKAGE)?.component
        if (component?.packageName != ATRUST_PACKAGE) return ClientTarget(ClientState.UNAVAILABLE)
        // Use a plain launcher intent. Never forward a URL, login state, fields or query.
        ClientTarget(ClientState.READY, Intent.makeMainActivity(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
    } catch (_: PackageManager.NameNotFoundException) { ClientTarget(ClientState.ABSENT) }
      catch (_: SecurityException) { ClientTarget(ClientState.UNAVAILABLE) }
}

internal fun openATrust(ctx: Context): ClientState {
    val target = aTrustTarget(ctx.packageManager)
    val launch = target.intent ?: return target.state
    return try {
        ctx.startActivity(launch)
        ClientState.READY
    } catch (_: android.content.ActivityNotFoundException) { ClientState.ABSENT }
      catch (_: SecurityException) { ClientState.UNAVAILABLE }
}

/** Resume exactly once after an explicit handoff, including when the user cancels.
 * The caller only retries its fixed read operation; no auth result is assumed. */
internal class SchoolReturn {
    private var launched = false
    private var paused = false
    fun arm(state: ClientState) { launched = state == ClientState.READY; paused = false }
    fun pause() { if (launched) paused = true }
    fun resume(): Boolean {
        val retry = launched && paused
        launched = false
        paused = false
        return retry
    }
}

@Composable
internal fun SchoolAccessActions(
    onReturn: (() -> Unit)? = null,
    resolve: (PackageManager) -> ClientTarget = ::aTrustTarget,
    launch: (Context) -> ClientState = ::openATrust
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val retry by rememberUpdatedState(onReturn)
    val handoff = remember { SchoolReturn() }
    var state by remember { mutableStateOf(resolve(ctx.packageManager).state) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> handoff.pause()
                Lifecycle.Event.ON_RESUME -> {
                    state = resolve(ctx.packageManager).state
                    if (handoff.resume()) retry?.invoke()
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(when (state) {
            ClientState.READY -> "在 aTrust 中用网办大厅账号登录。"+if (onReturn!=null) "返回后将重试一次。" else "连接完成后返回助手。"
            ClientState.ABSENT -> "未找到 aTrust。请在手机应用商店搜索 aTrust，核对开发者为深信服。"
            ClientState.UNVERIFIED -> "此版本的签名尚未核实，已停止跳转。请按学校指引核对安装来源。"
            ClientState.UNAVAILABLE -> "无法启动 aTrust，请检查客户端是否已启用。"
        }, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(SCHOOL_VPN, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            TextButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("学校 VPN 地址",SCHOOL_VPN))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx,"已复制学校 VPN 地址",Toast.LENGTH_SHORT).show()
            }) { Text("复制地址") }
        }
        if (state == ClientState.READY) {
            YellowButton("打开 aTrust") { state=launch(ctx); handoff.arm(state) }
        } else if (state==ClientState.ABSENT) {
            OutlinedButton(onClick = {
                val intent=Intent(Intent.ACTION_VIEW,"market://details?id=$ATRUST_PACKAGE".toUri())
                try { ctx.startActivity(intent) }
                catch (_: android.content.ActivityNotFoundException) { ctx.article(SCHOOL_VPN_HELP) }
                catch (_: SecurityException) { ctx.article(SCHOOL_VPN_HELP) }
            },modifier=Modifier.fillMaxWidth()){ Text("在应用商店查找 aTrust") }
        }
        TextButton(onClick = { ctx.article(SCHOOL_VPN_HELP) },modifier=Modifier.align(Alignment.CenterHorizontally)) {
            Text("学校 VPN 使用说明")
            Icon(Icons.Outlined.OpenInNew,null,Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun SchoolFailure(issue: AccessIssue, retry: () -> Unit) {
    val (title,detail) = when (issue) {
        AccessIssue.OFFLINE -> "当前没有网络" to "请连接 Wi-Fi 或移动网络后重试。"
        AccessIssue.CAPTIVE -> "请先完成网络认证" to "当前网络需要先登录。请完成 Wi-Fi 认证后重试。"
        AccessIssue.OFF_CAMPUS_POSSIBLE -> "暂时连不上学校" to "设备可以上网，但学校服务未响应。如果你在校外，可以先连接学校 VPN。"
        AccessIssue.UNREACHABLE -> "学校连接未确认" to "请检查网络。如果你在校外，也可以尝试学校 VPN。"
        AccessIssue.TLS -> "无法验证学校证书" to "已停止连接。请检查系统时间和网络，仍有问题请联系学校网络与信息中心。"
        AccessIssue.AUTH -> "学校登录已失效" to "请在学校原页重新完成身份验证。"
        AccessIssue.PERMISSION -> "学校未授权此次访问" to "请核对账号和校方开放范围。"
        AccessIssue.SERVICE -> "学校服务暂时不可用" to "服务器繁忙或暂时无法处理请求，请稍后再试。"
        AccessIssue.OTHER -> "无法打开学校页面" to "请确认校方服务状态后重试。"
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(title,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
        Hint(detail)
        if(issue==AccessIssue.OFF_CAMPUS_POSSIBLE||issue==AccessIssue.UNREACHABLE) SchoolAccessActions(retry)
        OutlinedButton(onClick=retry,modifier=Modifier.fillMaxWidth()){
            Text(if(issue==AccessIssue.AUTH)"重新登录" else "重新尝试")
        }
    }
}
