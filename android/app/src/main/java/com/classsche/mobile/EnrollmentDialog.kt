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

/** Dedicated school WebView. No bridge, guessed submission URLs, or automatic form replay. */
internal class EnrollmentDialog(
  private val activity: AppCompatActivity,
  private val action: CampusDataClient.SchoolAction,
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
  private var popup: WebView? = null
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
      main.stopLoading()
      frame.removeAllViews()
      popup?.destroy()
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
        frame.layoutParams = frame.layoutParams.apply {
          height = (activity.resources.displayMetrics.heightPixels * .48).toInt()
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).text = "关闭并核对"
        status.text = "请按教务页面提示操作，结束后关闭并核对结果。"
        frame.post { evaluate(true) }
      }
    }
    main.loadUrl(action.url, mapOf("Referer" to UniversityEndpoints.COURSE_ENROLLMENT))
  }

  fun dismiss() = dialog.dismiss()

  private fun evaluate(activate: Boolean) {
    if (!dialog.isShowing || main.url != action.url) return
    val args = listOf(JSONObject.quote(item.schoolId), JSONObject.quote(item.code), action.drop, activate)
    main.evaluateJavascript("($script)(" + args.joinToString(",") + ")") { raw ->
      if (!dialog.isShowing || main.url != action.url || started != activate) return@evaluateJavascript
      val result = runCatching { JSONArray("[$raw]").optString(0) }.getOrDefault("")
      when (result) {
        "ready", "dropOnly" -> {
          if (result == "dropOnly") warning.text = "可选列表中没有这个教学班或已无法选入。退课后可能无法重新选回，确定退课吗？"
          status.text = if (action.drop) "" else "请核对课程和上课时间。确认后将调用校方选课按钮。"
          dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
        }
        "opened" -> frame.visibility = View.VISIBLE
        else -> status.text = result.takeIf { it.isNotBlank() && it != "null" } ?: "未能核对校方页面，请关闭并检查已选列表"
      }
    }
  }

  @SuppressLint("SetJavaScriptEnabled")
  private fun browser(child: Boolean = false): WebView = WebView(activity).apply {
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
      javaScriptCanOpenWindowsAutomatically = !child
    }
    webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        return uri.scheme != "https" || uri.host != "bkjw.njust.edu.cn" || uri.port !in listOf(-1,443)
      }
      override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
        if (!child) {
          dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
          frame.visibility = View.INVISIBLE
        }
      }
      override fun onPageFinished(view: WebView, url: String) {
        if (!dialog.isShowing || child) return
        when {
          started -> status.text = "教务页面已刷新，请关闭并核对已选列表。"
          url != action.url -> status.text = "教务页面已跳转，请检查登录和选课时间。"
          else -> evaluate(false)
        }
      }
      override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) status.text = "教务页面加载失败，" + error.description
      }
      override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) = dontResend.sendToTarget()
    }
    // Android handles alert, confirm and prompt. Preserve window.opener for school option windows.
    webChromeClient = object : WebChromeClient() {
      override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
        if (child || !started || popup != null || !dialog.isShowing) return false
        val window = browser(true)
        popup = window
        frame.addView(window)
        frame.visibility = View.VISIBLE
        (resultMsg.obj as WebView.WebViewTransport).webView = window
        resultMsg.sendToTarget()
        return true
      }
      override fun onCloseWindow(window: WebView) {
        if (popup !== window) return
        popup = null
        frame.removeView(window)
        window.destroy()
      }
    }
  }
}
