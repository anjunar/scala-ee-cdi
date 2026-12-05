package synth

import scala.scalajs.js

/** The heap in use on Node.js (17.5): V8's heapUsed, after a collection when node runs with --expose-gc. */
object SynthPlatform:
  def usedHeap(): Long =
    if js.typeOf(js.Dynamic.global.gc) == "function" then js.Dynamic.global.gc()
    js.Dynamic.global.process.memoryUsage().heapUsed.asInstanceOf[Double].toLong
