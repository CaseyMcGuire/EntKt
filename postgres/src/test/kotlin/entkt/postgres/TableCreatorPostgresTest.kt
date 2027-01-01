package entkt.postgres

import entkt.migrations.DatabaseSchema
import entkt.migrations.MigrationOp
import entkt.migrations.SchemaDiffer
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.schema.ColumnUniqueIndex
import entkt.schema.FieldType
import entkt.schema.OnDelete
import org.postgresql.ds.PGSimpleDataSource
import org.postgresql.util.PSQLException
import javax.sql.DataSource
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

// Two tables that reference each other, so neither can be created with its foreign key inline.
private val CREATOR_USERS = EntitySchema(
  tableName = "creator_users",
  idColumnName = "id",
  idStrategy = IdStrategy.AUTO_LONG,
  columns = listOf(
    ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
    ColumnMetadata("email", FieldType.STRING, isNullable = false, uniqueIndex = ColumnUniqueIndex()),
    ColumnMetadata(
      "pinned_post_id",
      FieldType.LONG,
      isNullable = true,
      foreignKey = ForeignKeyRef("creator_posts", "id", OnDelete.SET_NULL),
    ),
  ),
  edgeNameToEdgeMetadata = emptyMap(),
)

private val CREATOR_POSTS = EntitySchema(
  tableName = "creator_posts",
  idColumnName = "id",
  idStrategy = IdStrategy.AUTO_LONG,
  columns = listOf(
    ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
    ColumnMetadata(
      "author_id",
      FieldType.LONG,
      isNullable = false,
      foreignKey = ForeignKeyRef("creator_users", "id", OnDelete.CASCADE),
    ),
  ),
  edgeNameToEdgeMetadata = emptyMap(),
)

class TableCreatorPostgresTest {
  private val dataSource: DataSource = SharedPostgres.dataSource
  private val schemas = listOf(CREATOR_POSTS, CREATOR_USERS)

  private fun execute(sql: String) {
    dataSource.connection.use { connection ->
      connection.createStatement().use { statement -> statement.execute(sql) }
    }
  }

  private fun creatorAccounts(emailIndexName: String?): EntitySchema =
    EntitySchema(
      tableName = "creator_accounts",
      idColumnName = "id",
      idStrategy = IdStrategy.AUTO_LONG,
      columns = listOf(
        ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
        ColumnMetadata("email", FieldType.STRING, isNullable = false, uniqueIndex = ColumnUniqueIndex(emailIndexName)),
      ),
      edgeNameToEdgeMetadata = emptyMap(),
    )

  private fun dropTables() {
    execute("DROP TABLE IF EXISTS creator_posts, creator_users CASCADE")
  }

  @Test
  fun `creates tables that match the schemas, and a second call changes nothing`() {
    dropTables()
    PostgresTables.create(dataSource, schemas)
    PostgresTables.create(dataSource, schemas)

    val dialect = PostgresDialect()
    val desired = DatabaseSchema.fromEntitySchemas(schemas, dialect)
    val current = PostgresIntrospector(dataSource, dialect).introspect(desired.tables.keys)
    val diff = SchemaDiffer().diff(desired, current)
    assertEquals(emptyList(), diff.ops + diff.manual)

    val driver = PostgresDriver(dataSource)
    driver.registerAll(schemas)
    val user = driver.insert("creator_users", mapOf("email" to "a@example.com"))
    val post = driver.insert("creator_posts", mapOf("author_id" to user["id"]))
    assertNotNull(post["id"])
  }

  @Test
  fun `a column's unique index is created under its declared name, and any other name is a change`() {
    execute("DROP TABLE IF EXISTS creator_accounts CASCADE")
    val dialect = PostgresDialect()
    PostgresTables.create(dataSource, listOf(creatorAccounts(emailIndexName = "creator_accounts_email_key")))

    val indexNames = dataSource.connection.use { connection ->
      connection.createStatement().use { statement ->
        statement.executeQuery("SELECT indexname FROM pg_indexes WHERE tablename = 'creator_accounts'").use { rows ->
          buildList {
            while (rows.next()) {
              add(rows.getString(1))
            }
          }
        }
      }
    }
    assertEquals(setOf("creator_accounts_pkey", "creator_accounts_email_key"), indexNames.toSet())

    val current = PostgresIntrospector(dataSource, dialect).introspect(setOf("creator_accounts"))
    val sameName = DatabaseSchema.fromEntitySchemas(
      listOf(creatorAccounts(emailIndexName = "creator_accounts_email_key")),
      dialect,
    )
    val unnamed = DatabaseSchema.fromEntitySchemas(listOf(creatorAccounts(emailIndexName = null)), dialect)
    val otherName = DatabaseSchema.fromEntitySchemas(
      listOf(creatorAccounts(emailIndexName = "accounts_email")),
      dialect,
    )
    val sameNameDiff = SchemaDiffer().diff(sameName, current)
    val unnamedDiff = SchemaDiffer().diff(unnamed, current)
    val otherNameDiff = SchemaDiffer().diff(otherName, current)

    assertEquals(emptyList(), sameNameDiff.ops + sameNameDiff.manual)
    assertEquals(
      listOf("idx_creator_accounts_email_unique"),
      unnamedDiff.ops.filterIsInstance<MigrationOp.AddIndex>().map { it.index.name },
    )
    assertEquals(
      listOf("creator_accounts_email_key"),
      unnamedDiff.manual.filterIsInstance<MigrationOp.DropIndex>().map { it.name },
    )
    assertEquals(
      listOf("accounts_email"),
      otherNameDiff.ops.filterIsInstance<MigrationOp.AddIndex>().map { it.index.name },
    )
    assertEquals(
      listOf("creator_accounts_email_key"),
      otherNameDiff.manual.filterIsInstance<MigrationOp.DropIndex>().map { it.name },
    )
  }

  @Test
  fun `tables are created and read back in the connection's schema when it is not public`() {
    dropTables()
    execute("DROP SCHEMA IF EXISTS creator_tenant CASCADE")
    execute("CREATE SCHEMA creator_tenant")
    val sharedDataSource = dataSource as PGSimpleDataSource
    val tenantDataSource = PGSimpleDataSource().apply {
      setURL(sharedDataSource.getURL())
      user = sharedDataSource.user
      password = sharedDataSource.password
      currentSchema = "creator_tenant"
    }

    PostgresTables.create(tenantDataSource, schemas)
    PostgresTables.create(tenantDataSource, schemas)

    val dialect = PostgresDialect()
    val desired = DatabaseSchema.fromEntitySchemas(schemas, dialect)
    val tenantTables = PostgresIntrospector(tenantDataSource, dialect).introspect(desired.tables.keys)
    val publicTables = PostgresIntrospector(dataSource, dialect).introspect(desired.tables.keys)
    val diff = SchemaDiffer().diff(desired, tenantTables)
    assertEquals(emptyList(), diff.ops + diff.manual)
    assertEquals(emptySet(), publicTables.tables.keys)
  }

  @Test
  fun `a failing statement leaves no table behind`() {
    dropTables()

    // creator_posts references creator_users, which is not in the list.
    assertFailsWith<PSQLException> {
      PostgresTables.create(dataSource, listOf(CREATOR_POSTS))
    }

    val created = dataSource.connection.use { connection ->
      connection.createStatement().use { statement ->
        statement.executeQuery("SELECT to_regclass('creator_posts') IS NOT NULL").use { rows ->
          rows.next()
          rows.getBoolean(1)
        }
      }
    }
    assertFalse(created)
  }

  @Test
  fun `fails when a table that exists differs from its schema`() {
    dropTables()
    execute("CREATE TABLE creator_users (id bigserial PRIMARY KEY)")

    val error = assertFailsWith<IllegalStateException> {
      PostgresTables.create(dataSource, schemas)
    }

    assertContains(error.message!!, "creator_users.email")
  }
}
