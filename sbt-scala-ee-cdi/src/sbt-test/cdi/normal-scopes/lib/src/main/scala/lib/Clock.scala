package lib

import com.anjunar.scalaee.cdi.context.ApplicationScoped

trait Clock:
  def now: Long

/** Final, so no class proxy: its client proxy implements `Clock`, the shape this module registers. */
@ApplicationScoped final class SystemClock extends Clock:
  def now: Long = 42L
