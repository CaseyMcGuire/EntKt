package entkt.runtime

import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.RequiredOneConstraint
import entkt.runtime.driver.findConstraintNameClashes
import entkt.schema.FieldType
import kotlin.test.Test
import kotlin.test.assertEquals

class ConstraintNameClashesTest {

    private val idColumn = ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true)

    /** A `posts` schema with [foreignKeyColumns] after the id, and [requiredOneConstraints]. */
    private fun posts(
        vararg foreignKeyColumns: ColumnMetadata,
        table: String = "posts",
        requiredOneConstraints: List<RequiredOneConstraint> = emptyList(),
    ) = EntitySchema(
        tableName = table,
        idColumnName = "id",
        idStrategy = IdStrategy.AUTO_LONG,
        columns = listOf(idColumn) + foreignKeyColumns,
        edgeNameToEdgeMetadata = emptyMap(),
        requiredOneConstraints = requiredOneConstraints,
    )

    /** A required FK column to `users`, named [constraintName] or by default when it is null. */
    private fun foreignKeyColumn(name: String, constraintName: String? = null) = ColumnMetadata(
        name,
        FieldType.LONG,
        isNullable = false,
        foreignKey = ForeignKeyRef("users", "id", constraintName = constraintName),
    )

    private fun clashesOf(schema: EntitySchema): List<String> = schema.findConstraintNameClashes { it }

    @Test
    fun `distinct names produce no clash`() {
        val schema = posts(
            foreignKeyColumn("author_id"),
            foreignKeyColumn("editor_id", constraintName = "fk_post_editor"),
            requiredOneConstraints = listOf(RequiredOneConstraint("cover", "covers", "post_id")),
        )

        assertEquals(emptyList(), clashesOf(schema))
    }

    @Test
    fun `a declared name that is another key's default name is a clash`() {
        val schema = posts(
            foreignKeyColumn("author_id", constraintName = "fk_posts_editor_id"),
            foreignKeyColumn("editor_id"),
        )

        assertEquals(
            listOf(
                "Table 'posts' would have 2 constraints named 'fk_posts_editor_id': the foreign key on author_id " +
                    "and the foreign key on editor_id — a constraint's name must be unique within its table",
            ),
            clashesOf(schema),
        )
    }

    @Test
    fun `a foreign key named like the primary key is a clash`() {
        val schema = posts(foreignKeyColumn("author_id", constraintName = "posts_pkey"))

        assertEquals(
            listOf(
                "Table 'posts' would have 2 constraints named 'posts_pkey': the primary key and the foreign key " +
                    "on author_id — a constraint's name must be unique within its table",
            ),
            clashesOf(schema),
        )
    }

    @Test
    fun `the primary key name keeps at most 58 characters of a long table name`() {
        val longTable = "t".repeat(60)
        val schema = posts(
            foreignKeyColumn("author_id", constraintName = "t".repeat(58) + "_pkey"),
            table = longTable,
        )

        assertEquals(1, clashesOf(schema).size)
    }

    @Test
    fun `a foreign key named like the reverse key of a required hasOne is a clash`() {
        val schema = posts(
            foreignKeyColumn("author_id", constraintName = "required_one_posts_cover"),
            requiredOneConstraints = listOf(RequiredOneConstraint("cover", "covers", "post_id")),
        )

        assertEquals(
            listOf(
                "Table 'posts' would have 2 constraints named 'required_one_posts_cover': the foreign key on " +
                    "author_id and the reverse key of required hasOne 'cover' — a constraint's name must be " +
                    "unique within its table",
            ),
            clashesOf(schema),
        )
    }

    @Test
    fun `names that the database would store identically are a clash`() {
        val schema = posts(
            foreignKeyColumn("author_id", constraintName = "fk_shared_prefix_one"),
            foreignKeyColumn("editor_id", constraintName = "fk_shared_prefix_two"),
        )

        // A stand-in for the driver's shortening: both names become "fk_shared_prefix".
        val clashes = schema.findConstraintNameClashes { name -> name.take(16) }

        assertEquals(1, clashes.size)
    }
}
