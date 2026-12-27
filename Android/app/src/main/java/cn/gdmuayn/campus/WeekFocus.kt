package cn.gdmuayn.campus

import cn.gdmuayn.core.CampusCalendar
import cn.gdmuayn.core.ClassPeriod
import java.time.LocalDate

/** A course preview is scoped to the visible date. The grid still contains the entire week. */
internal fun coursesInFocus(
    weekRows: List<ClassPeriod>,
    picked: List<ClassPeriod>,
    date: LocalDate,
    today: LocalDate,
    minute: Int,
    calendar: CampusCalendar,
    preview: Boolean
): List<ClassPeriod> {
    // In uncalibrated preview there is no trustworthy calendar date, only a deliberate tap.
    val manual = picked.filter { it in weekRows && (preview || it.weekday == date.dayOfWeek.value) }
    if (manual.isNotEmpty() || preview) return manual
    val sameDay = weekRows.filter { it.weekday == date.dayOfWeek.value }.sortedBy { it.first }
    if (date != today) return sameDay.take(1)
    // Prefer an ongoing period, then the next one. A split class may resume after lunch.
    val timed = sameDay.mapNotNull { row ->
        calendar.spans(row).firstOrNull { it.until > minute }?.let { it.from to row }
    }
    val upcoming = timed.minByOrNull { it.first }?.second
    return listOfNotNull(upcoming ?: sameDay.firstOrNull { calendar.time(it) == null })
}
