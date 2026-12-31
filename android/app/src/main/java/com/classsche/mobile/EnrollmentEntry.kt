package com.classsche.mobile

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** Decode literal fields only. Never run school scripts or expose action URLs to the WebView. */
internal object EnrollmentEntry {
  class Batch(
    val term: String, val label: String, val phase: String, val start: String, val end: String,
    private val keys: List<String>
  ) {
    val watchKey = java.util.UUID.nameUUIDFromBytes(
      (listOf(term, label, phase) + keys).joinToString("\u0000").toByteArray()).toString()
    fun detailUrl(): String? {
      if (keys.size != 3 || !keys.all { it.matches(Regex("[a-zA-Z0-9_-]{1,60}")) }) return null
      return UniversityEndpoints.ORIGIN + "/njlgdx/xk/getXkInfo?jx0502zbid=" + keys[0] + "&jx0502id=" + keys[1] + "&xklb=" + keys[2]
    }
  }

  class Offering(
    val name: String, val code: String, val sequence: String, val teacher: String,
    val credits: String, val kind: String, val group: String,
    val weeks: String, val times: String, val rooms: String, val meetings: List<TimetableCourse>,
    val schoolId: String, val seats: Int?
  ) {
    fun matches(other: Offering) = code == other.code && name == other.name &&
      teacher == other.teacher && times == other.times && weeks == other.weeks && rooms == other.rooms
  }
  class Courses(val available: List<Offering>, val selected: List<Offering>) {
    private val enrolledCodes = selected.map { it.code }.toSet()
    fun repeated(item: Offering) = item.code in enrolledCodes
    // A selected class may have disappeared from the available list.
    fun section(item: Offering, selected: Boolean): Offering =
      if (selected) counterpart(item) ?: item else item

    fun counterpart(item: Offering): Offering? {
      val candidates = available.filter { it.matches(item) }
      return candidates.singleOrNull { it.schoolId.isNotEmpty() && it.schoolId == item.schoolId }
        ?: candidates.singleOrNull()
    }
  }

  // The site fills tmpKc one field at a time, then assigns it to one of two arrays.
  // The same name is reused for unrelated records and later rendering loops.
  private val assignment = Regex("""^(?:var\s+)?tmpKc\s*\[\s*(\d+)\s*\]\s*=\s*(?:"([^"\\]*)"|'([^'\\]*)'|(-?\d+(?:\.\d+)?))\s*;?\s*$""")
  private val commit = Regex("""^(xkkcData|yxkcData)\s*\[\s*(\d+)\s*\]\s*=\s*tmpKc\s*;?\s*$""")
  private val reset = Regex("""^(?:var\s+)?tmpKc\s*=\s*(?:(?:new\s+)?Array\s*\(\s*\)|\[\s*\])\s*;?\s*$""")
  private val newRow = Regex("""^(?:xkkcData|yxkcData)\s*\[\s*\d+\s*\]\s*=\s*tmpKc\b""")
  private val statementBreak = Regex(""";\s*(?=(?:var\s+)?(?:tmpKc|xkkcData|yxkcData)\b)""")
  private val br = Regex("""(?i)<br\s*/?>""")
  private val clock = Regex("""(星期[一二三四五六日])\s*[（(]\s*(\d{1,2})(?:-(\d{1,2}))?\s*小?节\s*[)）]""")
  private val term = Regex("""\d{4}-\d{4}-\d""")

  private fun script(document: Document) = document.select("script:not([src])")
    .map { it.data() }.filter { "xkkcData" in it || "yxkcData" in it }.joinToString("\n")

  // Both branches write tmpKc[5]. Resolve only this literal, numeric school template.
  // Android ICU requires literal closing braces to be escaped. Batch pages have no seat data.
  private const val SEAT_BRANCH = """\{\s*(tmpKc\s*\[5\]\s*=\s*["']?-?\d+["']?\s*;)\s*\}"""
  private val seatChoice by lazy {
    Regex("""if\s*\(\s*["'](\d+)["']\s*(==|!=)\s*["'](\d+)["']\s*\)\s*$SEAT_BRANCH\s*else\s*$SEAT_BRANCH""")
  }

  private fun resolveSeats(source: String) = seatChoice.replace(source) {
    val (left, operator, right, yes, no) = it.destructured
    if ((left == right) == (operator == "==")) yes else no
  }

  private fun rows(source: String, consume: (Boolean, Map<Int, String>) -> Unit) {
    var fields = mutableMapOf<Int, String>()
    val seen = mutableSetOf<Pair<Boolean, Int>>()
    for (raw in source.lineSequence().flatMap { statementBreak.splitToSequence(it) }) {
      val line = raw.trim()
      if (reset.matches(line)) {
        fields.clear()
      } else if (line.startsWith("tmpKc") || line.startsWith("var tmpKc")) {
        val field = assignment.matchEntire(line) ?: continue
        val index = field.groupValues[1].toInt()
        fields[index] = field.groupValues.drop(2).joinToString("").trim()
      } else if (newRow.containsMatchIn(line)) {
        val row = commit.matchEntire(line) ?: error("选课记录格式已变化，无法读取")
        val selected = row.groupValues[1] == "yxkcData"
        check(seen.add(selected to row.groupValues[2].toInt())) { "选课记录序号重复" }
        consume(selected, fields)
        fields = mutableMapOf()
      }
    }
  }

  private fun batch(cells: List<String>): Batch {
    check(term.matches(cells[0]) && cells[1].isNotBlank()) { "选课批次缺少学期或类别" }
    return Batch(cells[0], cells[3].ifBlank { cells[1] }, cells[2], cells[4], cells[5], cells.drop(6))
  }

  fun parse(document: Document): List<Batch> {
    val table = document.getElementById("tbKxkc") ?: error("选课入口解析错误，未找到选课批次表")
    val headers = table.selectFirst("tr")?.text().orEmpty()
    check(listOf("学年学期", "选课类别", "选课阶段", "开始时间", "结束时间").all { it in headers }) {
      "选课入口解析错误，批次表结构已变化"
    }
    val source = script(document)
    val batches = mutableListOf<Batch>()
    rows(source) { selected, fields ->
      check(!selected && (0..8).all { it in fields }) { "选课批次记录不完整" }
      batches.add(batch((0..8).map { fields.getValue(it) }))
    }
    if (batches.isNotEmpty()) return batches
    // Older snapshots contain fully rendered rows, or arrays of nine literal strings.
    val rendered = table.select("tr").drop(1).map { it.select("td").map { cell -> cell.text().trim() } }
    if (rendered.isNotEmpty()) return rendered.map {
      check(it.size >= 7) { "选课批次表列数异常" }
      batch(it.take(6))
    }
    val array = Regex("""(?:new\s+Array\s*\(|\[)\s*((?:['"][^'"\r\n]*['"]\s*,\s*){8}['"][^'"\r\n]*['"])\s*[)\]]""")
    val literal = Regex("""['"]([^'"\r\n]*)['"]""")
    array.findAll(source).forEach { match ->
      val cells = literal.findAll(match.groupValues[1]).map { it.groupValues[1].trim() }.toList()
      if (cells.size == 9 && term.matches(cells[0])) batches.add(batch(cells))
    }
    if (batches.isEmpty()) {
      check(Regex("""var\s+xkkcData\s*=\s*new\s+Array\(\s*\)\s*;\s*init\(\)""").containsMatchIn(source)
        && !Regex("""xkkcData\s*(?:\.push|\[[^\]]*\]\s*=)""").containsMatchIn(source)) { "未能识别选课批次，无法确认是否开放" }
    }
    return batches
  }

  fun courses(document: Document): Courses {
    val header = document.selectFirst("#tbKxkc tr:has(th)")?.text().orEmpty()
    check(listOf("课程名称", "周次", "时间", "地点").all { it in header } &&
      document.select("#tbYxkc th").text().contains("课程名称")) { "选课详情解析错误，未找到课程表头" }
    val source = script(document)
    val selected = mutableListOf<Offering>()
    val available = mutableListOf<Offering>()
    // Only interpret the number when the page identifies it as remaining seats.
    val hasSeats = "余量" in header || "剩余名额" in header ||
      source.lineSequence().any { "tmpKc[5]" in it && "余量" in it && "trHtml" in it }
    rows(resolveSeats(source)) { enrolled, fields ->
      val target = if (enrolled) selected else available
      target.add(offering(fields, enrolled, hasSeats))
    }
    check(selected.isNotEmpty() || available.isNotEmpty()) { "该批次未返回可识别的课程记录" }
    return Courses(available, selected)
  }

  private fun offering(fields: Map<Int, String>, selected: Boolean, hasSeats: Boolean): Offering {
    fun text(index: Int): String {
      val value = fields[index].orEmpty()
      return if ('<' in value || '&' in value) Jsoup.parseBodyFragment(value).text() else value
    }
    fun lines(index: Int) = br.split(fields[index].orEmpty()).map { it.trim() }.dropLastWhile { it.isEmpty() }
    val name = text(1)
    val code = text(if (selected) 22 else 12)
    check(name.isNotBlank() && code.isNotBlank()) { "选课详情解析错误，课程名称或课程号缺失" }
    val teacher = text(if (selected) 10 else 7)
    val sequence = if (selected) "" else text(24)
    val kind = text(if (selected) 12 else 3)
    val credits = text(4)
    val weeks = lines(if (selected) 5 else 8)
    val times = lines(if (selected) 6 else 9)
    val rooms = lines(if (selected) 9 else 10)
    val meetings = times.mapIndexedNotNull { i, value ->
      val match = clock.matchEntire(value) ?: return@mapIndexedNotNull null
      val first = match.groupValues[2].toInt()
      val last = match.groupValues[3].toIntOrNull() ?: first
      if (first !in 1..14 || last !in first..14) return@mapIndexedNotNull null
      val range = when (weeks.size) {
        1 -> weeks.first()
        times.size -> weeks[i]
        else -> return@mapIndexedNotNull null
      }.removeSuffix("周").replace("，", ",")
      if (!range.matches(Regex("""\d+(?:-\d+)?(?:,\d+(?:-\d+)?)*"""))) return@mapIndexedNotNull null
      if (range.split(',').any {
          val start = it.substringBefore('-').toIntOrNull() ?: 0
          val end = it.substringAfter('-').toIntOrNull() ?: 0
          start !in 1..30 || end !in start..30
        }) return@mapIndexedNotNull null
      val room = when (rooms.size) { 1 -> rooms.first(); times.size -> rooms[i]; else -> "" }
      TimetableCourse(name, match.groupValues[1], "$first-${last}节", room, "${range}周", teacher,
        code, sequence, kind, credits)
    }
    return Offering(name, code, sequence, teacher, credits, kind, if (selected) "" else text(19),
      weeks.joinToString("\n"), times.joinToString("\n"), rooms.joinToString("\n"), meetings,
      fields[if (selected) 0 else 11].orEmpty(),
      if (selected || !hasSeats) null else text(5).toIntOrNull()?.takeIf { it >= 0 })
  }
}
