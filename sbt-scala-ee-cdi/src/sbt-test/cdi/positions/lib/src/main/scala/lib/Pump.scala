package lib

import com.anjunar.scalaee.cdi.context.Dependent

trait Hose

// A bean of the library whose dependency only the application could satisfy: its problem is the application's, and its
// position is in the library's sources.
@Dependent class Pump(val hose: Hose)
