package com.classsche.mobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Legacy reminders stay read-only. Only a separately authorized plan can change enrollment. */
internal object EnrollmentWatch {
  private var manual = false
  private var executing: String? = null
  @Synchronized fun beginManual(): Boolean {
    if (manual || executing != null) return false
    manual = true
    return true
  }
  @Synchronized fun endManual() { manual = false }
  const val OPEN_TASKS = "open_enrollment_watch"
  private const val JOB = 74320
  private const val CHANNEL = "course_vacancies"
  private const val INTERVAL = 15 * 60_000L
  private fun prefs(c: Context) = c.getSharedPreferences("enrollment_watch_v1", Context.MODE_PRIVATE)
  private fun owner(c: Context) = java.util.UUID.nameUUIDFromBytes(CredentialStore.username(c).toByteArray()).toString()
  private fun active(t: JSONObject) = t.optString("state") in listOf("waiting", "ready")
  private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
  private fun canNotify(c: Context) = manager(c).areNotificationsEnabled() &&
    manager(c).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

  private fun read(c: Context): MutableList<JSONObject> {
    val p = prefs(c)
    if (p.getString("owner", null) != owner(c)) return mutableListOf()
    val items = JSONArray(p.getString("tasks", "[]"))
    return MutableList(items.length()) { items.getJSONObject(it) }
  }

  @Synchronized fun reset(c: Context) {
    prefs(c).edit().clear().apply()
    c.getSystemService(JobScheduler::class.java).cancel(JOB)
    manager(c).cancel(JOB)
  }

  private fun schedule(c: Context, items: List<JSONObject>) {
    val now = System.currentTimeMillis()
    val interval = IntervalJitter.next(INTERVAL)
    val delay = items.filter(::active).minOfOrNull {
      EnrollmentWatchPolicy.nextDelay(it.optLong("start"), it.getLong("end"), it.optLong("checked"), now, interval)
    } ?: return
    val job = JobInfo.Builder(JOB, ComponentName(c, EnrollmentWatchService::class.java))
      .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
      .setMinimumLatency(delay).build()
    check(c.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS) { "系统未接受选课任务" }
  }

  @Synchronized fun scheduleNext(c: Context) {
    schedule(c, read(c))
  }

  private fun persist(c: Context, items: List<JSONObject>, limit: Double, checkpoint: Boolean = false, reschedule: Boolean = false) {
    val scheduler = c.getSystemService(JobScheduler::class.java)
    if (!checkpoint && items.any(::active) && (reschedule || scheduler.getPendingJob(JOB) == null)) schedule(c, items)
    val editor = prefs(c).edit().putString("owner", owner(c)).putString("tasks", JSONArray(items).toString())
      .putString("limit", limit.toString()).putLong("revision", System.nanoTime())
    if (checkpoint) check(editor.commit()) else editor.apply()
    if (!checkpoint && items.none(::active)) scheduler.cancel(JOB)
    if (items.isEmpty()) manager(c).cancel(JOB)
  }

  private fun limit(c: Context): Double = if (prefs(c).getString("owner", null) == owner(c))
    prefs(c).getString("limit", "0")?.toDoubleOrNull() ?: 0.0 else 0.0

  @Synchronized fun status(c: Context) = JSONObject().put("items", JSONArray(read(c).onEach {
    if (it.getString("id") == executing) it.put("state", "running").put("reason", "正在核对教务结果")
  })).put("automatic", true)
    .put("limit", limit(c)).put("notify", canNotify(c))

  @Synchronized fun edit(c: Context, client: CampusDataClient, input: JSONObject): JSONObject {
    val op = input.getString("op")
    if (op == "list") return status(c)
    check(executing == null) { "正在执行自动任务，请稍后再修改" }
    val items = read(c)
    var cap = limit(c)
    val id = input.optString("id")
    val position = items.indexOfFirst { it.getString("id") == id }
    var notices = emptyList<String>()
    when (op) {
      "add", "auto" -> {
        val automatic = op == "auto"
        check(position < 0) { "该教学班已在任务中" }
        val (batch, courses, item) = client.watchTarget(input.getInt("index"), id, automatic)
        val start = EnrollmentWatchPolicy.timestamp(input.optString("start")) ?: error("请选择开始时间")
        val end = EnrollmentWatchPolicy.timestamp(input.optString("end")) ?: error("请选择结束时间")
        check(end > start && end > System.currentTimeMillis()) { "结束时间须晚于开始时间和当前时间" }
        val task = JSONObject().put("id", id).put("batch", batch.watchKey).put("term", batch.term)
          .put("label", batch.label).put("code", item.code).put("name", item.name).put("teacher", item.teacher)
          .put("times", item.times).put("rooms", item.rooms).put("start", start).put("end", end).put("state", "waiting")
          .put("weeks", item.weeks).put("reason", "等待检查").put("seats", item.seats)
        if (automatic) {
          check(input.optBoolean("confirmed")) { "请确认自动任务" }
          val slot = input.getInt("slot")
          check(slot in 1..3 && items.none { it.optInt("slot") == slot }) { "该列表已有任务，请先移除旧任务" }
          task.put("slot", slot)
          val keys = input.getJSONArray("targets")
          val ids = List(keys.length()) { keys.getString(it) }
          check(ids.firstOrNull() == id && ids.distinct().size == ids.size) { "备选教学班无效" }
          fun key(row: EnrollmentEntry.Offering) = EnrollmentWatchPolicy.sectionKey(batch.term, row)
          fun describe(row: EnrollmentEntry.Offering): JSONObject {
            check(row.schoolId.matches(Regex("[a-zA-Z0-9_-]{1,100}"))) { "无法核对教学班编号" }
            return JSONObject().put("id", key(row)).put("name", row.name).put("code", row.code)
              .put("teacher", row.teacher).put("times", row.times).put("weeks", row.weeks).put("rooms", row.rooms)
          }
          val selected = courses.selected.map { courses.section(it, true) }
          val source = input.optString("source")
          if (source.isNotEmpty()) {
            check(items.none { it.optJSONObject("source")?.optString("id") == source && it.optString("state") != "done" }) {
              "另一列表也要退这门课，请更换原课"
            }
            val old = selected.singleOrNull { key(it) == source } ?: error("请重新核对原课")
            task.put("source", describe(old))
          }
          val options = ids.map { option ->
            val row = courses.available.singleOrNull { key(it) == option } ?: error("备选教学班已变化")
            check(row.seats != null && selected.none { key(it) == option }) { "已选或余量未知，请调整备选班" }
            check(selected.none { it.code == row.code && key(it) != source }) { "已选同课程号，请指定要退的原课" }
            describe(row).put("seats", row.seats)
          }
          task.put("targets", JSONArray(options)).put("reason", "等待自动检查")
        }
        items.add(task)
        notices = evaluate(items, batch, courses, cap)
      }
      "limit" -> {
        cap = input.getDouble("limit")
        require(cap.isFinite() && cap in 0.0..999.0) { "学分上限无效" }
        for (item in items.filter(::active)) waitForCheck(item)
      }
      else -> {
        check(position >= 0) { "任务已变化，请重新打开" }
        val task = items[position]
        when (op) {
          "remove" -> items.removeAt(position)
          "pause" -> task.put("state", "paused").put("reason", "已手动暂停")
          "resume" -> {
            check(task.getLong("end") > System.currentTimeMillis()) { "该批次已结束" }
            waitForCheck(task)
          }
          "up" -> {
            if (position > 0) items.add(position - 1, items.removeAt(position))
          }
          else -> error("未知的任务操作")
        }
        if (op != "resume") for (item in items.filter(::active)) {
          if (item.getString("code") == task.getString("code") && item.getString("batch") == task.getString("batch")) waitForCheck(item)
        }
      }
    }
    persist(c, items, cap, reschedule = true)
    notify(c, notices)
    return status(c)
  }

  private fun waitForCheck(item: JSONObject) {
    item.put("state", "waiting").put("reason", "等待下次检查").remove("checked")
  }

  private fun evaluate(items: List<JSONObject>, batch: EnrollmentEntry.Batch,
                       courses: EnrollmentEntry.Courses, limit: Double): List<String> {
    val notices = mutableListOf<String>()
    val preferred = mutableSetOf<String>()
    val available = courses.available.groupBy { EnrollmentWatchPolicy.sectionKey(batch.term, it) }
    val now = System.currentTimeMillis()
    val schoolOpen = now >= (EnrollmentWatchPolicy.timestamp(batch.start) ?: Long.MAX_VALUE) &&
      now < (EnrollmentWatchPolicy.timestamp(batch.end) ?: Long.MIN_VALUE)
    for (item in items) {
      if (!active(item) || item.getString("batch") != batch.watchKey || item.optLong("start") > now) continue
      if (item.has("start") && !schoolOpen) continue
      val targets = item.optJSONArray("targets") ?: JSONArray().put(item)
      if (now < item.getLong("end")) for (index in 0 until targets.length()) {
        val record = targets.getJSONObject(index)
        val row = available[record.getString("id")]?.singleOrNull() ?: continue
        if (record.has("weeks")) {
          val current = listOf(row.teacher, row.weeks, row.times, row.rooms).joinToString(" · ")
          val initial = listOf("teacher", "weeks", "times", "rooms").joinToString(" · ") { record.optString(it) }
          if (current != record.optString("lastSchedule", initial)) notices.add(row.name + " 排课变化 · " + current)
          // Never replace the original details the user authorized for automatic selection.
          record.put("lastSchedule", current)
        }
        val seats = row.seats ?: continue
        if (record.has("seats") && record.getInt("seats") != seats) {
          notices.add(row.name + " · " + row.teacher + " 余量 " + record.getInt("seats") + " → " + seats)
        }
        record.put("seats", seats)
      }
      if (item.has("targets")) continue
      val code = item.getString("code")
      val target = available[item.getString("id")]?.singleOrNull()
      val decision = if (item.getLong("end") <= System.currentTimeMillis())
        EnrollmentWatchPolicy.Decision("paused", "批次已结束，提醒已停止")
      else EnrollmentWatchPolicy.assess(target, code, courses, limit, code in preferred)
      if (decision.state == "ready") preferred.add(code)
      if (decision.state != item.optString("state") && decision.state != "waiting") {
        notices.add(listOf(item.getString("name"), item.optString("teacher"), decision.reason).filter { it.isNotBlank() }.joinToString(" · "))
      }
      item.put("state", decision.state).put("reason", decision.reason).put("checked", System.currentTimeMillis())
    }
    return notices
  }

  @Synchronized fun observe(c: Context, batch: EnrollmentEntry.Batch, courses: EnrollmentEntry.Courses) {
    val items = read(c)
    if (executing != null) return
    val notices = selectedChanges(c, batch, courses).toMutableList()
    if (items.any { active(it) && it.getString("batch") == batch.watchKey }) {
      notices.addAll(evaluate(items, batch, courses, limit(c)))
      persist(c, items, limit(c))
    }
    notify(c, notices)
  }

  // Only fresh, parsed lists are compared. Keep each account and school category separate.
  private fun selectedChanges(c: Context, batch: EnrollmentEntry.Batch, courses: EnrollmentEntry.Courses): List<String> {
    val key = "selected." + owner(c) + "." + batch.watchKey
    val before = prefs(c).getString(key, null)?.let { JSONObject(it) }
    val after = JSONObject()
    for (row in courses.selected) {
      val fingerprint = listOf(row.code, row.schoolId, row.name, row.teacher, row.times, row.weeks, row.rooms).joinToString("\u0000")
      after.put(java.util.UUID.nameUUIDFromBytes(fingerprint.toByteArray()).toString(), row.name + " · " + row.teacher)
    }
    prefs(c).edit().putString(key, after.toString()).apply()
    if (before == null) return emptyList()
    val added = after.keys().asSequence().filterNot { before.has(it) }.map { "已选新增 · " + after.getString(it) }
    val removed = before.keys().asSequence().filterNot { after.has(it) }.map { "已选移除 · " + before.getString(it) }
    return (added + removed).toList()
  }

  private fun notify(c: Context, messages: List<String>) {
    if (messages.isEmpty() || !canNotify(c)) return
    val manager = manager(c)
    manager.createNotificationChannel(NotificationChannel(CHANNEL, "选课变化与余量提醒", NotificationManager.IMPORTANCE_DEFAULT))
    val intent = Intent(c, CampusToolsActivity::class.java).putExtra(CampusToolsActivity.EXTRA_PAGE, CourseEnrollmentFeature.PAGE)
      .putExtra(OPEN_TASKS, true)
    val pending = PendingIntent.getActivity(c, JOB, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val style = NotificationCompat.InboxStyle()
    messages.distinct().take(6).forEach { style.addLine(it) }
    val notification = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_home_course_search)
      .setContentTitle("选课动态").setContentText(messages.first()).setStyle(style)
      .setContentIntent(pending).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build()
    runCatching { manager.notify(JOB, notification) }
  }

  // Keep monitor boundaries outside poll's try/finally. ART rejects the nested
  // monitor exits generated for inline synchronized blocks with non-local returns.
  @Synchronized private fun snapshot(c: Context) =
    Poll(read(c), prefs(c).getLong("revision", 0), owner(c), limit(c))

  @Synchronized private fun beginAction(c: Context, poll: Poll, task: JSONObject, allowed: () -> Boolean) {
    check(allowed() && !manual && executing == null)
    // Never replay after process death, even if the school accepted the last request.
    task.put("state", "paused").put("reason", "操作中断，请先核对原课与新课，再决定是否恢复")
    persist(c, poll.items, poll.cap, checkpoint = true)
    poll.version = prefs(c).getLong("revision", 0)
    executing = task.getString("id")
  }

  @Synchronized private fun endAction() { executing = null }

  @Synchronized private fun savePoll(c: Context, poll: Poll, valid: () -> Boolean,
                                    messages: List<String>, checkpoint: Boolean): Boolean {
    if (!valid()) return false
    persist(c, poll.items, poll.cap, checkpoint)
    poll.version = prefs(c).getLong("revision", 0)
    notify(c, messages)
    return true
  }

  fun poll(c: Context, running: () -> Boolean) {
    val poll = snapshot(c)
    val items = poll.items
    val cap = poll.cap
    fun valid() = running() && poll.version == prefs(c).getLong("revision", 0) && owner(c) == poll.account
    if (!valid()) return
    val messages = mutableListOf<String>()
    val now = System.currentTimeMillis()
    fun pause(tasks: List<JSONObject>, reason: String) {
      for (item in tasks) item.put("state", "paused").put("reason", reason).put("checked", now)
      if (tasks.isNotEmpty()) messages.add(reason)
    }
    pause(items.filter { active(it) && it.getLong("end") <= now }, "批次已结束，任务已停止")
    // JobScheduler controls the interval. Only skip a batch just checked in the foreground.
    val due = items.filter { active(it) && now >= it.optLong("start") && now - it.optLong("checked") >= 60_000L }
    if (due.isNotEmpty()) {
      val client = CampusDataClient(logger = { _, _, _ -> })
      try {
        val batches = client.fetchBatches()
        val grouped = linkedMapOf<EnrollmentEntry.Batch, MutableList<JSONObject>>()
        for (task in due) {
          val batch = if (!task.has("start")) batches.singleOrNull { it.watchKey == task.getString("batch") }
          else EnrollmentWatchPolicy.openBatch(batches, task.getString("term"), task.getString("label"),
            task.getLong("start"), task.getLong("end"), now)
          if (batch != null) {
            task.put("batch", batch.watchKey)
            grouped.getOrPut(batch) { mutableListOf() }.add(task)
          } else if (task.has("start")) {
            val reason = "暂未找到唯一开放的同学期、同类别批次，等待下次检查"
            if (task.optString("reason") != reason) messages.add(task.getString("name") + " · " + reason)
            task.put("state", "waiting").put("reason", reason).put("checked", now)
          } else pause(listOf(task), "原选课批次不可用，任务已暂停")
        }
        for ((batch, tasks) in grouped) {
          if (!valid()) return
          var courses = client.fetchCourses(batch)
          if (!valid()) return
          messages.addAll(selectedChanges(c, batch, courses))
          messages.addAll(evaluate(tasks.filter { it.has("targets") }, batch, courses, cap))
          for (task in tasks.filter { it.has("targets") }) {
            val start = EnrollmentWatchPolicy.timestamp(batch.start)
            val end = EnrollmentWatchPolicy.timestamp(batch.end)
            if (start == null || end == null || (!task.has("start") && end != task.getLong("end"))) {
              pause(listOf(task), "批次时间已变化，请核对后重新创建")
              continue
            }
            if (System.currentTimeMillis() < start) { task.put("checked", now); continue }
            val targets = task.getJSONArray("targets")
            val options = List(targets.length()) { targets.getJSONObject(it) }
            val source = task.optJSONObject("source")
            val plan = EnrollmentAutomation(batch.term, options.map { it.getString("id") }, source?.getString("id"), cap)
            fun allowed() = valid() && System.currentTimeMillis() in
              maxOf(start, task.optLong("start")) until minOf(end, task.getLong("end"))
            var acted = false
            val window by lazy { EnrollmentAutoWindow(c, client, batch, valid = ::allowed) }
            val school = object : EnrollmentAutomation.School {
              override fun read(): EnrollmentEntry.Courses {
                if (acted) courses = window.read()
                return courses
              }
              override fun click(snapshot: EnrollmentEntry.Courses, item: EnrollmentEntry.Offering,
                                 drop: Boolean, target: EnrollmentEntry.Offering): Boolean {
                fun matches(record: JSONObject, row: EnrollmentEntry.Offering) =
                  record.getString("id") == EnrollmentWatchPolicy.sectionKey(batch.term, row) &&
                    record.getString("name") == row.name && record.getString("teacher") == row.teacher &&
                    record.getString("times") == row.times && record.getString("weeks") == row.weeks &&
                    record.getString("rooms") == row.rooms
                check(options.any { matches(it, target) } && (!drop || source != null && matches(source, item)))
                if (!acted) {
                  beginAction(c, poll, task, ::allowed)
                  acted = true
                }
                return window.click(snapshot, item, drop, target)
              }
            }
            try {
              val outcome = plan.run(school)
              val issue = if (acted && outcome.state == "paused") window.failure else null
              val reason = if (issue == null) outcome.reason else outcome.reason + " · " + issue
              task.put("state", outcome.state).put("reason", reason).put("checked", System.currentTimeMillis())
              if (outcome.state != "waiting") messages.add(task.getString("name") + " · " + reason)
              if (acted) {
                if (valid()) messages.addAll(selectedChanges(c, batch, courses))
                // Put a possible lost seat first, even if other tasks succeeded this cycle.
                val urgent = if (outcome.state == "paused") messages.asReversed() else emptyList()
                if (!savePoll(c, poll, ::valid, urgent, checkpoint = true) || outcome.state != "done") return
              }
            } finally {
              if (acted) endAction()
            }
          }
          messages.addAll(evaluate(items.filterNot { it.has("targets") }, batch, courses, cap))
        }
      } catch (e: Exception) {
        pause(due.filter(::active), EnrollmentWatchPolicy.failureReason(e))
      }
    }
    savePoll(c, poll, ::valid, messages, checkpoint = false)
  }

  private class Poll(val items: List<JSONObject>, var version: Long, val account: String, val cap: Double)
}

class EnrollmentWatchService : JobService() {
  private val executor = Executors.newSingleThreadExecutor()
  private val generation = AtomicInteger()
  override fun onStartJob(params: JobParameters): Boolean {
    val ticket = generation.incrementAndGet()
    executor.execute {
      try {
        EnrollmentWatch.poll(this) { ticket == generation.get() }
      } catch (_: Exception) {
        AppDebugLog.append(this, "ENROLLMENT", "FAIL", "无法读取余量提醒任务，请重新检查任务列表")
      } finally {
        if (ticket == generation.get()) {
          jobFinished(params, false)
          runCatching { EnrollmentWatch.scheduleNext(this) }.onFailure {
            AppDebugLog.append(this, "ENROLLMENT", "FAIL", "无法安排下次选课检查，请重新查看任务")
          }
        }
      }
    }
    return true
  }
  override fun onStopJob(params: JobParameters): Boolean {
    generation.incrementAndGet()
    return true
  }
  override fun onDestroy() {
    generation.incrementAndGet()
    executor.shutdownNow()
    super.onDestroy()
  }
}
