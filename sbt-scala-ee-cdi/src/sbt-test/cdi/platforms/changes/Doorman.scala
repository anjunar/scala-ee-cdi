package app

import com.anjunar.scalaee.cdi.context.Dependent

trait Bell

// No bean of type Bell: an unsatisfied dependency (C201), a deployment problem on every platform.
@Dependent class Doorman(bell: Bell)
