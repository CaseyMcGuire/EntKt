package entkt.runtime.result

import entkt.query.EntktInternal

/**
 * Tracks, per thread, whether a transaction of this driver is open, so that a call on the root
 * client inside it can be rejected. Per thread, because other threads must stay usable.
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
