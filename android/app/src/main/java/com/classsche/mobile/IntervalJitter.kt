package com.classsche.mobile

import kotlin.random.Random

/** Draw once per polling cycle. Calendar reminders never use this clock. */
internal object IntervalJitter {
  fun next(interval: Long): Long {
    require(interval > 0)
    val spread = interval / 5
    return interval + Random.nextLong(-spread, spread + 1)
  }
}
