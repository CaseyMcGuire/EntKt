@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.repository

import entkt.query.EntktInternal
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IsolationLevel
import entkt.runtime.mutation.RelationshipLocking
import entkt.runtime.mutation.TransactionRequirement
import entkt.runtime.mutation.UpdateConsistency
import entkt.runtime.mutation.execution.MutationExecutor
import entkt.runtime.query.EntInterceptorsConfig
import entkt.runtime.query.execution.ReadQueryExecutionHost
import entkt.runtime.result.ClientTransactionBinding
import entkt.runtime.result.TransactionResult
import entkt.runtime.result.TransactionScope

/**
 * What every generated `EntClient` shares. The generated client supplies its repositories, the
 * dispatch of LOAD privacy to them, and the client of a transaction.
 *
 * [TransactionClient] is the type a transaction block receives. It has no `withTransaction`, so a
 * nested client transaction does not compile.
 */
@MustUseReturnValues
abstract class AbstractEntClient<Viewer : Any, TransactionClient> @EntktInternal protected constructor(
  driver: DatabaseDriver,
  schemas: List<EntitySchema>,
  transactionRequirement: TransactionRequirement,
  /** The transaction this client runs in, if any. A root client has none. */
  @property:EntktInternal protected val transactionBinding: ClientTransactionBinding,
  /** The update consistency a repository uses when a save names none. */
  @property:EntktInternal val defaultUpdateConsistency: UpdateConsistency,
  /** The relationship locking a repository uses when a save names none. */
  @property:EntktInternal val defaultRelationshipLocking: RelationshipLocking,
  @property:EntktInternal final override val entityInterceptors: EntInterceptorsConfig<Viewer>,
) : ReadQueryExecutionHost<Viewer> {
  /** Registers every schema once, before any repository is built. */
  protected val driver: DatabaseDriver = driver.also { it.registerAll(schemas) }

  /** The one executor that every repository of this client runs its mutations through. */
  @EntktInternal
  val mutationExecutor: MutationExecutor = MutationExecutor(this.driver, transactionRequirement, transactionBinding)

  /** Builds the client of one transaction, bound to the transaction's driver. */
  @EntktInternal
  protected abstract fun buildTransactionClient(
    transactionDriver: DatabaseDriver,
    transactionBinding: ClientTransactionBinding,
  ): TransactionClient

  /**
   * Runs [block] in a transaction and commits when it returns. The block receives the transaction's
   * client. A failure inside it, or `rollback()`, rolls the transaction back.
   */
  fun <Result> withTransaction(
    isolation: IsolationLevel? = null,
    block: TransactionScope.(TransactionClient) -> Result,
  ): TransactionResult<Result> =
    transactionBinding.runTransaction(driver, isolation, ::buildTransactionClient, block)

  final override fun checkReadExecution() {
    transactionBinding.checkClientOperation()
  }
}
