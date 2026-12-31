package com.classsche.mobile

/** Result of the school's own jQuery callback. Only a subsequent list read can verify enrollment. */
internal object EnrollmentResponse {
  fun samePage(origin: String, page: String?, expected: String): Boolean =
    page == expected && (origin == expected || origin.trimEnd('/') == UniversityEndpoints.ORIGIN)

  const val PROBE = "window.__classscheResult || (window.__classscheActed ? 'idle' : 'reloaded')"
  fun reason(state: String): String? = when (state) {
    "timeout" -> "教务提交超时，结果未知"
    "invalid" -> "教务返回格式异常，可能需要重新登录"
    "http-0" -> "教务请求未完成，请检查网络或登录状态"
    "error" -> "教务网页脚本异常，未能完成提交"
    "session" -> "教务会话或选课批次失效，请重新读取"
    "rejected" -> "教务未接受本次操作，请查看校方提示"
    "idle" -> "未检测到提交，请检查是否有待确认的校方弹窗"
    "unknown" -> "遇到额外确认或选项，已暂停，请手动处理"
    "load" -> "教务页面加载失败"
    "confirm" -> "校方确认框与当前操作不一致，请手动处理"
    "redirect" -> "教务页面跳转异常，请检查登录状态"
    else -> if (state.matches(Regex("http-[1-5][0-9]{2}"))) "教务提交返回 HTTP " + state.removePrefix("http-") else null
  }
}
