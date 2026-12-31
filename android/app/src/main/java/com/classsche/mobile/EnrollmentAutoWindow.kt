package com.classsche.mobile

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.*
import com.classsche.mobile.EnrollmentEntry.Courses
import com.classsche.mobile.EnrollmentEntry.Offering
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Worker waits for a single official action. No JavascriptInterface, form replay or custom POST. */
internal class EnrollmentAutoWindow(
  private val context: Context,
  private val client: CampusDataClient,
  private val batch: EnrollmentEntry.Batch,
  private val load: (WebView, String) -> Unit = ::loadEnrollmentPage,
  private val valid: () -> Boolean
) : EnrollmentAutomation.School {
  private val handler = Handler(Looper.getMainLooper())
  private val url = requireNotNull(batch.detailUrl())
  private fun script(id: Int) = context.resources.openRawResource(id).bufferedReader().use { it.readText() }
  private val act = script(R.raw.enrollment_target)
  private val auto = script(R.raw.enrollment_auto)
  private val dialog = script(R.raw.enrollment_confirm)

  @Volatile var failure: String? = null
    private set

  override fun read(): Courses {
    check(valid())
    return client.fetchCourses(batch)
  }

  @SuppressLint("SetJavaScriptEnabled")
  override fun click(snapshot: Courses, item: Offering, drop: Boolean, target: Offering): Boolean {
    check(valid() && Looper.myLooper() != Looper.getMainLooper())
    val args = JSONObject().put("id", item.schoolId).put("code", item.code).put("drop", drop)
      .put("confirmationPattern", EnrollmentAutomation.confirmationPattern(drop))
      .put("targetId", target.schoolId).put("targetCode", target.code)
      .put("selected", JSONArray(snapshot.selected.map { listOf(it.schoolId, it.code) }))
    val completed = CountDownLatch(1)
    val closed = AtomicBoolean()
    failure = null
    var success = false
    var web: WebView? = null
    fun live() = !closed.get() && valid()
    fun finish(ok: Boolean, reason: String = "unknown") {
      if (!ok && !closed.get()) failure = EnrollmentResponse.reason(reason)
      if (!closed.compareAndSet(false, true)) return
      success = ok
      handler.post { web?.stopLoading(); web?.destroy(); web = null }
      completed.countDown()
    }
    handler.post {
      runCatching {
        check(live())
        val view = WebView(context.applicationContext)
        web = view
        var started = false
        var confirmed = false
        fun checkDialog() {
          if (!live() || view.url != url || confirmed) return
          val pattern = JSONObject.quote(EnrollmentAutomation.confirmationPattern(drop))
          view.evaluateJavascript("($dialog)($pattern)") { result ->
            when (result) {
              "\"confirmed\"" -> confirmed = true
              "\"none\"" -> Unit
              else -> finish(false)
            }
          }
        }
        fun monitor() {
          if (!live()) return
          view.evaluateJavascript(EnrollmentResponse.PROBE) { raw ->
            if (!live()) return@evaluateJavascript
            val state = raw.trim('"')
            when (state) {
              "pending" -> handler.postDelayed({ monitor() }, 300)
              "accepted", "reloaded" -> finish(true)
              "idle" -> {
                checkDialog()
                handler.postDelayed({ monitor() }, 300)
              }
              else -> finish(false, state)
            }
          }
        }
        view.settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          cacheMode = WebSettings.LOAD_NO_CACHE
          allowContentAccess = false
          allowFileAccess = false
          setSupportMultipleWindows(true)
          javaScriptCanOpenWindowsAutomatically = true
        }
        view.layout(0, 0, 1080, 1800)
        view.webChromeClient = object : WebChromeClient() {
          override fun onJsConfirm(v: WebView, origin: String, message: String, result: JsResult): Boolean {
            if (started && !confirmed && live() && EnrollmentResponse.samePage(origin, v.url, url) &&
              EnrollmentAutomation.ordinaryConfirmation(message, drop)) {
              confirmed = true
              result.confirm()
            } else { result.cancel(); finish(false, "confirm") }
            return true
          }
          override fun onJsAlert(v: WebView, origin: String, message: String, result: JsResult): Boolean {
            result.confirm()
            // The school can use different alert text for the same response.
            // Its JSON flag and the subsequent list read decide the outcome.
            if (!started || v.url != url) finish(false, "redirect")
            return true
          }
          override fun onJsPrompt(v: WebView, origin: String, m: String, d: String?, result: JsPromptResult): Boolean {
            result.cancel(); finish(false); return true
          }
          override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, result: Message): Boolean {
            finish(false)
            return false
          }
        }
        view.webViewClient = object : WebViewClient() {
          override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            if (r.url.scheme == "https" && r.url.host == "bkjw.njust.edu.cn" && r.url.port in listOf(-1, 443)) return false
            finish(false)
            return true
          }
          override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
            if (r.isForMainFrame) finish(false, "load")
          }
          override fun onFormResubmission(v: WebView, no: Message, yes: Message) { no.sendToTarget(); finish(false) }
          override fun onPageFinished(v: WebView, address: String) {
            if (!live() || address != url || v.url != url) return finish(false, "redirect")
            if (started) return
            started = true
            v.evaluateJavascript("($auto)(($act),$args)") { raw ->
              when (raw.trim('"')) {
                "confirmed" -> { confirmed = true; monitor() }
                "opened" -> monitor()
                "unknown" -> finish(false, "confirm")
                "redirect" -> finish(false, "redirect")
                else -> finish(false, "error")
              }
            }
          }
        }
        load(view, url)
      }.onFailure { finish(false, "load") }
    }
    try {
      if (!completed.await(60, TimeUnit.SECONDS)) finish(false, "timeout")
      return success
    } finally {
      finish(false)
    }
  }
}
