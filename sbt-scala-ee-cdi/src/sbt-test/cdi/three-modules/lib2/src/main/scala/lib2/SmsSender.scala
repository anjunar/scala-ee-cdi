package lib2

import com.anjunar.scalaee.cdi.inject.Singleton
import lib1.Sender

@Singleton class SmsSender extends Sender:
  def send(message: String): String = "sms: " + message
