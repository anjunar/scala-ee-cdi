package com.anjunar.scalaee.cdi.tests

import scala.concurrent.ExecutionContext
import scala.util.{Failure, Success}

/** The test program of `scala-ee-cdi-tests` (architecture document 18.3): the conformance suite (lines `S ...`), the
  * negative suite (lines `N ...`) and the checks of the test kit (lines `K ...`), the same lines on the JVM, in a native
  * image and on Scala Native; exit code 1 when a check fails. The expected output is `scala-ee-cdi-tests/expected.txt`,
  * which `scripts/verify-ap0.sh` compares; on Scala.js `expected-js.txt` (phase C6 M2: four checks that need a second
  * thread have single-threaded counterparts there). The conformance suite completes in a future: on Scala.js its
  * asynchronous groups run after its synchronous checks (TestPlatform).
  */
object Suite:

  def main(args: Array[String]): Unit =
    ConformanceSuite.run().onComplete {
      case Failure(e) =>
        e.printStackTrace()
        TestPlatform.exit(1)
      case Success(conformance) =>
        conformance.foreach((_, line) => println(line))
        val negative = NegativeSuite.run()
        negative.foreach((_, line) => println(line))
        val testkit = TestKitSuite.run()
        testkit.foreach((_, line) => println(line))
        val failedS = conformance.count(!_._1)
        val failedN = negative.count(!_._1)
        val failedK = testkit.count(!_._1)
        println(
          "T summary conformance=" + conformance.size + " failed=" + failedS + " negative=" + negative.size + " failed=" + failedN +
            " testkit=" + testkit.size + " failed=" + failedK
        )
        System.out.flush()
        if failedS + failedN + failedK > 0 then TestPlatform.exit(1)
    }(using ExecutionContext.parasitic)
