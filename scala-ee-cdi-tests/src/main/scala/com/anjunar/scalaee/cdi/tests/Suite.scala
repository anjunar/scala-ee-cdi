package com.anjunar.scalaee.cdi.tests

/** The test program of `scala-ee-cdi-tests` (architecture document 18.3): the conformance suite (lines `S ...`) and the
  * negative suite (lines `N ...`), the same lines on the JVM and in a native image; exit code 1 when a check fails. The
  * expected output is `scala-ee-cdi-tests/expected.txt`, which `scripts/verify-ap0.sh` compares.
  */
object Suite:

  def main(args: Array[String]): Unit =
    val conformance = ConformanceSuite.run()
    conformance.foreach((_, line) => println(line))
    val negative = NegativeSuite.run()
    negative.foreach((_, line) => println(line))
    val failedS = conformance.count(!_._1)
    val failedN = negative.count(!_._1)
    println("T summary conformance=" + conformance.size + " failed=" + failedS + " negative=" + negative.size + " failed=" + failedN)
    System.out.flush()
    if failedS + failedN > 0 then System.exit(1)
