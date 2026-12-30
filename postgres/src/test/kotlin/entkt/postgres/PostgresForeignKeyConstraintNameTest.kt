package entkt.postgres

import entkt.migrations.DiffResult
import entkt.migrations.MigrationOp
import entkt.migrations.NormalizedSchema
import entkt.migrations.SchemaDiffer
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.schema.FieldType
import javax.sql.DataSource
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The schema is the source of truth for a foreign key's name: the declared
 * one, or the derived default. A generated migration creates the key under
 * that name and requires a live key to carry it.
 */
class PostgresForeignKeyConstraintNameTest {

  private val dataSource: DataSource = SharedPostgres.dataSource

  private val tableNames = setOf("fkname_parent", "fkname_child")

  private val parent = EntitySchema(
    tableName = "fkname_parent",
    idColumnName = "id",
    idStrategy = IdStrategy.AUTO_LONG,
    columns = listOf(ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true)),
    edgeNameToEdgeMetadata = emptyMap(),
  )

  private fun exec(vararg sql: String) {
    dataSource.connection.use { conn ->
      conn.createStatement().use { stmt -> sql.forEach { stmt.execute(it) } }
    }
  }

  @BeforeTest
  fun dropTables() = exec("DROP TABLE IF EXISTS fkname_child, fkname_parent CASCADE")

  /** The child schema, with its required FK declaring [constraintName], or none when it is null. */
  private fun child(constraintName: String?): EntitySchema = EntitySchema(
    tableName = "fkname_child",
    idColumnName = "id",
    idStrategy = IdStrategy.AUTO_LONG,
    columns = listOf(
      ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
      ColumnMetadata(
        "parent_id",
        FieldType.LONG,
        isNullable = false,
        foreignKey = ForeignKeyRef("fkname_parent", "id", constraintName = constraintName),
      ),
    ),
    edgeNameToEdgeMetadata = emptyMap(),
  )

  private fun createTables(constraintName: String?) =
    PostgresTables.create(dataSource, listOf(parent, child(constraintName)))

  /** Creates both tables by hand, with the child's key named [constraintName]. */
  private fun createTablesByHand(constraintName: String) = exec(
    "CREATE TABLE fkname_parent (id bigserial PRIMARY KEY)",
    "CREATE TABLE fkname_child (id bigserial PRIMARY KEY, parent_id bigint NOT NULL, " +
      "CONSTRAINT $constraintName FOREIGN KEY (parent_id) REFERENCES fkname_parent (id))",
  )

  /** The names of the foreign keys on the child table, in order. */
  private fun foreignKeyNames(): List<String> =
    dataSource.connection.use { conn ->
      conn.createStatement().use { stmt ->
        stmt.executeQuery(
          "SELECT conname FROM pg_constraint " +
            "WHERE conrelid = to_regclass('fkname_child') AND contype = 'f' ORDER BY conname",
        ).use { rs ->
          val names = mutableListOf<String>()
          while (rs.next()) {
            names.add(rs.getString(1))
          }
          names
        }
      }
    }

  // ---------- created tables ----------

  @Test
  fun `the key is created under the declared name`() {
    createTables(constraintName = "fk_child_to_parent")

    assertEquals(listOf("fk_child_to_parent"), foreignKeyNames())
  }

  @Test
  fun `the name is derived when none is declared`() {
    createTables(constraintName = null)

    assertEquals(listOf("fk_fkname_child_parent_id"), foreignKeyNames())
  }

  @Test
  fun `a name that is not a plain identifier is created and matched exactly`() {
    val unusualName = "Wiki \"Users\" key__1"

    createTables(constraintName = unusualName)
    createTables(constraintName = unusualName)

    assertEquals(listOf(unusualName), foreignKeyNames())
    assertNoDrift(diffAgainstDatabase(constraintName = unusualName))
  }

  /** Adds a second, identical key to the child table under [constraintName]. */
  private fun addSecondCopyOfTheKey(constraintName: String) = exec(
    "ALTER TABLE fkname_child ADD CONSTRAINT $constraintName " +
      "FOREIGN KEY (parent_id) REFERENCES fkname_parent (id)",
  )

  /** Which of the two tables exist in the database. */
  private fun existingTableNames(): List<String> =
    dataSource.connection.use { conn ->
      conn.createStatement().use { stmt ->
        stmt.executeQuery(
          "SELECT table_name FROM information_schema.tables " +
            "WHERE table_schema = 'public' AND table_name IN ('fkname_parent', 'fkname_child') " +
            "ORDER BY table_name",
        ).use { rs ->
          val names = mutableListOf<String>()
          while (rs.next()) {
            names.add(rs.getString(1))
          }
          names
        }
      }
    }

  @Test
  fun `two keys that resolve to one name are rejected before any table is created`() {
    // The first key declares the name the second one gets by default.
    val clashingChild = EntitySchema(
      tableName = "fkname_child",
      idColumnName = "id",
      idStrategy = IdStrategy.AUTO_LONG,
      columns = listOf(
        ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
        ColumnMetadata(
          "parent_id",
          FieldType.LONG,
          isNullable = false,
          foreignKey = ForeignKeyRef(
            "fkname_parent", "id", constraintName = "fk_fkname_child_other_parent_id",
          ),
        ),
        ColumnMetadata(
          "other_parent_id",
          FieldType.LONG,
          isNullable = false,
          foreignKey = ForeignKeyRef("fkname_parent", "id"),
        ),
      ),
      edgeNameToEdgeMetadata = emptyMap(),
    )

    val error = assertFailsWith<IllegalArgumentException> {
      PostgresTables.create(dataSource, listOf(parent, clashingChild))
    }

    assertTrue(
      error.message!!.contains("2 constraints named 'fk_fkname_child_other_parent_id'"),
      "names the clash; got: ${error.message}",
    )
    assertEquals(emptyList(), existingTableNames(), "the rejected batch must not have created its tables")
  }

  @Test
  fun `a key named like the primary key is rejected before any table is created`() {
    val error = assertFailsWith<IllegalArgumentException> { createTables(constraintName = "fkname_child_pkey") }

    assertTrue(
      error.message!!.contains("the primary key and the foreign key on parent_id"),
      "names both holders of the name; got: ${error.message}",
    )
    assertEquals(emptyList(), existingTableNames(), "the rejected batch must not have created its tables")
  }

  // ---------- generated migrations ----------

  /** Diffs the schemas, with the child declaring [constraintName], against the tables in the database. */
  private fun diffAgainstDatabase(constraintName: String?): DiffResult {
    val desired = NormalizedSchema.fromEntitySchemas(listOf(parent, child(constraintName)), PostgresTypeMapper())
    val current = PostgresIntrospector(dataSource).introspect(tableNames)
    return SchemaDiffer().diff(desired, current)
  }

  /** Runs the SQL rendered for [operations], in order. */
  private fun apply(operations: List<MigrationOp>) {
    val renderer = PostgresSqlRenderer()
    for (operation in operations) {
      exec(*renderer.render(operation).toTypedArray())
    }
  }

  private fun assertNoDrift(result: DiffResult) {
    assertTrue(result.ops.isEmpty(), "no auto ops expected; got ${result.ops}")
    assertTrue(result.manual.isEmpty(), "no manual ops expected; got ${result.manual}")
  }

  @Test
  fun `a generated migration creates the key under the declared name and leaves no drift`() {
    apply(diffAgainstDatabase(constraintName = "fk_child_to_parent").ops)

    assertEquals(listOf("fk_child_to_parent"), foreignKeyNames())
    assertNoDrift(diffAgainstDatabase(constraintName = "fk_child_to_parent"))
  }

  @Test
  fun `a generated migration creates a name that is not a plain identifier`() {
    val unusualName = "Wiki \"Users\" key__1"

    apply(diffAgainstDatabase(constraintName = unusualName).ops)

    assertEquals(listOf(unusualName), foreignKeyNames())
    assertNoDrift(diffAgainstDatabase(constraintName = unusualName))
  }

  @Test
  fun `a key that already carries the declared name is not drift`() {
    createTablesByHand(constraintName = "fk_child_to_parent")

    assertNoDrift(diffAgainstDatabase(constraintName = "fk_child_to_parent"))
  }

  @Test
  fun `a generated migration replaces the same key under another name`() {
    createTablesByHand(constraintName = "legacy_parent_key")

    val diff = diffAgainstDatabase(constraintName = "fk_child_to_parent")
    assertEquals(listOf("DropForeignKey"), diff.manual.map { it::class.simpleName }, "one manual drop expected")
    assertEquals(listOf("AddForeignKey"), diff.ops.map { it::class.simpleName }, "one auto add expected")
    // The drop is a manual step and has to run before the add.
    apply(diff.manual)
    apply(diff.ops)

    assertEquals(listOf("fk_child_to_parent"), foreignKeyNames())
    assertNoDrift(diffAgainstDatabase(constraintName = "fk_child_to_parent"))
  }

  @Test
  fun `the drift check flags a second copy of the key under another name`() {
    createTablesByHand(constraintName = "fk_fkname_child_parent_id")
    addSecondCopyOfTheKey(constraintName = "legacy_parent_key")

    val diff = diffAgainstDatabase(constraintName = null)

    assertTrue(diff.ops.isEmpty(), "the named key should be kept; got ${diff.ops}")
    val dropped = diff.manual.filterIsInstance<MigrationOp.DropForeignKey>()
    assertEquals(listOf<String?>("legacy_parent_key"), dropped.map { it.constraintName })
  }

  @Test
  fun `a generated migration replaces a key under another name than the derived one`() {
    createTablesByHand(constraintName = "legacy_parent_key")

    val diff = diffAgainstDatabase(constraintName = null)
    assertEquals(listOf("DropForeignKey"), diff.manual.map { it::class.simpleName }, "one manual drop expected")
    assertEquals(listOf("AddForeignKey"), diff.ops.map { it::class.simpleName }, "one auto add expected")
    apply(diff.manual)
    apply(diff.ops)

    assertEquals(listOf("fk_fkname_child_parent_id"), foreignKeyNames())
    assertNoDrift(diffAgainstDatabase(constraintName = null))
  }
}
