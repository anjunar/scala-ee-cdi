package synth

/** The heap in use after a collection (17.5). */
object SynthPlatform:
  def usedHeap(): Long =
    val rt = java.lang.Runtime.getRuntime
    System.gc()
    rt.totalMemory() - rt.freeMemory()
