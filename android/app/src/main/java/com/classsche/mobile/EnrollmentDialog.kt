package com.classsche.mobile

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Message
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject

internal fun loadEnrollmentPage(view: WebView, url: String) {
  view.loadUrl(url, mapOf("Referer" to UniversityEndpoints.COURSE_ENROLLMENT))
}

/** Dedicated school WebView. No bridge, guessed submission URLs, or automatic form replay. */
internal class EnrollmentDialog(
  private val activity: AppCompatActivity,
  private val action: CampusDataClient.SchoolAction,
  private val load: (WebView, String) -> Unit = ::loadEnrollmentPage,
  private val closed: (Boolean) -> Unit
) {
  private val item = action.item
  private val label = if (action.drop) "退课" else "选课"
  private val frame = FrameLayout(activity)
  private val warning = TextView(activity).apply {
    setBackgroundColor(Color.rgb(255, 247, 226))
    setTextColor(Color.rgb(133, 79, 23))
    setPadding(dp(10), dp(8), dp(10), dp(8))
    text = "退课后会释放名额，可能无法重新选回。请确认要退选这个教学班。"
  }
  private val status = TextView(activity).apply {
    setTextColor(Color.rgb(81, 111, 140))
    text = "正在核对教务页面上的教学班…"
  }
  private val dialog = AlertDialog.Builder(activity).setTitle(label + " · " + item.name)
    .setNegativeButton("取消", null).setPositiveButton("确认" + label, null).create()
  private var started = false
  private var checking = false
  private var announced = false
  private val timer = android.os.Handler(android.os.Looper.getMainLooper())
  private fun waiting(value: Boolean) {
    checking = value
    dialog.setCancelable(!value)
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
      isEnabled = !value
      text = if (value) "等待教务响应" else "关闭并核对"
    }
  }

  private fun complete(message: String) {
    if (!dialog.isShowing) return
    timer.removeCallbacksAndMessages(null)
    waiting(false)
    status.text = message
  }

  private fun probe(deadline: Long) {
    if (!checking || !dialog.isShowing) return
    if (android.os.SystemClock.elapsedRealtime() >= deadline) {
      complete("教务响应超时，结果未知。请关闭并核对已选列表，避免重复提交。")
      return
    }
    main.evaluateJavascript(EnrollmentResponse.PROBE) { raw ->
      if (!checking || !dialog.isShowing) return@evaluateJavascript
      val state = raw.trim('"')
      when (state) {
        "idle" -> {
          if (confirmed) return@evaluateJavascript complete("未检测到提交，请在教务网站核对。")
          main.evaluateJavascript("($confirmScript)($pattern)") { result ->
            if (checking && dialog.isShowing) {
              when (result.trim('"')) {
                "confirmed" -> { confirmed = true; timer.postDelayed({ probe(deadline) }, 350) }
                "none" -> timer.postDelayed({ probe(deadline) }, 350)
                else -> complete("出现额外选项，请在教务网站核对并处理。")
              }
            }
          }
        }
        "pending" -> {
          status.text = "已确认，正在等待教务系统返回结果…"
          timer.postDelayed({ probe(deadline) }, 350)
        }
        "accepted" -> complete("教务已接受请求，请关闭并核对已选列表。")
        "reloaded" -> complete("教务页面已刷新，请关闭并核对已选列表。")
        else -> complete(EnrollmentResponse.reason(state) ?: "无法确认结果，请核对已选列表。")
      }
    }
  }
  private var confirmed = false
  private val pattern = JSONObject.quote(EnrollmentAutomation.confirmationPattern(action.drop))
  private val confirmScript = activity.resources.openRawResource(R.raw.enrollment_confirm).bufferedReader().use { it.readText() }
  private val script = activity.resources.openRawResource(R.raw.enrollment_target).bufferedReader().use { it.readText() }
  private val main = browser()
  private fun dp(n: Int) = (activity.resources.displayMetrics.density * n).toInt()

  fun show() {
    val content = LinearLayout(activity).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(18), dp(6), dp(18), 0)
      addView(TextView(activity).apply {
        text = listOf(item.code, item.teacher, item.group, item.weeks, item.times, item.rooms)
          .filter(String::isNotBlank).joinToString("  ")
        setTextColor(Color.rgb(62, 80, 103))
        maxLines = 6
      })
      if (action.drop) addView(warning)
      addView(status)
      addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 1))
    }
    frame.addView(main)
    frame.visibility = View.INVISIBLE
    dialog.setView(content)
    dialog.setOnDismissListener {
      timer.removeCallbacksAndMessages(null)
      main.stopLoading()
      frame.removeAllViews()
      main.destroy()
      closed(started)
    }
    dialog.setCanceledOnTouchOutside(false)
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
      isEnabled = false
      setOnClickListener {
        if (started || main.url != action.url) return@setOnClickListener
        isEnabled = false
        started = true
        visibility = View.GONE
        warning.visibility = View.GONE
        waiting(true)
        status.text = "正在提交，请稍候…"
        frame.post { evaluate(true) }
      }
    }
    load(main, action.url)
  }

  fun dismiss() = dialog.dismiss()

  private fun evaluate(activate: Boolean) {
    if (!dialog.isShowing) return
    if (main.url != action.url) return complete("页面已跳转，请重新读取批次。")
    val args = listOf(JSONObject.quote(item.schoolId), JSONObject.quote(item.code), action.drop, activate, pattern)
    main.evaluateJavascript("($script)(" + args.joinToString(",") + ")") { raw ->
      if (!dialog.isShowing || main.url != action.url || started != activate) return@evaluateJavascript
      val result = runCatching { JSONArray("[$raw]").optString(0) }.getOrDefault("")
      when (result) {
        "ready", "dropOnly" -> {
          if (result == "dropOnly") warning.text = "可选列表中没有这个教学班或已无法选入。退课后可能无法重新选回，确定退课吗？"
          status.text = if (action.drop) "" else "请核对课程和上课时间。确认后将调用校方选课按钮。"
          dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
        }
        "unknown", "redirect" -> complete(EnrollmentResponse.reason(result).orEmpty())
        "confirmed", "opened" -> if (!announced && checking) {
          confirmed = result == "confirmed"
          probe(android.os.SystemClock.elapsedRealtime() + UniversityEndpoints.READ_TIMEOUT_MS)
        }
        else -> complete(result.takeIf { it.isNotBlank() && it != "null" } ?: "未能核对校方页面，请关闭并检查已选列表")
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun browser(): WebView = WebView(activity).apply {
    settings.apply {
      javaScriptEnabled = true
      domStorageEnabled = true
      allowFileAccess = false
      allowContentAccess = false
      cacheMode = WebSettings.LOAD_NO_CACHE
      useWideViewPort = true
      loadWithOverviewMode = true
      builtInZoomControls = true
      displayZoomControls = false
      setSupportMultipleWindows(true)
      javaScriptCanOpenWindowsAutomatically = false
    }
    webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        return uri.scheme != "https" || uri.host != "bkjw.njust.edu.cn" || uri.port !in listOf(-1,443)
      }
      override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
      }
      override fun onPageFinished(view: WebView, url: String) {
        if (!dialog.isShowing) return
        when {
          started && announced -> Unit
          started -> complete(if (url != action.url) "教务页面已跳转，请检查登录和选课时间。" else "教务页面已刷新，请关闭并核对已选列表。")
          url != action.url -> status.text = "教务页面已跳转，请检查登录和选课时间。"
          else -> evaluate(false)
        }
      }
      override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) complete("教务页面加载失败，" + error.description)
      }
      override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) = dontResend.sendToTarget()
    }
    webChromeClient = object : WebChromeClient() {
      override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
        if (!started || view.url != action.url || !dialog.isShowing) { result.cancel(); return true }
        announced = true
        complete("教务提示 · " + message.take(180) + "\n请关闭并核对已选列表。")
        result.confirm()
        return true
      }
      // Only the single ordinary prompt in the validated click is handled by enrollment_target.
      override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
        result.cancel()
        complete("遇到额外确认，请在教务网站核对并处理。")
        return true
      }
      override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean =
        onJsConfirm(view, url, message, result)

      override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        complete("校方要求打开新窗口，请在教务网站核对并处理。")
        return false
      }
    }
  }
}
