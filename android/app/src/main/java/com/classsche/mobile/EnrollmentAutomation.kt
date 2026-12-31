package com.classsche.mobile

import com.classsche.mobile.EnrollmentEntry.Courses
import com.classsche.mobile.EnrollmentEntry.Offering
import com.classsche.mobile.EnrollmentWatchPolicy.Decision
import com.classsche.mobile.EnrollmentWatchPolicy.sectionKey

/** A list means "take one", in order. A replacement never falls through to a second submission. */
internal class EnrollmentAutomation(val term: String, val targets: List<String>, val source: String?, val limit: Double) {
  init {
    require(targets.isNotEmpty() && targets.distinct().size == targets.size && (source == null || source !in targets))
  }

  interface School {
    fun read(): Courses
    /** False means the window did not complete normally. Never replay a click. */
    fun click(snapshot: Courses, item: Offering, drop: Boolean, target: Offering): Boolean
  }

  private fun key(item: Offering) = sectionKey(term, item)
  private fun Courses.enrolled(id: String) = selected.filter { key(section(it, true)) == id }
  private fun pause(reason: String) = Decision("paused", reason)
  private fun done(item: Offering) = Decision("done", "已核实选入「${item.name}」 ${item.teacher} ${item.times}")
  private fun eligible(courses: Courses, item: Offering): Decision {
    val d = EnrollmentWatchPolicy.assess(item, item.code, courses, limit, false)
    if (d.state == "done") return Decision("waiting", "已选同课程号")
    if (d.state == "ready" && (courses.selected + item).any { it.meetings.size < it.times.lines().size }) {
      return pause("排课时间不完整，无法核对冲突")
    }
    return d
  }

  fun run(school: School): Decision {
    var warning = "尚未操作，请核对教务页面"
    return try {
      var data = school.read()
      for (id in targets) {
        data.enrolled(id).firstOrNull()?.let { return done(it) }
      }
      val old = source?.let { data.enrolled(it).singleOrNull() ?: return pause("原课已变化，未执行退课") }
      val afterDrop = Courses(data.available, data.selected.filterNot { it === old })
      val available = data.available.groupBy(::key)
      val decisions = targets.map { id ->
        val item = available[id]?.singleOrNull()
        item to if (item == null) pause("教学班已变化") else eligible(afterDrop, item)
      }
      val target = decisions.firstOrNull { it.second.state == "ready" }?.first
        ?: return decisions.firstOrNull { it.second.state == "waiting" }?.second ?: decisions.first().second
      if (old != null) {
        val original = data.section(old, true)
        warning = "退课结果未知，未继续选课，请立即核对已选列表"
        val normal = school.click(data, original, true, target)
        data = school.read()
        if (data.enrolled(source!!).isNotEmpty() || data.selected.any { it.code == old.code })
          return pause("未核实原课已退，已停止，请检查校方提示")
        warning = "原课已退，新课未确认选入，请立即核对已选列表"
        if (!normal) return pause(warning)
      }
      data.enrolled(key(target)).singleOrNull()?.let { return done(it) }
      val current = data.available.singleOrNull { key(it) == key(target) && it.matches(target) }
      if (current == null || eligible(data, current).state != "ready")
        return pause("$warning（目标余量或排课已变化）")
      if (old == null) warning = "选课未确认，请检查校方提示和已选列表"
      school.click(data, current, false, current)
      val verified = school.read().enrolled(key(current)).singleOrNull()
      if (verified != null) done(verified) else pause(warning)
    } catch (_: Exception) {
      pause(warning)
    }
  }

  companion object {
    fun ordinaryConfirmation(message: String, drop: Boolean): Boolean =
      Regex(confirmationPattern(drop)).matches(message.filterNot(Char::isWhitespace))

    fun confirmationPattern(drop: Boolean): String {
      val action = if (drop) "(?:退选|退课|退掉|退)" else "(?:选中|选修|选课|选择|选入|选)"
      return "^(?:请问|请|您)?(?:是否(?:确认|确定)?|确认|确定)(?:要)?$action(?:本门|本|此门|此|这门|该门|该)?(?:课程|课|教学班)?(?:吗)?[?？!！。]?$"
    }
  }
}
