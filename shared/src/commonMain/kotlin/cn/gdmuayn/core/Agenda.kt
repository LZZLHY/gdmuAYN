package cn.gdmuayn.core

/** Dates are epoch days in Asia/Shanghai. The calendar day and the teaching day can differ. */
data class Meeting(
    val id: Long, val title: String, val place: String, val category: String,
    val day: Long, val from: Int, val until: Int, val interval: Int = 0, val repeats: Int = 1,
    val note: String = ""
) {
    init {
        require(title.isNotBlank() && from in 0..1439 && until in (from + 1)..1440)
        require(interval in 0..2 && repeats in 1..32 && (interval > 0 || repeats == 1))
    }
    fun on(date: Long): Boolean {
        val offset = date - day
        if (interval == 0) return offset == 0L
        val step = interval * 7L
        return offset >= 0 && offset % step == 0L && offset / step < repeats
    }
    fun clashes(other: Meeting): Boolean = from < other.until && other.from < until &&
        (0 until repeats).any { other.on(day + it * interval * 7L) }
}
data class Occurrence(val date: Long, val meeting: Meeting)
fun nextMeeting(all: List<Meeting>, date: Long, minute: Int): Occurrence? = all.asSequence()
    .mapNotNull { m ->
        val day=(0 until m.repeats).asSequence().map { m.day + it * m.interval * 7L }
            .firstOrNull { it > date || (it == date && m.until > minute) }
        day?.let { Occurrence(it,m) }
    }.minWithOrNull(compareBy({ it.date }, { it.meeting.from }, { it.meeting.id }))

fun clockText(minutes: Int) = (minutes / 60).toString().padStart(2,'0') + ":" + (minutes % 60).toString().padStart(2,'0')
fun parseClock(value: String): Int? {
    val bits = value.trim().replace('：',':').split(':')
    if(bits.size != 2 || bits[1].length != 2 || bits.any { s -> !s.all { it.isDigit() } }) return null
    val hour = bits[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    val minute = bits[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return hour * 60 + minute
}
