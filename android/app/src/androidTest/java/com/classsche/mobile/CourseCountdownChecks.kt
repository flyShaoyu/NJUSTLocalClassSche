package com.classsche.mobile

import android.app.Notification
import android.content.Context
import android.content.ContextWrapper
import java.time.LocalDateTime

/** Verifies the actual platform notification payload without sending a notification or screenshots. */
internal object CourseCountdownChecks {
  fun run(context: Context, report: (String) -> Unit) {
    val service = CourseNotificationService()
    ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }.invoke(service, context)
    val build = CourseNotificationService::class.java.getDeclaredMethod("buildOngoingNotification", CourseOccurrence::class.java).apply { isAccessible = true }
    fun notification(start: LocalDateTime): Notification {
      val end = start.plusHours(1)
      val course = TimetableCourse(courseName = "倒计时测试课程", weekday = "星期一", periods = "1-2节", classroom = "测试教室", weeks = "1周", teacher = "")
      return build.invoke(service, CourseOccurrence(course, start.toLocalDate(), 1, 1, 2, start.toLocalTime(), end.toLocalTime())) as Notification
    }
    val upcoming = LocalDateTime.now().plusMinutes(90)
    val before = notification(upcoming)
    check(!before.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
    check(!before.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
    check(Regex("还有(?:89|90)分钟上课$").containsMatchIn(before.extras.getCharSequence(Notification.EXTRA_TEXT).toString()))
    val during = notification(LocalDateTime.now().minusMinutes(1))
    check(!during.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
    check(!during.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
    check(during.extras.getCharSequence(Notification.EXTRA_TITLE).toString().startsWith("正在上课"))
    check(!during.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("分钟上课"))
    report("Course countdown: remaining minutes in the body before class, and in-progress details once class starts.")
  }
}
