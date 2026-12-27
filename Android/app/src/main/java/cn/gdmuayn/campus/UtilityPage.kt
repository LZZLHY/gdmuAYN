package cn.gdmuayn.campus

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val meterTime = DateTimeFormatter.ofPattern("MM/dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
private fun meterStamp(at: Long) = meterTime.format(Instant.ofEpochSecond(at))
private fun Throwable.userMessage() = if (this is UtilityProblem) message.orEmpty() else "暂时连不上水电服务，请检查网络后重试。"

@Composable
internal fun UtilityPage(close: () -> Unit) {
    val ctx = LocalContext.current
    var room by remember { mutableStateOf(UtilityStore.binding(ctx)) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val selected = room
    fun leave() { if (choosing && selected != null) choosing = false else close() }
    BackHandler(enabled = choosing && selected != null) { choosing = false }
    if (selected == null || choosing) {
        PageHead(if (selected == null) "宿舍水电" else "更换宿舍", "选择宿舍，之后打开就能看余量") {
            CircleAction(Icons.Outlined.Close, "返回") { leave() }
        }
        BindRoom(selected) {
            UtilityStore.select(ctx, it)
            room = it
            choosing = false
        }
    } else key(selected.key) {
        var data by remember { mutableStateOf(UtilityStore.cached(ctx)) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        var refresh by remember { mutableIntStateOf(0) }
        var active by remember { mutableStateOf(false) }
        var enabled by remember { mutableStateOf(UtilityStore.notificationsAvailable(ctx)) }
        var limits by remember { mutableStateOf(UtilityStore.limits(ctx)) }
        LifecycleResumeEffect(Unit) {
            active = true
            enabled = UtilityStore.notificationsAvailable(ctx)
            onPauseOrDispose { active = false }
        }
        LaunchedEffect(refresh, active) {
            if (!active) return@LaunchedEffect
            var waitingAttempts = 0
            while (true) {
                busy = true
                error = ""
                try {
                    data = UtilityStore.refresh(ctx, selected.key)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.userMessage()
                } finally { busy = false }
                // These are cache reads only. Back off while the collector is
                // waiting on an upstream retry; never make a manual upstream call.
                val wait = when {
                    error.isNotEmpty() -> 60_000L
                    data?.pending != true -> { waitingAttempts = 0; 30 * 60_000L }
                    waitingAttempts++ < 3 -> 2_500L
                    waitingAttempts < 7 -> 10_000L
                    else -> 60_000L
                }
                delay(wait)
            }
        }
        PageHead("宿舍水电", data?.label ?: selected.label) {
            if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
            else CircleAction(Icons.Outlined.Refresh, "刷新云端余量") { refresh++ }
            CircleAction(Icons.Outlined.Close, "返回") { leave() }
        }
        val points = data?.history.orEmpty()
        val point = points.firstOrNull()
        val hasPower = data?.hasPower ?: selected.label.substringAfterLast(" · ").contains("电")
        val hasWater = data?.hasWater ?: selected.label.substringAfterLast(" · ").contains("水")
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 12.dp))
        if (point == null) {
            Panel {
                Text(if (busy) "正在获取余量…" else if (error.isEmpty()) "等待首次采集" else "暂时没有读数", Modifier.padding(vertical = 12.dp), fontWeight = FontWeight.SemiBold)
                Hint("已为这间宿舍开启查询。收到第一条读数后会自动显示，无需重新绑定。", Modifier.padding(bottom = 12.dp))
            }
        } else {
            val pending = data?.pending == true
            val delayed = pending || !usablePoint(point.at, data?.time ?: 0, 0) ||
                !usablePoint(point.at, Instant.now().epochSecond, 0) || error.isNotEmpty()
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (hasPower) MeterCard(Modifier.weight(1f), points, true, limits.power, delayed)
                if (hasWater) MeterCard(Modifier.weight(1f), points, false, limits.water, delayed)
            }
            Text((if (delayed) "上次有效读数" else "云端采集") + "  " + meterStamp(point.at) + "  ·  北京时间",
                Modifier.padding(top = 12.dp), color = if (delayed) MaterialTheme.colorScheme.error else ink, fontSize = 13.sp)
            Hint(when {
                pending -> "已开启轮询，正在等待新读数。下方保留此前的历史记录。"
                delayed -> "数据可能已过期，旧读数不会触发新提醒。"
                else -> "云端每半小时查询一次，刷新只读取已保存的读数。"
            })
            if (!delayed && !busy) data?.rechargeHint(limits, Instant.now().epochSecond)?.let { hint ->
                Spacer(Modifier.height(12.dp))
                Surface(color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.NotificationsActive, null, Modifier.size(22.dp))
                        Column {
                            Text(hint, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Text("在微信打开「广东医缴费」，核对校区、楼栋、房号和缴费项目后充值。",
                                Modifier.padding(top = 4.dp), fontSize = 13.sp, lineHeight = 20.sp)
                        }
                    }
                }
            }
        }
        if (point != null) UtilityChart(selected.key, points, data!!.time, hasPower, hasWater)
        AlertSettings(limits, enabled, hasPower, hasWater) { next ->
            UtilityStore.configure(ctx, selected.key, next)
            limits = next
            enabled = UtilityStore.notificationsAvailable(ctx)
            if (next.enabled) refresh++
        }
        if (points.isNotEmpty()) ReadingHistory(points, hasPower, hasWater)
        Label("宿舍绑定")
        Choice(Icons.Outlined.Apartment, "更换宿舍", "换房后需重新设置提醒", Mint) { choosing = true }
        TextButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
            Text("解除本机绑定", color = MaterialTheme.colorScheme.error)
        }
        if (confirmClear) AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("解除宿舍绑定？") },
            text = { Text("将清除本机的宿舍选择和缓存，并关闭本机提醒。云端会继续查询这间宿舍并保留历史读数。") },
            confirmButton = { TextButton(onClick = { UtilityStore.select(ctx, null); room = null; confirmClear = false }) { Text("解除绑定") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun BindRoom(previous: RoomBinding?, save: (RoomBinding) -> Unit) {
    var blocks by remember { mutableStateOf(emptyList<RoomChoice>()) }
    var rooms by remember { mutableStateOf(emptyList<RoomChoice>()) }
    var campus by remember { mutableStateOf("") }
    var block by remember { mutableStateOf<RoomChoice?>(null) }
    var choice by remember { mutableStateOf<RoomChoice?>(null) }
    var loading by remember { mutableStateOf(true) }
    var binding by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var picker by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(block, retry) {
        loading = true
        error = ""
        try {
            val id = block?.id
            if (id == null) {
                if (blocks.isEmpty()) blocks = UtilityStore.directory()
                if (blocks.isEmpty()) error = "云端还没有宿舍目录，请稍后再试。"
            } else {
                rooms = UtilityStore.directory(id)
                if (rooms.isEmpty()) error = "这栋楼暂时没有可选房间。"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.userMessage()
        } finally { loading = false }
    }
    Panel {
        Choice(Icons.Outlined.LocationOn, "校区", campus.ifEmpty { "选择所在校区" }, Mint,
            if (blocks.isEmpty() || binding) null else ({ picker = 1 }))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Choice(Icons.Outlined.Apartment, "楼栋", block?.let { it.name + " · " + it.project } ?: "选择楼栋与表计", Lemon,
            if (campus.isBlank() || binding) null else ({ picker = 2 }))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Choice(Icons.Outlined.DoorFront, "房间", choice?.name ?: "选择宿舍号", Sky,
            if (rooms.isEmpty() || loading || binding) null else ({ picker = 3 }))
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
    if (error.isNotBlank()) {
        Text(error, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { retry++ }) { Text("重新加载") }
    }
    Hint("确认绑定后，云端会每半小时查询这块表并保存历史读数，换房或解绑后也会继续。知道房号的人也能查看余量。提醒设置仅保存在本机。", Modifier.padding(vertical = 16.dp))
    if (previous != null) Hint("当前绑定 " + previous.label + "。确认更换后会清除旧记录和提醒。", Modifier.padding(bottom = 12.dp))
    YellowButton(if (binding) "正在绑定…" else if (previous == null) "绑定并查看余量" else "确认更换", choice != null && !binding && !loading) {
        val id = choice?.id ?: return@YellowButton
        binding = true
        scope.launch {
            try {
                save(UtilityStore.bind(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.userMessage()
            } finally { binding = false }
        }
    }
    if (picker != 0) {
        val options = when (picker) {
            1 -> blocks.distinctBy { it.campus }.map { it.copy(name = it.campus) }
            2 -> blocks.filter { it.campus == campus }.map { it.copy(name = it.name + " · " + it.project) }
            else -> rooms
        }
        var query by remember { mutableStateOf("") }
        val matches = options.filter { it.name.contains(query.trim(), true) }
        AlertDialog(onDismissRequest = { picker = 0 }, title = { Text(listOf("", "选择校区", "选择楼栋", "选择房间")[picker]) },
            text = {
                Column {
                    if (options.size > 8) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("搜索名称或编号") })
                    if (matches.isEmpty()) Hint("没有匹配项，试试其他编号。", Modifier.padding(top = 12.dp))
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(matches) { item ->
                            Text(item.name, Modifier.fillMaxWidth().clickable {
                                when (picker) {
                                    1 -> { campus = item.campus; block = null; rooms = emptyList(); choice = null }
                                    2 -> { if (block?.id != item.id) { block = blocks.first { it.id == item.id }; rooms = emptyList(); choice = null } }
                                    3 -> choice = item
                                }
                                error = ""
                                picker = 0
                            }.padding(vertical = 16.dp), color = ink)
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { picker = 0 }) { Text("取消") } })
    }
}

@Composable
private fun MeterCard(modifier: Modifier, points: List<MeterPoint>, power: Boolean, threshold: String, delayed: Boolean) {
    val values = points.map { if (power) it.power else it.water }
    val v = values.first()
    val low = !delayed && (v.signum() <= 0 || meterAlert(v, threshold, false).low)
    val accent = if (low) Color(0xff942939) else Ink
    Column(modifier.background(if (low) Blush else if (power) Lemon else Sky, RoundedCornerShape(20.dp))
        .border(1.5.dp, Ink, RoundedCornerShape(20.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (power) Icons.Outlined.Bolt else Icons.Outlined.WaterDrop, null, Modifier.size(20.dp), tint = Ink)
            Text(if (power) " 余电 · 度" else " 余水 · 吨", color = Ink, fontSize = 14.sp)
        }
        Text(v.toPlainString(), Modifier.padding(top = 8.dp), fontWeight = FontWeight.Bold, color = accent,
            fontSize = if (v.toPlainString().length > 7) 20.sp else 28.sp)
        Text(when { delayed -> "历史读数"; v.signum() < 0 -> "余量为负"; v.signum() == 0 -> "余量为零"; low -> "已到提醒值"; values.size == 1 -> "首次记录"; else -> "较上次 " + signed(v - values[1]) },
            color = accent, fontSize = 13.sp)
    }
}

private fun signed(n: BigDecimal) = (if (n.signum() > 0) "+" else "") + n.stripTrailingZeros().toPlainString()

@Composable
private fun ReadingHistory(points: List<MeterPoint>, hasPower: Boolean, hasWater: Boolean) {
    var full by rememberSaveable { mutableStateOf(false) }
    Label("最近读数", if (points.size <= 5) "" else if (full) "收起" else "查看全部") { full = !full }
    Panel {
        for (i in 0..minOf(points.lastIndex, if (full) 47 else 4)) {
            val it = points[i]
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Hint(meterStamp(it.at), Modifier.weight(1.1f))
                if (hasPower) Text(it.power.toPlainString() + " 度", Modifier.weight(1f), fontSize = 14.sp)
                if (hasWater) Text(it.water.toPlainString() + " 吨", Modifier.weight(1f), fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun AlertSettings(limits: Thresholds, enabled: Boolean, hasPower: Boolean, hasWater: Boolean, save: (Thresholds) -> Unit) {
    val ctx = LocalContext.current
    var editing by rememberSaveable { mutableStateOf(false) }
    var power by rememberSaveable { mutableStateOf(limits.power) }
    var water by rememberSaveable { mutableStateOf(limits.water) }
    val draft = Thresholds(if (hasPower) power.trim() else "", if (hasWater) water.trim() else "")
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        save(draft)
        editing = false
    }
    Label("低余量提醒", if (editing) "取消" else if (limits.enabled) "修改" else "设置") {
        power = limits.power
        water = limits.water
        editing = !editing
    }
    Panel {
        if (!editing) {
            Choice(Icons.Outlined.Notifications, if (!limits.enabled) "提醒已关闭" else if (!enabled) "系统通知已关闭" else "达到阈值时提醒",
                if (!limits.enabled) when { !hasWater -> "此表计只提供电量"; !hasPower -> "此表计只提供水量"; else -> "可单独设置电量和水量" } else listOfNotNull(
                    limits.power.takeIf { it.isNotEmpty() }?.let { "余电 ≤ $it 度" },
                    limits.water.takeIf { it.isNotEmpty() }?.let { "余水 ≤ $it 吨" }
                ).joinToString("  ·  "), Lilac) { power = limits.power; water = limits.water; editing = true }
            if (limits.enabled && !enabled) TextButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }) { Text("去系统设置允许通知") }
        } else {
            Hint("余量小于或等于下列数值时提醒。留空可关闭单项。", Modifier.padding(vertical = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (hasPower) OutlinedTextField(power, { power = it }, Modifier.weight(1f), label = { Text("电量（度）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (hasWater) OutlinedTextField(water, { water = it }, Modifier.weight(1f), label = { Text("水量（吨）") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            if (!draft.valid()) Text("请输入非负数，最多 6 位整数、3 位小数。", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            YellowButton(if (draft.enabled) "保存提醒" else "关闭提醒", draft.valid()) {
                if (draft.enabled && Build.VERSION.SDK_INT >= 33 && !AgendaRefresh.canNotify(ctx))
                    permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                else { save(draft); editing = false }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (limits.enabled || editing) Hint("由本机定期检查，省电模式可能延迟通知。持续偏低只提醒一次，回升后再次偏低会重新提醒。", Modifier.padding(top = 8.dp))
}
