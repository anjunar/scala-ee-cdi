package lib

/** A base class of this library, which requests no proxy itself. Classes of another module that extend it get their
  * class proxies there, from the members this module's build manifest records (RR-29).
  */
class Ledger:
  def label(): String = "ledger"
