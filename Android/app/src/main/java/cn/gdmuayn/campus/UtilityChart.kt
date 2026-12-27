package cn.gdmuayn.campus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private fun displayNumber(value: BigDecimal) = value.stripTrailingZeros().toPlainString()
private fun chartTime(at: Long, format: String) = DateTimeFormatter.ofPattern(format)
    .withZone(ZoneId.of("Asia/Shanghai")).format(Instant.ofEpochSecond(at))

@Composable
internal fun UtilityChart(key: String, recent: List<MeterPoint>, serverTime: Long, hasPower: Boolean, hasWater: Boolean) {
    var days by rememberSaveable { mutableIntStateOf(1) }
    var power by rememberSaveable(hasPower, hasWater) { mutableStateOf(hasPower) }
    var extended by remember { mutableStateOf(emptyList<MeterPoint>()) }
    var retry by remember { mutableIntStateOf(0) }
    var waiting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    LaunchedEffect(key, days, recent.firstOrNull()?.at, retry) {
        problem = false
        extended = emptyList()
        if (days > 1) {
            waiting = true
            try {
                extended = UtilityStore.history(key, days)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = true
            } finally { waiting = false }
        }
    }
    val samples = remember(recent, extended, days, serverTime) {
        (if (days == 1) recent.filter { it.at >= serverTime - 86400L } else extended).asReversed()
    }
    Label("余量趋势")
    Panel {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            for (n in listOf(1, 7, 30)) FilterChip(
                selected = days == n, onClick = { days = n },
                label = { Text(if (n == 1) "24 小时" else "$n 天") }
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (electric in listOf(true, false).filter { if (it) hasPower else hasWater }) {
                val chosen = power == electric
                TextButton(onClick = { power = electric }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = if (!chosen) Color.Transparent else if (electric) Lemon else Sky,
                        contentColor = if (chosen) Ink else ink
                    )) {
                    Icon(if (electric) Icons.Outlined.Bolt else Icons.Outlined.WaterDrop, null, Modifier.size(18.dp))
                    Text(if (electric) " 余电" else " 余水")
                }
            }
        }
        when {
            waiting -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 24.dp))
            problem -> TextButton(onClick = { retry++ }) { Text("趋势加载失败，点此重试") }
            samples.isEmpty() -> Hint("这段时间没有有效读数。", Modifier.padding(vertical = 20.dp))
            else -> MeterPlot(samples, power)
        }
    }
}

@Composable
private fun MeterPlot(samples: List<MeterPoint>, power: Boolean) {
    val color = if (power) MaterialTheme.colorScheme.primary else if (androidx.compose.foundation.isSystemInDarkTheme())
        Color(0xff73dbef) else Color(0xff087389)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val surface = MaterialTheme.colorScheme.surface
    val values = remember(samples, power) { samples.map { if (power) it.power else it.water } }
    var index by remember(samples, power) { mutableIntStateOf(samples.lastIndex) }
    val point = samples[index]
    val unit = if (power) "度" else "吨"
    val selected = displayNumber(values[index]) + " " + unit
    val label = chartTime(point.at, "MM/dd HH:mm")
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(selected, Modifier.weight(1f), color = color, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Hint(label)
    }
    if (samples.size == 1) {
        Hint("已采集第一条读数。下次采集后可比较变化。", Modifier.padding(vertical = 12.dp))
        return
    }
    val hi = values.max()
    val lo = values.min()
    val spread = (hi - lo).toDouble()
    val mid = (hi + lo).divide(BigDecimal("2"), 6, RoundingMode.HALF_UP)
    val first = samples.first().at
    val length = (samples.last().at - first).coerceAtLeast(1)
    fun select(x: Float, width: Int) {
        val at = first + (length * (x / width.coerceAtLeast(1)).coerceIn(0f, 1f)).toLong()
        index = samples.indices.minBy { abs(samples[it].at - at) }
    }
    val text = if (index > 0) {
        val change = values[index] - values[index - 1]
        "较前次 " + (if (change.signum() > 0) "+" else "") + displayNumber(change) + " " + unit
    } else "区间内第一条读数"
    Hint(text)
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.height(142.dp).widthIn(max = 80.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
            Hint(if (spread == 0.0) "" else displayNumber(hi))
            Hint(displayNumber(mid))
            Hint(if (spread == 0.0) "" else displayNumber(lo))
        }
        Canvas(Modifier.weight(1f).height(142.dp)
            .semantics {
                contentDescription = "余量趋势图，$label，$selected，$text"
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..samples.lastIndex.toFloat(), samples.size - 2)
                setProgress { index = it.toInt().coerceIn(samples.indices); true }
            }
            .pointerInput(samples) { detectTapGestures { select(it.x, size.width) } }
            .pointerInput(samples) { detectHorizontalDragGestures { change, _ -> select(change.position.x, size.width) } }
        ) {
            val pad = 8.dp.toPx()
            fun pos(i: Int) = Offset(
                pad + (size.width - 2 * pad) * (samples[i].at - first) / length,
                if (spread == 0.0) size.height / 2 else pad + (size.height - pad * 2) * ((hi - values[i]).toDouble() / spread).toFloat()
            )
            for (y in listOf(pad, size.height / 2, size.height - pad))
                drawLine(grid, Offset(0f,y), Offset(size.width,y), 1.dp.toPx())
            for (i in samples.indices) {
                val adjacent = i > 0 && samples[i].at - samples[i - 1].at <= MAX_SAMPLE_AGE
                if (adjacent) drawLine(color, pos(i - 1), pos(i), 2.dp.toPx())
                if (!adjacent || samples.size <= 48) drawCircle(color, 2.dp.toPx(), pos(i))
            }
            val at = pos(index)
            drawLine(color, Offset(at.x,pad), Offset(at.x,size.height-pad), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f,6f)))
            drawCircle(color, 5.dp.toPx(), at)
            drawCircle(surface, 2.5.dp.toPx(), at)
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Hint(chartTime(first, "MM/dd HH:mm"))
        Hint(chartTime(samples.last().at, "MM/dd HH:mm"))
    }
    Hint("点按或左右滑动可看读数，超过 45 分钟的缺口会断开。", Modifier.padding(bottom = 12.dp))
}
