package broken

import com.anjunar.scalaee.cdi.inject.Singleton
import lib.SystemClock

@Singleton class NeedsClass(clock: SystemClock):
  def now: Long = clock.now
