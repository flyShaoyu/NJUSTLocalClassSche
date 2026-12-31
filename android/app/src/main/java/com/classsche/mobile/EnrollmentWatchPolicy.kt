package com.classsche.mobile

import java.time.LocalDateTime
import java.time.ZoneId

/** Pure decisions shared by foreground reminders and background enrollment tasks. */
internal object EnrollmentWatchPolicy {
  data class Decision(val state: String, val reason: String)

  fun failureReason(error: Exception): String = when (error) {
    is CampusLoginRequired -> "请检查登录或完成验证后恢复任务"
    is java.net.SocketTimeoutException -> "教务连接超时，任务已暂停"
    else -> "教务查询异常，任务已暂停，请手动核对"
  }

  fun sectionKey(term: String, item: EnrollmentEntry.Offering): String {
    val section = item.schoolId.ifBlank {
      listOf(item.sequence, item.teacher, item.weeks, item.times, item.rooms, item.group).joinToString("\u0000")
    }
    val key = listOf(term, item.code, section).joinToString("\u0000")
    return java.util.UUID.nameUUIDFromBytes(key.toByteArray()).toString()
  }

  fun timestamp(value: String): Long? = runCatching {
    LocalDateTime.parse(value.trim().replace(' ', 'T')).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
  }.getOrNull()

  fun openBatch(batches: List<EnrollmentEntry.Batch>, term: String, label: String,
                from: Long, endExclusive: Long, now: Long): EnrollmentEntry.Batch? {
    if (now !in from until endExclusive) return null
    return batches.singleOrNull { batch ->
      batch.term == term && batch.label == label && batch.detailUrl() != null &&
        now >= (timestamp(batch.start) ?: Long.MAX_VALUE) && now < (timestamp(batch.end) ?: Long.MIN_VALUE)
    }
  }

  fun nextDelay(start: Long, end: Long, checked: Long, now: Long, interval: Long): Long {
    val due = when {
      start > now -> start
      checked == 0L -> now
      else -> checked + interval
    }
    return (minOf(due, end) - now).coerceAtLeast(1_000L)
  }

  private fun overlaps(a: TimetableCourse, b: TimetableCourse): Boolean {
    if (a.weekday != b.weekday) return false
    fun periods(c: TimetableCourse) = c.periods.removeSuffix("节").split('-').map { it.toInt() }
    val (a1,a2) = periods(a)
    val (b1,b2) = periods(b)
    if (a1 > b2 || b1 > a2) return false
    return LocalScheduleStore.parseWeeks(a.weeks).intersect(LocalScheduleStore.parseWeeks(b.weeks).toSet()).isNotEmpty()
  }

  fun assess(target: EnrollmentEntry.Offering?, code: String, courses: EnrollmentEntry.Courses,
             limit: Double, preferredFound: Boolean): Decision {
    if (courses.selected.any { it.code == code }) return Decision("done", "已选同课程号，停止提醒")
    if (target == null || target.code != code) return Decision("paused", "找不到原教学班，请核对批次")
    if (target.seats == null) return Decision("paused", "校方未提供可识别的余量")
    val conflict = courses.selected.firstOrNull { item ->
      item.meetings.any { other -> target.meetings.any { overlaps(it, other) } }
    }
    if (conflict != null) return Decision("waiting", "与「" + conflict.name + "」时间冲突")
    if (limit > 0) {
      var total = 0.0
      for (item in courses.selected + target) {
        total += item.credits.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
          ?: return Decision("paused", "学分不完整，无法核对上限")
      }
      if (total > limit + 0.00001) return Decision("waiting", "选入后超过自设学分上限")
    }
    if (target.seats == 0) return Decision("waiting", "暂无余量")
    if (preferredFound) return Decision("waiting", "优先教学班已有余量")
    val partial = (courses.selected + target).any { it.meetings.size < it.times.lines().size }
    val warning = if (partial) "，部分时间待核对" else ""
    return Decision("ready", "余量 " + target.seats + warning + "，请手动确认")
  }
}
