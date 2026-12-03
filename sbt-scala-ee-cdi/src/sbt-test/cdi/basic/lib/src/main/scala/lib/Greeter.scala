package lib

import com.anjunar.scalaee.cdi.inject.Singleton

@Singleton class Greeter:
  def greet(name: String): String = "Hello, " + name
