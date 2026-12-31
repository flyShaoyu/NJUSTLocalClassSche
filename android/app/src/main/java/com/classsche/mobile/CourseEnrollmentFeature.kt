package com.classsche.mobile

import org.json.JSONObject

/** Manual actions and authorized background tasks use the school's own controls. */
internal object CourseEnrollmentFeature {
  const val PAGE = "enrollment"
  const val PREVIEW = "enrollment-preview"
  val localActions = setOf("enrollment.batches", "enrollment.courses", "enrollment.preview", "enrollment.watch")
  const val TITLE = "选课 / 抢课"
  const val UNAVAILABLE_MESSAGE = "请在选课页面手动操作"
  const val browseEnabled = true
  fun status(): JSONObject = JSONObject()
    .put("enabled", true)
    .put("browseEnabled", browseEnabled)
    .put("submissionEnabled", false)
    .put("manualActions", true)
    .put("state", "official_page")
    .put("readOnlyEntry", true)
    .put("title", TITLE)

  fun unavailable(): JSONObject = JSONObject().put("ok", false)
    .put("code", "FEATURE_DISABLED").put("error", UNAVAILABLE_MESSAGE)
}
