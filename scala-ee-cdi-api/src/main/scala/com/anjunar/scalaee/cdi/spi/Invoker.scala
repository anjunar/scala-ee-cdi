package com.anjunar.scalaee.cdi.spi

// Method invokers (S ch. 10 and 22; architecture document 10.6): a framework that is not compiled against the
// application calls the application's methods through them. CDI 4.1's `Object[]` and `null` become `Seq[Any]` and
// `Option`; the call itself goes through Scala EE Reflection's dispatchers, never through `java.lang.reflect`.

/** Invokes the target method of a target bean indirectly (S §10.2): built by a portable extension during the
  * bootstrap with `ProcessManagedBean.createInvoker`, stored, and called at run time. The call is made on the instance,
  * so a call on a contextual reference is a business method invocation, intercepted and decorated as a direct call
  * would be. Thread-safe; whether concurrent calls of the target method are safe depends on the bean.
  */
trait Invoker[T, R]:

  /** Calls the target method on `instance` with `arguments`, by position (S §10.2.1). The instance is a contextual
    * reference of the target bean or an object of its class; `None`, CDI's `null`, is allowed only where the invoker
    * looks the instance up (`withInstanceLookup`), and is an `IllegalArgumentException` otherwise, as is an instance on
    * which the target method cannot be called. `arguments` has an element for every parameter, also for a parameter
    * the invoker looks up, whose element is ignored: fewer elements are an `IllegalArgumentException`, more are
    * ignored; an argument of the wrong class is Reflection's `ArgumentTypeException`. The target method's result is
    * returned, `()` for a `Unit` method; its exception propagates unchanged.
    */
  def invoke(instance: Option[T], arguments: Seq[Any]): R

/** Configures and builds an [[Invoker]] (S §10.3, §22.2), obtained from `ProcessManagedBean.createInvoker` and used
  * during the bootstrap.
  */
trait InvokerBuilder[I]:

  /** The invoker ignores the instance it is given and calls the target method on a contextual reference of the target
    * bean (S §10.3.1); a `@Dependent` instance is created for the call and destroyed after it.
    */
  def withInstanceLookup(): InvokerBuilder[I]

  /** The invoker ignores the argument at `position` and passes the bean that typesafe resolution finds for the
    * parameter's type and qualifiers (S §10.3.1). The bean is resolved when the deployment is validated: an
    * unsatisfied or ambiguous dependency is a deployment problem (C201, C202). A `@Dependent` instance is destroyed
    * after the call, or, for a target method whose result is a `scala.concurrent.Future`, when the future completes.
    * @throws IllegalArgumentException if `position` is not the position of a parameter
    */
  def withArgumentLookup(position: Int): InvokerBuilder[I]

  /** The invoker. A target method or target bean that an invoker cannot call is a deployment problem (C208, S §10.1,
    * §22.1); its invoker then throws `IllegalStateException`.
    * @throws IllegalStateException if the deployment was already validated
    */
  def build(): I
