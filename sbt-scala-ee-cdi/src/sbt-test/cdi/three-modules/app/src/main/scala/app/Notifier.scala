package app

import com.anjunar.scalaee.cdi.inject.Singleton
import lib1.Sender

@Singleton class Notifier(sender: Sender):
  def announce(message: String): String = sender.send(message)

object Main:
  def main(args: Array[String]): Unit = ()
