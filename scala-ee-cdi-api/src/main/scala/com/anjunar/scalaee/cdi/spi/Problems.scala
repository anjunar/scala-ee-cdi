package com.anjunar.scalaee.cdi.spi

/** Severity of a [[Diagnostic]]. */
enum Severity:
  case Error, Warning, Info

/** One finding of the bootstrap or of `cdiValidate` (architecture document 12.5): a stable code (`C1xx` definition
  * errors, `C2xx` deployment problems, `C3xx` warnings), the subject (a bean class, member or injection point by full
  * name) and a message that says what to do.
  */
final case class Diagnostic(code: String, severity: Severity, subject: String, message: String):
  def render: String = code + " " + severity.toString.toLowerCase + " " + subject + ": " + message

/** Definition errors (S §2 to §9, 3.3): properties of single bean classes, reported by every module's validation. */
final class DefinitionException(val problems: Seq[Diagnostic])
    extends RuntimeException(problems.map(_.render).mkString("definition errors:\n  ", "\n  ", ""))

/** Deployment problems (S §5.2, 3.3), with every problem found, each with its code (11.6). Definition errors found in
  * the same bootstrap are listed too.
  */
final class DeploymentException(val problems: Seq[Diagnostic])
    extends RuntimeException(problems.map(_.render).mkString("deployment problems:\n  ", "\n  ", ""))
