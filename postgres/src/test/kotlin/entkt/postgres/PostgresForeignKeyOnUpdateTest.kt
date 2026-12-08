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
import entkt.schema.OnUpdate
import java.sql.SQLException
import javax.sql.DataSource
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A declared `ON UPDATE` action reaches the database through auto-DDL and
 * through generated migrations, and both compare it with the key that is
 * already there.
 */
class PostgresForeignKeyOnUpdateTest {

    private val dataSource: DataSource = SharedPostgres.dataSource

    private val tableNames = setOf("onupdate_parent", "onupdate_child")

    private val parent = EntitySchema(
        tableName = "onupdate_parent",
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

    /** The first column of each row [sql] returns, as text. */
    private fun query(sql: String): List<String> =
        dataSource.connection.use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeQuery(sql).use { rs ->
                    val values = mutableListOf<String>()
                    while (rs.next()) {
                        values.add(rs.getString(1))
                    }
                    values
                }
            }
        }

    @BeforeTest
    fun dropTables() = exec("DROP TABLE IF EXISTS onupdate_child, onupdate_parent CASCADE")

    /** The child schema, with its required FK declaring [onUpdate], or no action when it is null. */
    private fun child(onUpdate: OnUpdate?): EntitySchema = EntitySchema(
        tableName = "onupdate_child",
        idColumnName = "id",
        idStrategy = IdStrategy.AUTO_LONG,
        columns = listOf(
            ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
            ColumnMetadata(
                "parent_id",
                FieldType.LONG,
                isNullable = false,
                foreignKey = ForeignKeyRef("onupdate_parent", "id", onUpdate = onUpdate),
            ),
        ),
        edgeNameToEdgeMetadata = emptyMap(),
    )

    private fun register(onUpdate: OnUpdate?) =
        PostgresDriver(dataSource, autoDdl = true).registerAll(listOf(parent, child(onUpdate)))

    /** Creates both tables by hand, with [onUpdateClause] appended to the child's key. */
    private fun createTablesByHand(onUpdateClause: String) = exec(
        "CREATE TABLE onupdate_parent (id bigserial PRIMARY KEY)",
        "CREATE TABLE onupdate_child (id bigserial PRIMARY KEY, parent_id bigint NOT NULL, " +
            "CONSTRAINT fk_onupdate_child_parent_id FOREIGN KEY (parent_id) " +
            "REFERENCES onupdate_parent (id)$onUpdateClause)",
    )

    /** The `pg_constraint.confupdtype` code of each foreign key on the child table. */
    private fun updateActionCodes(): List<String> = query(
        "SELECT confupdtype FROM pg_constraint " +
            "WHERE conrelid = to_regclass('onupdate_child') AND contype = 'f'",
    )

    // ---------- auto-DDL ----------

    @Test
    fun `auto-DDL creates the declared ON UPDATE action`() {
        register(OnUpdate.CASCADE)

        assertEquals(listOf("c"), updateActionCodes())
    }

    @Test
    fun `a parent key change cascades to the child when CASCADE is declared`() {
        register(OnUpdate.CASCADE)
        exec(
            "INSERT INTO onupdate_parent (id) VALUES (1)",
            "INSERT INTO onupdate_child (id, parent_id) VALUES (10, 1)",
            "UPDATE onupdate_parent SET id = 2 WHERE id = 1",
        )

        assertEquals(listOf("2"), query("SELECT parent_id FROM onupdate_child WHERE id = 10"))
    }

    @Test
    fun `a parent key change is blocked when no action is declared`() {
        register(onUpdate = null)
        exec(
            "INSERT INTO onupdate_parent (id) VALUES (1)",
            "INSERT INTO onupdate_child (id, parent_id) VALUES (10, 1)",
        )

        val error = assertFailsWith<SQLException> { exec("UPDATE onupdate_parent SET id = 2 WHERE id = 1") }
        assertEquals("23503", error.sqlState)
    }

    @Test
    fun `registering again with the same ON UPDATE action is a no-op`() {
        register(OnUpdate.CASCADE)
        register(OnUpdate.CASCADE)

        assertEquals(listOf("c"), updateActionCodes())
    }

    @Test
    fun `auto-DDL accepts a hand-written key that has the declared ON UPDATE action`() {
        createTablesByHand(onUpdateClause = " ON UPDATE CASCADE")

        register(OnUpdate.CASCADE)

        // The hand-written key satisfies the declaration, so no second key is added.
        assertEquals(listOf("c"), updateActionCodes())
    }

    @Test
    fun `auto-DDL rejects a key that lacks the declared ON UPDATE action`() {
        createTablesByHand(onUpdateClause = "")

        val error = assertFailsWith<IllegalStateException> { register(OnUpdate.CASCADE) }
        assertTrue(error.message!!.contains("ON UPDATE CASCADE"), "states the wanted action; got: ${error.message}")
    }

    @Test
    fun `auto-DDL rejects an ON UPDATE NO ACTION key for a declared RESTRICT`() {
        createTablesByHand(onUpdateClause = "")

        val error = assertFailsWith<IllegalStateException> { register(OnUpdate.RESTRICT) }
        assertTrue(error.message!!.contains("ON UPDATE RESTRICT"), "states the wanted action; got: ${error.message}")
    }

    // ---------- generated migrations ----------

    /** Diffs the schemas, with the child declaring [onUpdate], against the tables in the database. */
    private fun diffAgainstDatabase(onUpdate: OnUpdate): DiffResult {
        val desired = NormalizedSchema.fromEntitySchemas(listOf(parent, child(onUpdate)), PostgresTypeMapper())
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
    fun `a generated migration creates the declared ON UPDATE action and leaves no drift`() {
        apply(diffAgainstDatabase(OnUpdate.CASCADE).ops)

        assertEquals(listOf("c"), updateActionCodes())
        assertNoDrift(diffAgainstDatabase(OnUpdate.CASCADE))
    }

    @Test
    fun `a generated migration replaces a key that lacks the declared ON UPDATE action`() {
        createTablesByHand(onUpdateClause = "")

        val diff = diffAgainstDatabase(OnUpdate.RESTRICT)
        assertEquals(listOf("DropForeignKey"), diff.manual.map { it::class.simpleName }, "one manual drop expected")
        assertEquals(listOf("AddForeignKey"), diff.ops.map { it::class.simpleName }, "one auto add expected")
        // The drop is a manual step and has to run before the add.
        apply(diff.manual)
        apply(diff.ops)

        assertEquals(listOf("r"), updateActionCodes())
        assertNoDrift(diffAgainstDatabase(OnUpdate.RESTRICT))
    }
}
