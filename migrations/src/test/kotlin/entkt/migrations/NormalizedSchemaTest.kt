package entkt.migrations

import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.IndexMetadata
import entkt.runtime.driver.RequiredOneConstraint
import entkt.schema.FieldType
import entkt.schema.OnUpdate
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NormalizedSchemaTest {

    private enum class Color { RED, GREEN }

    @Test
    fun `required to-one relationships normalize to distinct deferred reverse foreign keys`() {
        val schema = EntitySchema(
            tableName = "users",
            idColumnName = "key",
            idStrategy = IdStrategy.EXPLICIT,
            columns = listOf(ColumnMetadata("key", FieldType.LONG, isNullable = false, isPrimaryKey = true)),
            edgeNameToEdgeMetadata = emptyMap(),
            requiredOneConstraints = listOf(
                RequiredOneConstraint("profile", "profiles", "user_id"),
                RequiredOneConstraint("settings", "settings", "owner_ref"),
            ),
        )
        val table = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper).tables.getValue("users")

        assertEquals(listOf("key"), table.columns.map { it.name })
        assertEquals(2, table.foreignKeys.size)
        assertEquals(
            listOf("required_one_users_profile", "required_one_users_settings"),
            table.foreignKeys.map { it.constraintName },
        )
        for (fk in table.foreignKeys) {
            assertEquals(listOf("key"), fk.columns)
            assertEquals(FkAction.NO_ACTION, fk.onDelete)
            assertTrue(fk.deferrable)
            assertTrue(fk.initiallyDeferred)
        }
        assertEquals(listOf("user_id", "owner_ref"), table.foreignKeys.map { it.targetColumns.single() })
    }

    private val typeMapper = object : TypeMapper {
        override fun sqlTypeFor(
            fieldType: FieldType,
            isPrimaryKey: Boolean,
            idStrategy: IdStrategy,
            storage: entkt.schema.ColumnStorage?,
        ): String {
            if (isPrimaryKey) {
                when (idStrategy) {
                    IdStrategy.AUTO_INT -> return "serial"
                    IdStrategy.AUTO_LONG -> return "bigserial"
                    else -> Unit
                }
            }
            return when (fieldType) {
                FieldType.STRING, FieldType.ENUM -> "text"
                FieldType.BOOL -> "boolean"
                FieldType.INT -> "integer"
                FieldType.LONG -> "bigint"
                FieldType.FLOAT -> "real"
                FieldType.DOUBLE -> "double precision"
                FieldType.INSTANT -> "timestamptz"
                FieldType.DATE -> "date"
                FieldType.UUID -> "uuid"
                FieldType.BYTES -> "bytea"
                FieldType.PGVECTOR -> "vector" // test fake; real mapping uses storage.sqlType (Phase 4)
                FieldType.JSON -> "jsonb"
            }
        }

        override fun canonicalize(rawSqlType: String): String = rawSqlType
    }

    @Test
    fun `fromEntitySchemas maps columns correctly`() {
        val schema = EntitySchema(
            tableName = "users",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata("name", FieldType.STRING, isNullable = false),
                ColumnMetadata("bio", FieldType.STRING, isNullable = true),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)
        val table = normalized.tables["users"]!!

        assertEquals(3, table.columns.size)
        assertEquals("serial", table.columns[0].sqlType) // PK with AUTO_INT
        assertEquals("text", table.columns[1].sqlType)
        assertTrue(table.columns[2].nullable)
    }

    @Test
    fun `schema comment changes do not produce migrations`() {
        val schema = EntitySchema(
            tableName = "users",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_LONG,
            columns = listOf(ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true)),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val original = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)

        for (comment in listOf("User accounts.", "Updated documentation.", "", " \n\t", null)) {
            val desired = NormalizedSchema.fromEntitySchemas(listOf(schema.copy(comment = comment)), typeMapper)
            val diff = SchemaDiffer().diff(desired, original)

            assertEquals(original, desired)
            assertTrue(diff.ops.isEmpty())
            assertTrue(diff.manual.isEmpty())
        }
    }

    @Test
    fun `single-column unique is normalized into index list`() {
        val schema = EntitySchema(
            tableName = "users",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata("email", FieldType.STRING, isNullable = false, hasUniqueIndex = true),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)
        val table = normalized.tables["users"]!!

        assertEquals(1, table.indexes.size)
        assertEquals(listOf("email"), table.indexes[0].columns)
        assertTrue(table.indexes[0].unique)
    }

    @Test
    fun `composite indexes are preserved`() {
        val schema = EntitySchema(
            tableName = "users",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata("first_name", FieldType.STRING, isNullable = false),
                ColumnMetadata("last_name", FieldType.STRING, isNullable = false),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
            indexes = listOf(
                IndexMetadata(listOf("first_name", "last_name"), isUnique = true, name = "idx_full_name"),
            ),
        )
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)
        val table = normalized.tables["users"]!!

        assertEquals(1, table.indexes.size)
        assertEquals(listOf("first_name", "last_name"), table.indexes[0].columns)
        assertEquals("idx_full_name", table.indexes[0].name)
    }

    @Test
    fun `fromEntitySchemas formats column defaults`() {
        val schema = EntitySchema(
            tableName = "items",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata("name", FieldType.STRING, isNullable = false, defaultValue = "anon"),
                ColumnMetadata("count", FieldType.INT, isNullable = false, defaultValue = 5),
                ColumnMetadata("active", FieldType.BOOL, isNullable = false, defaultValue = true),
                ColumnMetadata("color", FieldType.ENUM, isNullable = false, defaultValue = Color.GREEN),
                ColumnMetadata("created_at", FieldType.INSTANT, isNullable = false, defaultValue = "now"),
                ColumnMetadata("starts_on", FieldType.DATE, isNullable = false, defaultValue = LocalDate.of(2024, 2, 29)),
                ColumnMetadata("bio", FieldType.STRING, isNullable = true),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val table = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper).tables["items"]!!
        val byName = table.columns.associateBy { it.name }

        assertEquals("'anon'", byName["name"]!!.default)
        assertEquals("5", byName["count"]!!.default)
        assertEquals("true", byName["active"]!!.default)
        assertEquals("'GREEN'", byName["color"]!!.default)
        assertEquals("now()", byName["created_at"]!!.default)
        assertEquals("date", byName["starts_on"]!!.sqlType)
        assertEquals("'2024-02-29'", byName["starts_on"]!!.default)
        assertNull(byName["id"]!!.default)
        assertNull(byName["bio"]!!.default)
    }

    @Test
    fun `formatSqlDefault renders each type`() {
        assertEquals("'hi'", formatSqlDefault(FieldType.STRING, "hi"))
        assertEquals("'O''Brien'", formatSqlDefault(FieldType.STRING, "O'Brien"))
        assertEquals("true", formatSqlDefault(FieldType.BOOL, true))
        assertEquals("42", formatSqlDefault(FieldType.INT, 42))
        assertEquals("100", formatSqlDefault(FieldType.LONG, 100L))
        assertEquals("1.5", formatSqlDefault(FieldType.DOUBLE, 1.5))
        assertEquals("'GREEN'", formatSqlDefault(FieldType.ENUM, Color.GREEN))
        assertEquals("now()", formatSqlDefault(FieldType.INSTANT, "now"))
        assertEquals("2.5", formatSqlDefault(FieldType.FLOAT, 2.5f))
        assertNull(formatSqlDefault(FieldType.INT, null))
    }

    @Test
    fun `date defaults use PostgreSQL calendar literals without timezone conversions`() {
        val defaults = mapOf(
            LocalDate.of(2024, 2, 29) to "'2024-02-29'",
            LocalDate.of(1, 1, 1) to "'0001-01-01'",
            LocalDate.of(0, 1, 1) to "'0001-01-01 BC'",
            LocalDate.of(-1, 12, 31) to "'0002-12-31 BC'",
            LocalDate.of(10000, 1, 1) to "'10000-01-01'",
            LocalDate.MIN to "'-infinity'",
            LocalDate.MAX to "'infinity'",
        )
        for ((date, literal) in defaults) {
            assertEquals(literal, formatSqlDefault(FieldType.DATE, date))
            assertEquals(normalizeDefault(literal), normalizeDefault("$literal::date"))
        }
        assertNull(formatSqlDefault(FieldType.DATE, null))
    }

    @Test
    fun `normalizeDefault reconciles cast quoting and parens`() {
        assertEquals(normalizeDefault("'active'"), normalizeDefault("'active'::text"))
        assertEquals(normalizeDefault("5"), normalizeDefault("'5'::bigint"))
        assertEquals(normalizeDefault("-5"), normalizeDefault("'-5'::integer"))
        assertEquals(normalizeDefault("1.5"), normalizeDefault("1.5::double precision"))
        assertEquals(normalizeDefault("-5"), normalizeDefault("(-5)"))
        assertEquals(normalizeDefault("''"), normalizeDefault("''::text"))
        assertEquals("now()", normalizeDefault("now()"))
        assertNull(normalizeDefault(null))
    }

    @Test
    fun `normalizeDefault keeps a literal distinct from an expression of the same spelling`() {
        // A text column defaulted to the STRING 'now()' stores that
        // string on every insert; now()::text stores the current
        // timestamp. Postgres reports them as 'now()'::text vs
        // (now())::text — the quoting is the distinction and must
        // survive normalization.
        assertNotEquals(normalizeDefault("'now()'"), normalizeDefault("now()"))
        assertNotEquals(normalizeDefault("'now()'::text"), normalizeDefault("(now())::text"))
        // The literal still reconciles with its own decorated form.
        assertEquals(normalizeDefault("'now()'"), normalizeDefault("'now()'::text"))
    }

    @Test
    fun `normalizeDefault keeps casts on expression defaults`() {
        // (now())::date stores midnight where now() stores the current
        // timestamp — an expression cast changes what the default
        // produces and is part of its identity.
        assertNotEquals(normalizeDefault("now()"), normalizeDefault("(now())::date"))
        assertNotEquals(normalizeDefault("now()"), normalizeDefault("(now())::text"))
        // Both spellings of the same cast expression still reconcile,
        // including chains, canonicalized innermost-first.
        assertEquals(normalizeDefault("now()::date"), normalizeDefault("(now())::date"))
        assertEquals("now()::date::text", normalizeDefault("((now())::date)::text"))
        // Numeric constants keep their decoration stripped — including
        // a textual cast, which produces the same value the DSL's
        // quoted form does: (5)::text, '5', and 5 are one default.
        assertEquals(normalizeDefault("1.5"), normalizeDefault("(1.5)::double precision"))
        assertEquals(normalizeDefault("'5'"), normalizeDefault("(5)::text"))
        // A typmod cast changes a numeric constant's value and stays.
        assertNotEquals(normalizeDefault("1.55"), normalizeDefault("(1.55)::numeric(2,1)"))
    }

    @Test
    fun `normalizeDefault is a fixed point across cast spellings`() {
        // ('x'::text) is the quoted-literal shape spelled with parens;
        // both must reach the same key, and re-normalizing must change
        // nothing (snapshots re-feed normalized output).
        assertEquals(normalizeDefault("'x'::text"), normalizeDefault("('x'::text)"))
        for (input in listOf("('x'::text)", "(now())::date", "((now())::date)::text", "'5'::bigint", "(-5)")) {
            val once = normalizeDefault(input)
            assertEquals(once, normalizeDefault(once), "not a fixed point for $input")
        }
    }

    @Test
    fun `normalizeDefault preserves colons inside string literals`() {
        // A `::` inside a string value must not be stripped as a cast.
        assertEquals("'a::b'", normalizeDefault("'a::b'"))
        // ...and a real cast on such a literal still reconciles.
        assertEquals(normalizeDefault("'a::b'"), normalizeDefault("'a::b'::text"))
        // ...but two genuinely different values stay distinct (no masking).
        assertNotEquals(normalizeDefault("'a::b'"), normalizeDefault("'a::c'"))
    }

    @Test
    fun `fromEntitySchemas rejects identifiers PostgreSQL would truncate`() {
        // Backstop for programmatic FlywayMigrationWorkflow callers
        // that skip SchemaInspector.validate: a name the server would
        // silently truncate must never enter the pipeline.
        val longName = "this_name_is_deliberately_far_too_long_to_survive_the_postgres_identifier_limit"
        val longTable = EntitySchema(
            tableName = longName,
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true)),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val e = assertFailsWith<IllegalArgumentException> {
            NormalizedSchema.fromEntitySchemas(listOf(longTable), typeMapper)
        }
        assertContains(e.message ?: "", "truncates")

        val longColumn = EntitySchema(
            tableName = "long_columns",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(longName, FieldType.STRING, isNullable = true),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        assertFailsWith<IllegalArgumentException> {
            NormalizedSchema.fromEntitySchemas(listOf(longColumn), typeMapper)
        }
    }

    @Test
    fun `foreign keys are extracted from column references`() {
        val schema = EntitySchema(
            tableName = "posts",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id", FieldType.INT, isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id"),
                ),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val normalized = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)
        val table = normalized.tables["posts"]!!

        assertEquals(1, table.foreignKeys.size)
        assertEquals(listOf("author_id"), table.foreignKeys[0].columns)
        assertEquals("users", table.foreignKeys[0].targetTable)
        assertEquals(listOf("id"), table.foreignKeys[0].targetColumns)
        assertEquals(FkAction.NO_ACTION, table.foreignKeys[0].onUpdate)
        assertEquals("fk_posts_author_id", table.foreignKeys[0].constraintName)
    }

    @Test
    fun `two foreign keys that resolve to one name are rejected`() {
        // author_id declares the name editor_id gets by default.
        val schema = EntitySchema(
            tableName = "posts",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id", FieldType.INT, isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id", constraintName = "fk_posts_editor_id"),
                ),
                ColumnMetadata(
                    "editor_id", FieldType.INT, isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id"),
                ),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )

        val error = assertFailsWith<IllegalArgumentException> {
            NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)
        }

        assertEquals(
            "Table 'posts' would have 2 constraints named 'fk_posts_editor_id': the foreign key on author_id and " +
                "the foreign key on editor_id — a constraint's name must be unique within its table",
            error.message,
        )
    }

    @Test
    fun `a foreign key named like the primary key is rejected`() {
        val schema = EntitySchema(
            tableName = "posts",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id", FieldType.INT, isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id", constraintName = "posts_pkey"),
                ),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )

        val error = assertFailsWith<IllegalArgumentException> {
            NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)
        }

        assertContains(error.message!!, "the primary key and the foreign key on author_id")
    }

    @Test
    fun `a foreign key name over 63 bytes is rejected`() {
        // The differ compares this name with the one the database reports, which is never longer.
        val error = assertFailsWith<IllegalArgumentException> {
            NormalizedForeignKey(
                columns = listOf("author_id"),
                targetTable = "users",
                targetColumns = listOf("id"),
                onDelete = FkAction.NO_ACTION,
                constraintName = "fk_" + "a".repeat(75),
            )
        }

        assertContains(error.message!!, "is 78 bytes")
    }

    @Test
    fun `a declared constraint name is carried into the foreign key`() {
        val schema = EntitySchema(
            tableName = "posts",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_INT,
            columns = listOf(
                ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
                ColumnMetadata(
                    "author_id", FieldType.INT, isNullable = false,
                    foreignKey = ForeignKeyRef("users", "id", constraintName = "fk_post_author"),
                ),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val table = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper).tables.getValue("posts")

        assertEquals("fk_post_author", table.foreignKeys.single().constraintName)
    }

    /** A posts schema whose `author_id` FK declares [onUpdate] on a column of the given nullability. */
    private fun postsWithOnUpdate(onUpdate: OnUpdate, nullable: Boolean) = EntitySchema(
        tableName = "posts",
        idColumnName = "id",
        idStrategy = IdStrategy.AUTO_INT,
        columns = listOf(
            ColumnMetadata("id", FieldType.INT, isNullable = false, isPrimaryKey = true),
            ColumnMetadata(
                "author_id", FieldType.INT, isNullable = nullable,
                foreignKey = ForeignKeyRef("users", "id", onUpdate = onUpdate),
            ),
        ),
        edgeNameToEdgeMetadata = emptyMap(),
    )

    @Test
    fun `a declared ON UPDATE action is carried into the foreign key`() {
        val expectedActions = mapOf(
            OnUpdate.CASCADE to FkAction.CASCADE,
            OnUpdate.SET_NULL to FkAction.SET_NULL,
            OnUpdate.RESTRICT to FkAction.RESTRICT,
            OnUpdate.NO_ACTION to FkAction.NO_ACTION,
        )
        for ((onUpdate, expectedAction) in expectedActions) {
            val schema = postsWithOnUpdate(onUpdate, nullable = true)
            val table = NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper).tables.getValue("posts")
            assertEquals(expectedAction, table.foreignKeys.single().onUpdate, "action for $onUpdate")
        }
    }

    @Test
    fun `ON UPDATE SET NULL is rejected on a NOT NULL column`() {
        val schema = postsWithOnUpdate(OnUpdate.SET_NULL, nullable = false)

        val error = assertFailsWith<IllegalArgumentException> {
            NormalizedSchema.fromEntitySchemas(listOf(schema), typeMapper)
        }
        assertEquals("ON UPDATE SET NULL is invalid on a NOT NULL column", error.message)
    }
}
