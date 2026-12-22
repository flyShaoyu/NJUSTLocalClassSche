package com.classsche.mobile

import org.jsoup.nodes.Document
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal interface EvaluationTransport {
  fun get(url: String): Document
  fun post(url: String, fields: List<Pair<String, String>>, charset: String): Document
}
internal interface EvaluationJournal {
  fun uncertain(key: String): Boolean
  /** Must persist synchronously before any POST is sent. */
  fun markUncertain(key: String)
  fun confirmed(key: String)
}

/** One consumed preview authorizes the listed courses and at most one confirmed-pending retry. */
internal class TeachingEvaluationEngine(
  private val http: EvaluationTransport,
  private val journal: EvaluationJournal,
  private val ensureSession: () -> Unit,
  private val sessionKey: () -> String = { "fixture" },
  private val now: () -> Long = System::currentTimeMillis
) {
  companion object {
    private val busy = AtomicBoolean(false)
  }
  data class Prepared(val course: TeachingEvaluationParser.Course, val fingerprint: String, val choices: List<String>)
  data class Plan(val id: String, val courses: List<Prepared>, val settings: TeachingEvaluationParser.Settings,
    val notices: List<String>, val createdAt: Long, val session: String)
  data class Item(val title: String, val state: String, val message: String, val url: String)
  data class Progress(val stage: String, val done: Int, val total: Int, val title: String = "", val items: List<Item> = emptyList())
  data class Outcome(val items: List<Item>, val stopped: Boolean, val notices: List<String>, val allCompleted: Boolean)
  private data class CourseLists(val courses: Map<String, TeachingEvaluationParser.Course>, val hasBatchConfirmation: Boolean)
  private class SessionChanged : IllegalStateException("登录会话已变化，请重新读取课程后确认")
  @Volatile private var cancelled = false
  @Volatile private var plan: Plan? = null
  fun cancel() { cancelled = true }
  private fun checkCancelled() { if (cancelled || Thread.currentThread().isInterrupted) throw CancellationException("操作已停止，尚未开始的课程没有提交") }
  private fun <T> exclusive(block: () -> T): T {
    check(busy.compareAndSet(false, true)) { "评教操作正在进行，请等待当前操作结束" }
    cancelled = false
    try { return block() } finally { busy.set(false) }
  }

  private fun readCourseLists(
    listUrls: List<String> = emptyList(),
    firstPage: Document? = null,
    onPage: (Int, Int) -> Unit = { _, _ -> }
  ): CourseLists {
    val pages = ArrayDeque(listOf(TeachingEvaluationParser.ENTRY) + listUrls.distinct())
    val visited = mutableSetOf<String>()
    val courses = linkedMapOf<String, TeachingEvaluationParser.Course>()
    var hasBatchConfirmation = false
    while (pages.isNotEmpty()) {
      checkCancelled()
      val url = pages.removeFirst()
      if (!visited.add(url)) continue
      check(visited.size <= 60) { "评教列表页数过多，请在学校网页缩小查询范围" }
      onPage(visited.size, visited.size + pages.size)
      val document = if (visited.size == 1 && firstPage != null) firstPage else http.get(url)
      val list = TeachingEvaluationParser.listing(document)
      hasBatchConfirmation = hasBatchConfirmation || list.hasBatchConfirmation
      list.courses.forEach { course ->
        val previous = courses[course.key]
        if (previous == null || !previous.completed && (course.completed || !previous.explicitlyPending && course.explicitlyPending)) {
          courses[course.key] = course
        }
      }
      list.children.filter { it !in visited && it !in pages }.forEach { pages.add(it) }
    }
    return CourseLists(courses, hasBatchConfirmation)
  }

  fun scan(settings: TeachingEvaluationParser.Settings, progress: (Progress) -> Unit = {}): Plan = exclusive {
    plan = null
    checkCancelled()
    val firstPage = try {
      http.get(TeachingEvaluationParser.ENTRY).also(TeachingEvaluationParser::checkPage)
    } catch (_: CampusLoginRequired) {
      checkCancelled()
      ensureSession()
      checkCancelled()
      http.get(TeachingEvaluationParser.ENTRY)
    }
    val knownCourses = readCourseLists(firstPage = firstPage) { done, total ->
      progress(Progress("正在读取评教列表", done, total))
    }.courses.values
    knownCourses.filter { it.completed }.forEach { journal.confirmed(it.key) }
    val pending = knownCourses.filterNot { it.completed }
    check(pending.size <= 300) { "待评课程超过 300 门，请分批在学校网页处理" }
    val notices = mutableListOf<String>()
    val courses = mutableListOf<Prepared>()
    pending.forEachIndexed { index, course ->
      checkCancelled()
      progress(Progress("正在读取评级选项", index, pending.size, course.title))
      // 旧版待核实记录使用包含评分和操作模式的链接，升级后仍需防止重复提交。
      val previousKey = TeachingEvaluationParser.key(course.url)
      if (journal.uncertain(course.key) || (previousKey != course.key && journal.uncertain(previousKey))) {
        notices.add("${course.title}：上次提交结果待核实，本次不会重复提交；请在学校网页检查")
      } else {
        try {
          val form = TeachingEvaluationParser.form(http.get(course.url), settings)
          courses.add(Prepared(course, form.fingerprint, form.choices))
        } catch (error: Exception) {
          if (error is CancellationException || error is CampusLoginRequired) throw error
          notices.add("${course.title}：${FailureDetails.describe(error)}")
        }
      }
    }
    checkCancelled()
    Plan(UUID.randomUUID().toString(), courses, settings, notices, now(), sessionKey()).also { plan = it }
  }

  fun submit(id: String, progress: (Progress) -> Unit = {}): Outcome = exclusive {
    val current = plan ?: error("没有可提交的预览，请先读取待评课程")
    check(current.id == id && now() - current.createdAt in 0..600000) { "评教预览已过期，请重新读取课程" }
    fun checkSession() { if (current.session != sessionKey()) throw SessionChanged() }
    checkSession()
    plan = null
    val results = linkedMapOf<String, Item>()
    val sent = mutableSetOf<String>()
    val awaitingStatus = mutableSetOf<String>()
    var stopped = false
    val notices = current.notices.toMutableList()
    val listUrls = current.courses.map { it.course.listUrl }

    fun isConfirmed(item: Item?) = item?.state in listOf("success", "skipped")
    fun confirmed(course: TeachingEvaluationParser.Course) {
      journal.confirmed(course.key)
      results[course.key] = if (course.key in sent) Item(course.title, "success", "校方已确认完成", course.listUrl)
      else Item(course.title, "skipped", "校方已标记完成，已跳过", course.listUrl)
    }
    fun visibleResults() = results.values.filter(::isConfirmed)
    fun stopsBatch(error: Exception): Boolean = error is CancellationException || error is InterruptedException ||
      error is CampusLoginRequired || error is SessionChanged

    fun runRound(courses: List<Prepared>, retry: Boolean) {
      for ((index, prepared) in courses.withIndex()) {
        val course = prepared.course
        try {
          checkCancelled()
          checkSession()
          val stage = if (retry) "正在核对补交课程" else "正在检查课程状态"
          progress(Progress(stage, index, courses.size, course.title, visibleResults()))
          val before = TeachingEvaluationParser.listing(http.get(course.listUrl)).courses.find { it.key == course.key }
            ?: error("课程状态解析错误：原列表中已找不到该课程，未发送评价")
          checkSession()
          if (before.completed) {
            confirmed(course)
            continue
          }
          check(!retry || before.explicitlyPending) { "校方列表未明确标为未评，未补交" }
          check(!journal.uncertain(course.key) || retry && course.key in sent) { "上次提交结果待核实，请先在学校网页检查" }
          val form = TeachingEvaluationParser.form(http.get(course.url), current.settings)
          check(form.fingerprint == prepared.fingerprint && form.choices == prepared.choices) { "评价表结构或选项已变化，未发送评价，请重新预览" }
          checkSession()
          checkCancelled()
          journal.markUncertain(course.key)
          sent.add(course.key)
          awaitingStatus.remove(course.key)
          progress(Progress(if (retry) "正在补交评价" else "正在提交评价", index, courses.size, course.title, visibleResults()))
          http.post(form.action, form.fields, form.charset)
          checkSession()
          awaitingStatus.add(course.key)
          results[course.key] = Item(course.title, "uncertain", "校方列表暂未确认完成", course.listUrl)
        } catch (error: Exception) {
          val state = when {
            course.key in sent -> "uncertain"
            error is CancellationException || error is InterruptedException -> "stopped"
            else -> "failed"
          }
          results[course.key] = Item(course.title, state, FailureDetails.describe(error), course.listUrl)
          if (stopsBatch(error)) {
            stopped = true
            return
          }
        }
      }
    }

    fun reconcile(stage: String): CourseLists? {
      if (stopped || cancelled) return null
      return try {
        checkSession()
        val full = readCourseLists(listUrls) { done, total ->
          checkSession()
          progress(Progress(stage, done, total, items = visibleResults()))
        }
        checkSession()
        val latest = full.courses.toMutableMap()
        fun confirmCompleted() {
          current.courses.map { it.course }.filter { !isConfirmed(results[it.key]) && latest[it.key]?.completed == true }
            .forEach(::confirmed)
        }
        confirmCompleted()
        val delayed = awaitingStatus.mapNotNull(latest::get).filterNot { it.completed || isConfirmed(results[it.key]) }
        if (delayed.isNotEmpty()) {
          // One shared pause per round, then recheck each affected list once.
          Thread.sleep(700)
          for ((url, courses) in delayed.groupBy { it.listUrl }) {
            checkCancelled()
            checkSession()
            val fresh = TeachingEvaluationParser.listing(http.get(url)).courses.associateBy { it.key }
            checkSession()
            for (course in courses) {
              val updated = fresh[course.key]
              if (updated == null) latest.remove(course.key) else latest[course.key] = updated
            }
          }
          confirmCompleted()
        }
        CourseLists(latest, full.hasBatchConfirmation)
      } catch (error: Exception) {
        if (stopsBatch(error)) stopped = true
        notices.add("${stage}未完成：${FailureDetails.describe(error)}")
        null
      }
    }

    runRound(current.courses, retry = false)
    val reread = reconcile("正在重新读取完整评教列表")
    val retryCourses = current.courses.filter { prepared ->
      !isConfirmed(results[prepared.course.key]) && reread?.courses?.get(prepared.course.key)?.explicitlyPending == true
    }
    if (retryCourses.isNotEmpty()) runRound(retryCourses, retry = true)
    val finalLists = if (retryCourses.isNotEmpty()) reconcile("正在核对补交结果") else reread
    if (finalLists?.hasBatchConfirmation == true && results.values.any(::isConfirmed)) {
      notices.add("校方页面仍显示批次确认按钮，请打开学校网页核对批次状态")
    }
    if (!stopped && !cancelled) {
      val unresolved = current.courses.count { !isConfirmed(results[it.course.key]) }
      if (unresolved > 0) notices.add("本次评教结束，仍有 $unresolved 门未完成或无法核实，请查看逐门结果并在学校网页核对")
    }
    val allCompleted = !stopped && !cancelled && current.courses.isNotEmpty() &&
      finalLists != null && !finalLists.hasBatchConfirmation &&
      finalLists.courses.values.all { it.completed } &&
      current.courses.all { finalLists.courses[it.course.key]?.completed == true }
    Outcome(current.courses.mapNotNull { results[it.course.key] }, stopped || cancelled, notices.distinct(), allCompleted)
  }
}
