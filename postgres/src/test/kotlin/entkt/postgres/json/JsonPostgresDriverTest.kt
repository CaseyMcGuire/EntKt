package entkt.postgres.json

import entkt.postgres.PostgresDriver
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.JsonColumnMetadata
import entkt.runtime.driver.JsonMapperIds
import entkt.runtime.driver.KotlinxJsonCodec
import entkt.runtime.driver.NoopDriver
import entkt.runtime.mutation.UnsupportedDriverCapabilityException
import entkt.schema.FieldType
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.postgresql.ds.PGSimpleDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import javax.sql.DataSource
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Serializable
data class Meta(val nickname: String?, val tags: List<String>)

/**
 * DatabaseDriver-level bind/decode/DDL/capability coverage for typed JSON columns
 * against a real Postgres. Uses a hand-built
 * [EntitySchema] carrying [JsonColumnMetadata]; `jsonb` needs no extension, so a
 * plain Postgres image suffices.
 */
@Testcontainers
class JsonPostgresDriverTest {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine")
    }

    private val dataSource: DataSource by lazy {
        PGSimpleDataSource().apply {
            setURL(postgres.jdbcUrl); user = postgres.username; password = postgres.password
        }
    }

    private val jsonSchema = EntitySchema(
        tableName = "json_items",
        idColumnName = "id",
        idStrategy = IdStrategy.AUTO_LONG,
        columns = listOf(
            ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
            ColumnMetadata("name", FieldType.STRING, isNullable = false),
            ColumnMetadata(
                "metadata", FieldType.JSON, isNullable = true,
                jsonMetadata = JsonColumnMetadata(
                    kotlinClass = Meta::class,
                    kotlinType = typeOf<Meta>(),
                    kotlinTypeName = "entkt.postgres.json.Meta",
                    mapperId = JsonMapperIds.KOTLINX,
                    kotlinxSerializer = Meta.serializer(),
                ),
            ),
            // A generic JSON column, shaped exactly like codegen emits for
            // json<List<Meta>>: raw classifier kotlinClass, builtins element
            // serializer, full kotlinTypeName for diagnostics.
            ColumnMetadata(
                "rects", FieldType.JSON, isNullable = true,
                jsonMetadata = JsonColumnMetadata(
                    kotlinClass = List::class,
                    kotlinType = typeOf<List<Meta>>(),
                    kotlinTypeName = "kotlin.collections.List<entkt.postgres.json.Meta>",
                    mapperId = JsonMapperIds.KOTLINX,
                    kotlinxSerializer = ListSerializer(Meta.serializer()),
                ),
            ),
        ),
        edgeNameToEdgeMetadata = emptyMap(),
    )

    private fun fresh(json: Json = Json.Default): PostgresDriver {
        val driver = PostgresDriver(dataSource, autoDdl = true, jsonCodec = KotlinxJsonCodec(json))
        driver.register(jsonSchema)
        dataSource.connection.use { conn ->
            conn.createStatement().use { it.execute("TRUNCATE TABLE \"json_items\" RESTART IDENTITY") }
        }
        return driver
    }

    @Test
    fun `round-trips a non-null JSON value via bind and decode`() {
        val driver = fresh()
        val meta = Meta(nickname = "Mochi", tags = listOf("senior", "cat"))
        val row = driver.insert("json_items", mapOf("name" to "a", "metadata" to meta))
        assertEquals(meta, row["metadata"], "insert RETURNING * decodes the JSON")
        val back = driver.findRowById("json_items", row["id"]!!)!!
        assertEquals(meta, back["metadata"], "findRowById decodes the JSON")
    }

    @Test
    fun `lifecycle snapshot copy detaches nested mutable JSON values`() {
        val driver = fresh()
        val originalTags = mutableListOf("cat")
        val original = Meta(nickname = "Mochi", tags = originalTags)

        val copied = driver.copyJsonValue("json_items", "metadata", original)
        @Suppress("UNCHECKED_CAST")
        (copied.tags as MutableList<String>) += "senior"

        assertEquals(listOf("cat"), originalTags)
        assertEquals(listOf("cat", "senior"), copied.tags)
        assertNull(driver.copyJsonValue<Meta?>("json_items", "metadata", null))
    }

    @Test
    fun `round-trips a generic List column through the element serializer`() {
        val driver = fresh()
        val rects = listOf(Meta("a", listOf("x")), Meta(null, emptyList()))
        val row = driver.insert("json_items", mapOf("name" to "a", "rects" to rects))
        assertEquals(rects, row["rects"], "insert RETURNING * decodes List<Meta>")
        val back = driver.findRowById("json_items", row["id"]!!)!!
        assertEquals(rects, back["rects"], "findRowById decodes typed elements, not maps")
    }

    @Test
    fun `a wrong-type write against a generic column names the full type`() {
        val driver = fresh()
        val ex = assertFailsWith<IllegalStateException> {
            driver.insert("json_items", mapOf("name" to "a", "rects" to Meta("m", emptyList())))
        }
        assertTrue("json_items.rects" in ex.message!!, ex.message ?: "")
        // kotlinClass alone would only say kotlin.collections.List; kotlinTypeName carries the element.
        assertTrue("List<entkt.postgres.json.Meta>" in ex.message!!, ex.message ?: "")
    }

    @Test
    fun `a wrong element type passes the erased check but fails encode with field context`() {
        val driver = fresh()
        // A List of not-Meta satisfies the erased List::class isInstance check;
        // the failure surfaces inside the element serializer and must still
        // name the table, column, and expected type.
        val ex = assertFailsWith<IllegalStateException> {
            driver.insert("json_items", mapOf("name" to "a", "rects" to listOf(mapOf("nickname" to "x"))))
        }
        assertTrue("json_items.rects" in ex.message!!, ex.message ?: "")
        assertTrue("List<entkt.postgres.json.Meta>" in ex.message!!, ex.message ?: "")
        assertTrue(ex.cause != null, "original serialization failure is preserved as the cause")
    }

    @Test
    fun `round-trips a null JSON value`() {
        val driver = fresh()
        val row = driver.insert("json_items", mapOf("name" to "a", "metadata" to null))
        assertNull(row["metadata"])
        assertNull(driver.findRowById("json_items", row["id"]!!)!!["metadata"])
    }

    @Test
    fun `autoDdl creates a jsonb column`() {
        fresh()
        val sqlType = dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT data_type FROM information_schema.columns " +
                    "WHERE table_name = 'json_items' AND column_name = 'metadata'",
            ).use { st -> st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null } }
        }
        assertEquals("jsonb", sqlType)
    }

    @Test
    fun `a non-Postgres driver rejects a typed JSON schema at register`() {
        val noJson = object : DatabaseDriver by NoopDriver {
            override fun supportsTypedJson(): Boolean = false
            override fun register(schema: EntitySchema) = checkTypedJsonSupported(schema)
        }
        val ex = assertFailsWith<UnsupportedDriverCapabilityException> { noJson.register(jsonSchema) }
        assertTrue("json_items.metadata" in ex.message!!, ex.message ?: "")
        assertTrue("typed JSON" in ex.message!!, ex.message ?: "")
    }

    @Test
    fun `registering a JSON column without serializer metadata fails clearly`() {
        val noMeta = EntitySchema(
            tableName = "json_no_meta",
            idColumnName = "id",
            idStrategy = IdStrategy.AUTO_LONG,
            columns = listOf(
                ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
                // FieldType.JSON but jsonMetadata = null — must be rejected at register, not
                // deferred to first write/read.
                ColumnMetadata("metadata", FieldType.JSON, isNullable = true),
            ),
            edgeNameToEdgeMetadata = emptyMap(),
        )
        val ex = assertFailsWith<IllegalStateException> {
            PostgresDriver(dataSource).register(noMeta)
        }
        assertTrue("json_no_meta.metadata" in ex.message!!, ex.message ?: "")
        assertTrue("JsonColumnMetadata" in ex.message!!, ex.message ?: "")
    }

    @Test
    fun `a wrong-type JSON write fails with a field-named entkt error`() {
        val driver = fresh()
        val ex = assertFailsWith<IllegalStateException> {
            driver.insert("json_items", mapOf("name" to "a", "metadata" to "not a Meta"))
        }
        assertTrue("json_items.metadata" in ex.message!!, ex.message ?: "")
        assertTrue("Meta" in ex.message!!, ex.message ?: "")
    }

    @Test
    fun `decode failure includes table and column context`() {
        val driver = fresh()
        // Write a jsonb document that doesn't satisfy Meta (missing required tags).
        dataSource.connection.use { conn ->
            conn.createStatement().use {
                it.execute("INSERT INTO \"json_items\" (name, metadata) VALUES ('x', '{\"nickname\": null}'::jsonb)")
            }
        }
        val ex = assertFailsWith<IllegalStateException> {
            driver.query("json_items", emptyList(), emptyList(), null, null)
        }
        assertTrue("json_items.metadata" in ex.message!!, ex.message ?: "")
        assertTrue("Meta" in ex.message!!, ex.message ?: "")
    }

    @Test
    fun `a json schema round-trips through introspection with no drift`() {
        fresh() // autoDdl creates the jsonb table
        val typeMapper = entkt.postgres.PostgresTypeMapper()
        val desired = entkt.migrations.NormalizedSchema.fromEntitySchemas(listOf(jsonSchema), typeMapper)
        val current = entkt.postgres.PostgresIntrospector(dataSource).introspect(setOf("json_items"))

        // Sanity: the metadata column introspects as jsonb.
        assertEquals(
            "jsonb",
            current.tables.getValue("json_items").columns.first { it.name == "metadata" }.sqlType,
        )
        val diff = entkt.migrations.SchemaDiffer().diff(desired, current)
        assertTrue(diff.ops.isEmpty(), "expected no auto ops, got: ${diff.ops}")
        assertTrue(diff.manual.isEmpty(), "expected no manual ops, got: ${diff.manual}")
    }

    @Test
    fun `configured Json (ignoreUnknownKeys) decodes documents with extra keys`() {
        // Default Json rejects the extra key; a configured driver accepts it.
        dataSource.connection.use { conn ->
            PostgresDriver(dataSource, autoDdl = true).register(jsonSchema)
            conn.createStatement().use {
                it.execute("TRUNCATE TABLE \"json_items\" RESTART IDENTITY")
                it.execute(
                    "INSERT INTO \"json_items\" (name, metadata) VALUES " +
                        "('x', '{\"nickname\": \"Mochi\", \"tags\": [\"cat\"], \"extra\": 1}'::jsonb)",
                )
            }
        }
        val lenient = PostgresDriver(dataSource, jsonCodec = KotlinxJsonCodec(Json { ignoreUnknownKeys = true }))
        lenient.register(jsonSchema)
        val rows = lenient.query("json_items", emptyList(), emptyList(), null, null)
        assertEquals(Meta("Mochi", listOf("cat")), rows.single()["metadata"])
    }
}
