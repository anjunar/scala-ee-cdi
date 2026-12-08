package com.anjunar.scalaee.cdi.spi

import com.anjunar.scalaee.cdi.event.TransactionPhase
import com.anjunar.scalaee.reflection.annotation.reflect

/** The transactions that transactional observers wait for (S §9.4.5; architecture document 8.4, ADR-C10). The container
  * has no transactions of its own: the integration that owns them, such as Scala EE ORM's CDI module, declares one bean
  * of this type. When an event is fired while [[isActive]] answers `true`, each of its observers whose `during` is not
  * `InProgress` is registered with [[register]] instead of being notified with the others. Without such a bean, or
  * without an active transaction, such an observer is notified at once, as the specification says for an event fired
  * outside a transaction.
  *
  * The bean is looked up once, on the first event that has a transactional observer; any scope will do, a normal scope
  * through its client proxy. More than one bean of this type is a deployment problem (C209).
  */
@reflect trait TransactionServices:

  /** Whether a transaction is active on the calling thread, one that can take a registration. Asked once per event that
    * has a transactional observer, when the event is fired.
    */
  def isActive: Boolean

  /** Registers `notify` with the active transaction, to be called once in `phase`, which is never `InProgress`:
    *
    *   - `BeforeCompletion`: before the transaction commits;
    *   - `AfterSuccess`: after it committed;
    *   - `AfterFailure`: after it rolled back;
    *   - `AfterCompletion`: after either.
    *
    * An outcome the transaction cannot know, a commit whose answer was lost, calls only the `AfterCompletion`
    * registrations. The registrations of one phase are called in the order they were made, which within one event is
    * the observers' order (S §9.5.2). Called only while [[isActive]] answered `true` on this thread. `notify` throws
    * nothing that is not fatal: the container catches and logs the failure of a transactional observer (S §9.5).
    */
  def register(phase: TransactionPhase, notify: () => Unit): Unit
