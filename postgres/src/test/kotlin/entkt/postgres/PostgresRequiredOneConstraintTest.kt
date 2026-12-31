package entkt.postgres

import entkt.migrations.MigrationOp
import entkt.migrations.DatabaseSchema
import entkt.migrations.SchemaDiffer
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.DriverTransactionResult
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.RequiredOneConstraint
import entkt.runtime.result.TransactionFailureState
import entkt.schema.ColumnUniqueIndex
import entkt.schema.FieldType
import entkt.schema.OnDelete
import org.postgresql.util.PSQLException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostgresRequiredOneConstraintTest {
  private val dataSource = SharedPostgres.dataSource

  private val users = EntitySchema(
    "required_users", "id", IdStrategy.EXPLICIT,
    listOf(ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true)),
    emptyMap(),
    requiredOneConstraints = listOf(
      RequiredOneConstraint("profile", "required_profiles", "owner_id"),
      RequiredOneConstraint("settings", "required_settings", "user_id"),
    ),
  )

  private fun child(table: String, column: String) = EntitySchema(
    table, "id", IdStrategy.EXPLICIT,
    listOf(
      ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
      ColumnMetadata(
        column, FieldType.LONG, isNullable = false, uniqueIndex = ColumnUniqueIndex(),
        foreignKey = ForeignKeyRef(users.tableName, "id", OnDelete.CASCADE),
      ),
    ),
    emptyMap(),
  )

  private val profiles = child("required_profiles", "owner_id")
  private val settings = child("required_settings", "user_id")
  private val schemas = listOf(users, profiles, settings)

  private fun execute(vararg statements: String) {
    dataSource.connection.use { connection ->
      connection.createStatement().use { statement ->
        statements.forEach { statement.execute(it) }
      }
    }
  }

  @BeforeTest
  fun resetTables() {
    execute("DROP TABLE IF EXISTS required_profiles, required_settings, required_users CASCADE")
  }

  private fun registeredDriver(): PostgresDriver {
    PostgresTables.create(dataSource, schemas)

    return PostgresDriver(dataSource).also { it.registerAll(schemas) }
  }

  private fun createUser(driver: DatabaseDriver, id: Long = 1L) {
    assertIs<DriverTransactionResult.Success<*>>(driver.withTransaction { tx ->
      // Transaction-scoped generated clients register the same metadata
      // and repositories check the capability on the transaction driver.
      tx.registerAll(schemas)
      tx.checkRequiredOneConstraintsSupported(users)
      tx.insert(users.tableName, mapOf("id" to id))
      tx.insert(profiles.tableName, mapOf("id" to id, "owner_id" to id))
      tx.insert(settings.tableName, mapOf("id" to id, "user_id" to id))
    })
  }

  private fun assertConstraintRejection(result: DriverTransactionResult<*>) {
    val failure = assertIs<DriverTransactionResult.Failed>(result)
    assertEquals(TransactionFailureState.NotCommitted, failure.transactionState)
    assertEquals("23503", assertIs<PSQLException>(failure.exception).sqlState)
  }

  private fun assertNoDrift() {
    val desired = DatabaseSchema.fromEntitySchemas(schemas, PostgresDialect())
    val actual = PostgresIntrospector(dataSource).introspect(schemas.map { it.tableName }.toSet())
    val diff = SchemaDiffer().diff(desired, actual)
    assertTrue(diff.ops.isEmpty(), "unexpected automatic operations: ${diff.ops}")
    assertTrue(diff.manual.isEmpty(), "unexpected manual operations: ${diff.manual}")
  }

  @Test
  fun `multiple required relationships are created once, in either table order`() {
    PostgresTables.create(dataSource, schemas)
    PostgresTables.create(dataSource, schemas.reversed())
    assertNoDrift()
  }

  @Test
  fun `migration DDL creates the unique targets before adding reverse constraints`() {
    val desired = DatabaseSchema.fromEntitySchemas(schemas, PostgresDialect())
    val operations = SchemaDiffer().diff(desired, DatabaseSchema(emptyMap())).ops
    val firstForeignKey = operations.indexOfFirst { it is MigrationOp.AddForeignKey }
    assertTrue(operations.indexOfLast { it is MigrationOp.AddIndex } < firstForeignKey)
    execute(*operations.flatMap { PostgresSqlRenderer().render(it) }.toTypedArray())

    assertNoDrift()
    createUser(registeredDriver())
  }

  @Test
  fun `user and required children can be created in one transaction`() {
    val driver = registeredDriver()
    createUser(driver)
    assertNotNull(driver.byId(users.tableName, 1L))
    assertNotNull(driver.byId(profiles.tableName, 1L))
    assertNotNull(driver.byId(settings.tableName, 1L))
  }

  @Test
  fun `missing even one required child rejects commit and rolls back all writes`() {
    val driver = registeredDriver()
    var blockCompleted = false
    val result = driver.withTransaction { tx ->
      tx.insert(users.tableName, mapOf("id" to 1L))
      tx.insert(profiles.tableName, mapOf("id" to 1L, "owner_id" to 1L))
      blockCompleted = true
    }
    assertTrue(blockCompleted, "the presence check must be deferred until commit")
    assertConstraintRejection(result)
    assertNull(driver.byId(users.tableName, 1L))
    assertNull(driver.byId(profiles.tableName, 1L))
  }

  @Test
  fun `autocommit cannot leave a user without its required children`() {
    val driver = registeredDriver()
    val error = assertFailsWith<PSQLException> { driver.insert(users.tableName, mapOf("id" to 1L)) }
    assertEquals("23503", error.sqlState)
    assertNull(driver.byId(users.tableName, 1L))
  }

  @Test
  fun `deleting only a required child rejects commit`() {
    val driver = registeredDriver()
    createUser(driver)
    assertConstraintRejection(driver.withTransaction { tx -> tx.delete(profiles.tableName, 1L) })
    assertNotNull(driver.byId(profiles.tableName, 1L))
  }

  @Test
  fun `a required child can be replaced inside one transaction`() {
    val driver = registeredDriver()
    createUser(driver)
    assertIs<DriverTransactionResult.Success<*>>(driver.withTransaction { tx ->
      tx.delete(profiles.tableName, 1L)
      tx.insert(profiles.tableName, mapOf("id" to 2L, "owner_id" to 1L))
    })
    assertNull(driver.byId(profiles.tableName, 1L))
    assertEquals(1L, driver.byId(profiles.tableName, 2L)?.get("owner_id"))
  }

  @Test
  fun `reassigning a child cannot leave its previous owner without one`() {
    val driver = registeredDriver()
    createUser(driver, 1L)
    createUser(driver, 2L)
    assertConstraintRejection(driver.withTransaction { tx ->
      tx.delete(profiles.tableName, 1L)
      tx.update(profiles.tableName, 2L, mapOf("owner_id" to 1L))
    })
    assertEquals(1L, driver.byId(profiles.tableName, 1L)?.get("owner_id"))
    assertEquals(2L, driver.byId(profiles.tableName, 2L)?.get("owner_id"))
  }

  @Test
  fun `deleting the owner and cascading its children satisfies requiredness`() {
    val driver = registeredDriver()
    createUser(driver)
    assertTrue(driver.delete(users.tableName, 1L))
    assertNull(driver.byId(users.tableName, 1L))
    assertNull(driver.byId(profiles.tableName, 1L))
    assertNull(driver.byId(settings.tableName, 1L))
  }

}
