package com.acme.broken

import com.anjunar.scalaee.cdi.context.Dependent
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import com.anjunar.scalaee.cdi.spi.{DefinitionException, DeploymentException}

// AP0 fixture, an application with the deployment problems and definition errors of check 11 (architecture document
// 17.4). Its bootstrap must fail with every one of them listed.

trait Engine
@Dependent class Car(val engine: Engine) // unsatisfied: no Engine bean

trait Wheel
@Dependent class FrontWheel extends Wheel
@Dependent class BackWheel  extends Wheel
@Dependent class Axle(val wheel: Wheel) // ambiguous: two Wheel beans

@Singleton class Chicken(val egg: Egg) // a cycle of pseudo-scoped beans
@Dependent class Egg(val chicken: Chicken)

@Dependent class TwoDoors(val doors: Int): // two @Inject constructors
  @Inject def this(name: String) = this(name.length)
  @Inject def this(open: Boolean) = this(if open then 1 else 0)

@Singleton object Factory:
  @Produces def anything: List[?] = Nil // a producer with a wildcard in its result type

@Dependent class Frozen:
  @Inject val wheel: Wheel = new FrontWheel // @Inject on a val

object Broken:
  def main(args: Array[String]): Unit =
    try
      SeContainerInitializer().initialize().close()
      println("C11 unexpected: the container started")
    catch
      case e: DeploymentException => e.problems.foreach(p => println("C11 " + p.render))
      case e: DefinitionException => e.problems.foreach(p => println("C11 (definition only) " + p.render))
