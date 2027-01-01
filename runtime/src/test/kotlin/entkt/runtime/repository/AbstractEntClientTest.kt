@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.repository

import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.DriverTransactionResult
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.IsolationLevel
import entkt.runtime.driver.NoopDriver
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping
import entkt.runtime.mutation.RelationshipLocking
import entkt.runtime.mutation.TransactionRequirement
import entkt.runtime.mutation.UpdateConsistency
import entkt.runtime.privacy.PrivacyEvaluation
import entkt.runtime.privacy.TestViewer
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.privacyEvaluation
import entkt.runtime.query.EntInterceptorsConfig
import entkt.runtime.result.ClientTransactionBinding
import entkt.runtime.result.RootOperationInsideTransactionException
import entkt.runtime.result.TransactionResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class AbstractEntClientTest {
  private val widgetSchema = EntitySchema("widgets", "id", IdStrategy.AUTO_LONG, emptyList(), emptyMap())

  /** A root driver that records the schemas registered on it and runs a transaction on a second driver. */
  private class RecordingDriver : DatabaseDriver by NoopDriver {
    private val transactionDriver = object : DatabaseDriver by NoopDriver {
      override val inTransaction: Boolean = true
    }
    val registeredSchemaLists = mutableListOf<List<EntitySchema>>()

    override val inTransaction: Boolean = false

    override fun registerAll(schemas: List<EntitySchema>) {
      registeredSchemaLists += schemas
    }

    override fun <Result> withTransaction(
      isolation: IsolationLevel?,
      block: (DatabaseDriver) -> Result,
    ): DriverTransactionResult<Result> = DriverTransactionResult.Success(block(transactionDriver))
  }

  private class Client(
    driver: DatabaseDriver,
    schemas: List<EntitySchema>,
    transactionBinding: ClientTransactionBinding,
    entityInterceptors: EntInterceptorsConfig<TestViewer> = EntInterceptorsConfig(),
  ) : AbstractEntClient<TestViewer, AbstractEntClientTest.Client>(
    driver = driver,
    schemas = schemas,
    transactionRequirement = TransactionRequirement.Optional,
    transactionBinding = transactionBinding,
    defaultUpdateConsistency = UpdateConsistency.Pessimistic,
    defaultRelationshipLocking = RelationshipLocking.Canonical,
    entityInterceptors = entityInterceptors,
  ) {
    val registeredDriver: DatabaseDriver get() = driver

    override fun buildTransactionClient(
      transactionDriver: DatabaseDriver,
      transactionBinding: ClientTransactionBinding,
    ): Client = Client(transactionDriver, emptyList(), transactionBinding)

    override fun <Entity : EntEntity<*>> evaluate(
      entity: EntityMapping<Entity>,
      viewerContext: ViewerContext<TestViewer>,
      entities: List<Entity>,
    ): PrivacyEvaluation<Entity> = privacyEvaluation(entities)
  }

  @Test
  fun `a client registers its schemas once when it is built and keeps what it was given`() {
    val driver = RecordingDriver()
    val entityInterceptors = EntInterceptorsConfig<TestViewer>()

    val rootBinding = ClientTransactionBinding.forRootClient(driver)

    val client = Client(driver, listOf(widgetSchema), rootBinding, entityInterceptors)

    assertEquals(listOf(listOf(widgetSchema)), driver.registeredSchemaLists)
    assertSame(driver, client.registeredDriver)
    assertSame(entityInterceptors, client.entityInterceptors)
    assertEquals(UpdateConsistency.Pessimistic, client.defaultUpdateConsistency)
    assertEquals(RelationshipLocking.Canonical, client.defaultRelationshipLocking)
  }

  @Test
  fun `withTransaction runs the block with a client on the transaction's driver`() {
    val driver = RecordingDriver()
    val root = Client(driver, emptyList(), ClientTransactionBinding.forRootClient(driver))

    val result = root.withTransaction { transaction ->
      transaction.checkReadExecution()
      assertFailsWith<RootOperationInsideTransactionException> { root.checkReadExecution() }
      transaction.registeredDriver.inTransaction
    }

    assertEquals(TransactionResult.Success(true), result)
    root.checkReadExecution()
  }
}
