package com.anjunar.scalaee.cdi.spi

/** Wraps an instance the application created in a proxy whose calls run method interceptors, `@AroundInvoke`, and then
  * the member on that instance (S §23.8, architecture document 9.6). Decorators and lifecycle interceptors do not apply.
  * The container provides it as a built-in `@Dependent` bean with qualifier `@Default`, injected into producer method
  * parameters only (a definition error elsewhere), and through `BeanManager.createInterceptionFactory`. An instance is
  * neither reusable nor safe to share between threads.
  *
  * {{{
  * @Produces @RequestScoped
  * def greeting(factory: InterceptionFactory[Greeting]): Greeting =
  *   factory.configure().add(Traced())
  *   factory.createInterceptedInstance(PlainGreeting())
  * }}}
  *
  * The proxy is Scala EE Reflection's delegating proxy with the instance as its fixed target, generated at build time.
  * `T` therefore needs a registered proxy shape that implements it: a trait's own, or a class's class proxy. A
  * normal-scoped producer of `T` registers it (as above), so does a decorator's `@Delegate` of `T`, a scope or
  * interceptor binding on `T`'s class, or the build setting `cdiProxyShapes`; without one the deployment fails (C207).
  */
trait InterceptionFactory[T]:

  /** Kept for CDI's ergonomics; returns this factory and changes nothing. Scala EE Reflection generates no proxy for a
    * type with a public `final` member, a trait's or a class's (a call to it would not reach the proxy), so such a `T`
    * fails the deployment (C207) and there is nothing left to loosen (S §23.8).
    */
  def ignoreFinalMethods(): InterceptionFactory[T]

  /** The annotated type of `T`: its interceptor bindings, type-level and per member, select the interceptors of each
    * member. Every call returns the same configurator.
    */
  def configure(): AnnotatedTypeConfigurator[T]

  /** The proxy of `instance`: a call of a member of `T` runs the member's interceptors, then the member on `instance`.
    * Callable once; a second call throws `IllegalStateException`. Throws `UnproxyableResolutionException` if no proxy of
    * `T` is registered, which the bootstrap of an application reports first (C207).
    */
  def createInterceptedInstance(instance: T): T
