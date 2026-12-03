package lib1

import com.anjunar.scalaee.cdi.inject.Singleton

trait Sender:
  def send(message: String): String

@Singleton class EmailSender extends Sender:
  def send(message: String): String = "mail: " + message
