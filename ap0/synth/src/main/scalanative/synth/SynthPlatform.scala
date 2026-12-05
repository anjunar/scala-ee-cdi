package synth

import scala.scalanative.runtime.GC

/** The heap in use after a collection (17.5): Scala Native's GC reports it; java.lang.Runtime has no totalMemory there. */
object SynthPlatform:
  def usedHeap(): Long =
    System.gc()
    GC.getUsedHeapSize().toLong
