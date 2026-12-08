package entkt.postgres

import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.RequiredOneConstraint
import entkt.migrations.MigrationOp
import entkt.migrations.NormalizedSchema
import entkt.schema.FieldType
import entkt.schema.OnDelete
import entkt.schema.OnUpdate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Auto-DDL renders foreign keys as standalone
 * `ALTER TABLE ... ADD CONSTRAINT` statements rather than inline
 * `REFERENCES` clauses, so that `register()` — which only ever sees one
 * schema at a time — doesn't impose an impossible ordering on
 * mutually-referencing tables.
 *
 * See [PostgresCyclicForeignKeyTest] for the end-to-end proof against a
 * real server.
 */
class PostgresDdlForeignKeyTest {

    private val ddl = PostgresDdl()

    private val posts = EntitySchema(
        tableName = "posts",
        idColumnName = "id",
        idStrategy = IdStrategy.AUTO_LONG,
        columns = listOf(
            ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
            ColumnMetadata(
                "author_id",
                FieldType.LONG,
                isNullable = false,
                foreignKey = ForeignKeyRef("users", "id", OnDelete.CASCADE),
            ),
        ),
        edgeNameToEdgeMetadata = emptyMap(),
    )

    @Test
    fun `createTableSql does not inline REFERENCES`() {
        val sql = ddl.createTableSql(posts)

        // The whole point: creating this table must not depend on
        // "users" already existing.
        assertFalse(sql.contains("REFERENCES"), "FK must not be inline; was: $sql")
        // Everything else about the column survives.
        assertTrue(sql.contains("\"author_id\" bigint NOT NULL"), "column DDL preserved; was: $sql")
    }

    @Test
    fun `foreignKeysFor renders an ALTER TABLE per FK column`() {
        val fks = ddl.foreignKeysFor(posts)

        assertEquals(1, fks.size)
        val fk = fks.single()
        assertEquals("posts", fk.table)
        assertEquals("author_id", fk.column)
        assertEquals("users", fk.targetTable)
        assertEquals("id", fk.targetColumn)
        // Same convention as PostgresSqlRenderer, so auto-DDL and the
        // migration path converge on one constraint name.
        assertEquals("fk_posts_author_id", fk.constraintName)

        assertEquals(
            "ALTER TABLE \"posts\" ADD CONSTRAINT \"fk_posts_author_id\" " +
                "FOREIGN KEY (\"author_id\") REFERENCES \"users\"(\"id\") ON DELETE CASCADE",
            fk.sql,
        )
    }

    @Test
    fun `foreignKeysFor carries the catalog code for its delete action`() {
        // The driver compares this against pg_constraint.confdeltype to
        // decide whether a constraint already holding the name is the
        // one the schema describes. A name match alone would let a stale
        // constraint survive silently.
        assertEquals('c', ddl.foreignKeysFor(posts).single().onDeleteCode)
        assertEquals("CASCADE", ddl.foreignKeysFor(posts).single().onDelete)
    }

    @Test
    fun `nullable FK without an explicit action defaults to SET NULL`() {
        val schema = posts.copy(
            columns = listOf(
                ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id",
                    FieldType.LONG,
                    isNullable = true,
                    foreignKey = ForeignKeyRef("users", "id"),
                ),
            ),
        )

        assertTrue(
            ddl.foreignKeysFor(schema).single().sql.contains("ON DELETE SET NULL"),
            "nullability-inferred action carries over to the ALTER form",
        )
    }

    @Test
    fun `required FK without an explicit action defaults to NO ACTION`() {
        val schema = posts.copy(
            columns = listOf(
                ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id",
                    FieldType.LONG,
                    isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id"),
                ),
            ),
        )

        val foreignKey = ddl.foreignKeysFor(schema).single()
        assertEquals("NO ACTION", foreignKey.onDelete)
        assertEquals('a', foreignKey.onDeleteCode)
        assertTrue(foreignKey.sql.endsWith("ON DELETE NO ACTION"), foreignKey.sql)
    }

    /** The posts schema, with its FK declaring [onUpdate] (or none when null) on a column of the given nullability. */
    private fun postsWithOnUpdate(onUpdate: OnUpdate?, nullable: Boolean): EntitySchema =
        posts.copy(
            columns = listOf(
                ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id",
                    FieldType.LONG,
                    isNullable = nullable,
                    foreignKey = ForeignKeyRef("users", "id", OnDelete.CASCADE, onUpdate),
                ),
            ),
        )

    @Test
    fun `a declared ON UPDATE action is rendered after ON DELETE`() {
        val foreignKey = ddl.foreignKeysFor(postsWithOnUpdate(OnUpdate.CASCADE, nullable = false)).single()

        assertEquals(
            "ALTER TABLE \"posts\" ADD CONSTRAINT \"fk_posts_author_id\" " +
                "FOREIGN KEY (\"author_id\") REFERENCES \"users\"(\"id\") ON DELETE CASCADE ON UPDATE CASCADE",
            foreignKey.sql,
        )
        assertEquals("CASCADE", foreignKey.onUpdate)
    }

    @Test
    fun `an FK with no ON UPDATE action, or with NO_ACTION, renders no clause`() {
        for (onUpdate in listOf(null, OnUpdate.NO_ACTION)) {
            val foreignKey = ddl.foreignKeysFor(postsWithOnUpdate(onUpdate, nullable = false)).single()

            assertFalse(foreignKey.sql.contains("ON UPDATE"), "sql for $onUpdate: ${foreignKey.sql}")
            assertEquals("NO ACTION", foreignKey.onUpdate, "action for $onUpdate")
            assertEquals('a', foreignKey.onUpdateCode, "code for $onUpdate")
        }
    }

    @Test
    fun `each ON UPDATE action carries its catalog code`() {
        // The driver compares this against pg_constraint.confupdtype.
        val expectedCodes = mapOf(
            OnUpdate.CASCADE to 'c',
            OnUpdate.SET_NULL to 'n',
            OnUpdate.RESTRICT to 'r',
            OnUpdate.NO_ACTION to 'a',
        )
        for ((onUpdate, expectedCode) in expectedCodes) {
            val foreignKey = ddl.foreignKeysFor(postsWithOnUpdate(onUpdate, nullable = true)).single()
            assertEquals(expectedCode, foreignKey.onUpdateCode, "code for $onUpdate")
        }
    }

    @Test
    fun `ON UPDATE SET NULL is rejected on a NOT NULL column`() {
        val error = assertFailsWith<IllegalArgumentException> {
            ddl.foreignKeysFor(postsWithOnUpdate(OnUpdate.SET_NULL, nullable = false))
        }
        assertEquals("ON UPDATE SET NULL is invalid on a NOT NULL column", error.message)
    }

    @Test
    fun `auto-DDL and migration DDL agree on a key with an ON UPDATE action`() {
        val schema = postsWithOnUpdate(OnUpdate.SET_NULL, nullable = true)
        val autoDdl = ddl.foreignKeysFor(schema).map { it.sql.replace("\"(\"", "\" (\"") }
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), PostgresTypeMapper())
        val migrations = normalized.tables.getValue("posts").foreignKeys
            .flatMap { PostgresSqlRenderer().render(MigrationOp.AddForeignKey("posts", it)) }

        assertEquals(autoDdl, migrations)
        assertTrue(migrations.single().endsWith("ON DELETE CASCADE ON UPDATE SET NULL"), migrations.single())
    }

    /** The posts schema, with its FK declaring [constraintName], or none when it is null. */
    private fun postsWithConstraintName(constraintName: String?): EntitySchema =
        posts.copy(
            columns = listOf(
                ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id",
                    FieldType.LONG,
                    isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id", OnDelete.CASCADE, constraintName = constraintName),
                ),
            ),
        )

    @Test
    fun `a declared constraint name replaces the derived one`() {
        val foreignKey = ddl.foreignKeysFor(postsWithConstraintName("fk_post_author")).single()

        assertEquals("fk_post_author", foreignKey.constraintName)
        assertEquals(
            "ALTER TABLE \"posts\" ADD CONSTRAINT \"fk_post_author\" " +
                "FOREIGN KEY (\"author_id\") REFERENCES \"users\"(\"id\") ON DELETE CASCADE",
            foreignKey.sql,
        )
    }

    @Test
    fun `an FK with no declared constraint name derives one`() {
        val foreignKey = ddl.foreignKeysFor(postsWithConstraintName(null)).single()

        assertEquals("fk_posts_author_id", foreignKey.constraintName)
    }

    @Test
    fun `auto-DDL and migration DDL agree on a declared constraint name`() {
        val schema = postsWithConstraintName("fk_post_author")
        val autoDdl = ddl.foreignKeysFor(schema).map { it.sql.replace("\"(\"", "\" (\"") }
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), PostgresTypeMapper())
        val migrations = normalized.tables.getValue("posts").foreignKeys
            .flatMap { PostgresSqlRenderer().render(MigrationOp.AddForeignKey("posts", it)) }

        assertEquals(autoDdl, migrations)
        assertTrue(migrations.single().contains("ADD CONSTRAINT \"fk_post_author\""), migrations.single())
    }

    @Test
    fun `both paths shorten a declared constraint name over 63 bytes the same way`() {
        val schema = postsWithConstraintName("fk_" + "a".repeat(80))
        val autoDdlName = ddl.foreignKeysFor(schema).single().constraintName
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), PostgresTypeMapper())
        val migrationName = normalized.tables.getValue("posts").foreignKeys.single().constraintName

        assertEquals(autoDdlName, migrationName)
        assertTrue(autoDdlName.toByteArray(Charsets.UTF_8).size <= 63, "fits PostgreSQL's limit: $autoDdlName")
    }

    @Test
    fun `two foreign keys that resolve to one name are rejected`() {
        // author_id declares the name editor_id gets by default.
        val schema = posts.copy(
            columns = listOf(
                ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id",
                    FieldType.LONG,
                    isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id", constraintName = "fk_posts_editor_id"),
                ),
                ColumnMetadata(
                    "editor_id",
                    FieldType.LONG,
                    isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id"),
                ),
            ),
        )

        val error = assertFailsWith<IllegalArgumentException> { ddl.foreignKeysFor(schema) }

        assertEquals(
            "Table 'posts' would have 2 constraints named 'fk_posts_editor_id': the foreign key on author_id and " +
                "the foreign key on editor_id — a constraint's name must be unique within its table",
            error.message,
        )
    }

    @Test
    fun `a schema with no FK columns produces no constraints`() {
        val schema = posts.copy(
            columns = listOf(ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true)),
        )
        assertEquals(emptyList(), ddl.foreignKeysFor(schema))
    }

    @Test
    fun `required inverse DDL and migration DDL agree on endpoints names and timing`() {
        val schema = EntitySchema(
            "users", "key", IdStrategy.EXPLICIT,
            listOf(ColumnMetadata("key", FieldType.LONG, isNullable = false, isPrimaryKey = true)),
            emptyMap(),
            requiredOneConstraints = listOf(
                RequiredOneConstraint("profile", "profiles", "owner_id"),
                RequiredOneConstraint("settings", "settings", "user_id"),
            ),
        )
        val autoDdl = ddl.foreignKeysFor(schema)
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), PostgresTypeMapper())
        val migrations = normalized.tables.getValue("users").foreignKeys
            .flatMap { PostgresSqlRenderer().render(MigrationOp.AddForeignKey("users", it)) }

        assertEquals(2, autoDdl.size)
        assertEquals(autoDdl.map { it.sql.replace("\"(\"", "\" (\"") }, migrations)
        for (fk in autoDdl) {
            assertTrue(fk.deferrable)
            assertTrue(fk.initiallyDeferred)
            assertEquals('a', fk.onDeleteCode)
        }
        assertEquals(
            "ALTER TABLE \"users\" ADD CONSTRAINT \"required_one_users_profile\" " +
                "FOREIGN KEY (\"key\") REFERENCES \"profiles\"(\"owner_id\") " +
                "ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED",
            autoDdl.first().sql,
        )
    }
}
