package entkt.runtime.result

import entkt.query.EntktInternal

/**
 * Execution-local guard shared by generated clients backed by one root driver.
 *
 * The state is thread-local because EntKt's transaction API is synchronous:
 * unrelated work on other threads must remain usable while a transaction is
 * open. If a future suspending transaction API allows thread migration, it must
 * provide an equivalent coroutine-context propagation mechanism.
 */
@EntktInternal
class TransactionExecutionGuard {
  private val active = ThreadLocal<TransactionExecutionToken?>()

  fun enterTransaction(): TransactionExecutionToken {
    if (active.get() != null) throw NestedTransactionUnsupportedException()
    return TransactionExecutionToken().also(active::set)
  }

  fun exitTransaction(token: TransactionExecutionToken) {
    check(active.get() === token) {
      "EntKt transaction execution guard exited by a different transaction"
    }
    active.remove()
  }

  fun checkClientOperation(token: TransactionExecutionToken?) {
    val current = active.get() ?: return
    if (token !== current) throw RootOperationInsideTransactionException()
  }
}
