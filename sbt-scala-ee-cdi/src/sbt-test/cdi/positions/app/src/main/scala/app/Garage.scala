package app

import com.anjunar.scalaee.cdi.context.Dependent
import com.anjunar.scalaee.cdi.inject.Inject

trait Engine
trait Fuel

@Dependent class Garage:
  def park(count: Int): Unit = ()
  // The initializer method is the second `park`: the subject names its parameter, which picks this overload.
  @Inject def park(engine: Engine): Unit = ()
  @Inject var tank: Fuel = null

@Dependent class Workshop(val pump: lib.Pump)
