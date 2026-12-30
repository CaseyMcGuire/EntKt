package entkt.postgres

import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.schema.FieldType
import entkt.schema.OnDelete
import entkt.schema.OnUpdate
import org.postgresql.util.PSQLException
import javax.sql.DataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Mutually referencing tables: a user has an optional pinned post, a
// post has a required author. No creation order satisfies both if the
// FK is inline in CREATE TABLE.
private val CYC_USERS = EntitySchema(
  tableName = "cyc_users",
  idColumnName = "id",
  idStrategy = IdStrategy.AUTO_LONG,
  columns = listOf(
    ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
    ColumnMetadata(
      "pinned_post_id",
      FieldType.LONG,
      isNullable = true,
      foreignKey = ForeignKeyRef("cyc_posts", "id", OnDelete.SET_NULL),
    ),
  ),
  edgeNameToEdgeMetadata = emptyMap(),
)

private val CYC_POSTS = EntitySchema(
  tableName = "cyc_posts",
  idColumnName = "id",
  idStrategy = IdStrategy.AUTO_LONG,
  columns = listOf(
    ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
    ColumnMetadata(
      "author_id",
      FieldType.LONG,
      isNullable = false,
      foreignKey = ForeignKeyRef("cyc_users", "id", OnDelete.CASCADE),
    ),
  ),
  edgeNameToEdgeMetadata = emptyMap(),
)

/** Two tables that reference each other can be created, whichever comes first in the list. */
class PostgresCyclicForeignKeyTest {

  private val dataSource: DataSource = SharedPostgres.dataSource

  private fun dropAll() {
    dataSource.connection.use { conn ->
      conn.createStatement().use {
        it.execute("DROP TABLE IF EXISTS cyc_posts, cyc_users CASCADE")
      }
    }
  }

  /**
   * Constraint names actually present on [table], per the catalog.
   * Empty when the table doesn't exist — `to_regclass` returns null
   * rather than raising, so "never created" reads as "no constraints"
   * instead of blowing up the assertion.
   */
  private fun foreignKeyNames(table: String): List<String> =
    dataSource.connection.use { conn ->
      conn.prepareStatement(
        "SELECT conname FROM pg_constraint WHERE conrelid = to_regclass(?) AND contype = 'f' ORDER BY conname",
      ).use { stmt ->
        stmt.setString(1, table)
        stmt.executeQuery().use { rs ->
          buildList { while (rs.next()) add(rs.getString(1)) }
        }
      }
    }

  @Test
  fun `creates a cycle when the dependent table comes first`() {
    dropAll()

    // cyc_posts.author_id points at a table created later in the batch.
    PostgresTables.create(dataSource, listOf(CYC_POSTS, CYC_USERS))

    assertEquals(listOf("fk_cyc_posts_author_id"), foreignKeyNames("cyc_posts"))
    assertEquals(listOf("fk_cyc_users_pinned_post_id"), foreignKeyNames("cyc_users"))
  }

  @Test
  fun `creates a cycle when the other table comes first`() {
    dropAll()

    PostgresTables.create(dataSource, listOf(CYC_USERS, CYC_POSTS))

    assertEquals(listOf("fk_cyc_posts_author_id"), foreignKeyNames("cyc_posts"))
    assertEquals(listOf("fk_cyc_users_pinned_post_id"), foreignKeyNames("cyc_users"))
  }

  @Test
  fun `the constraints are real and enforced`() {
    dropAll()
    PostgresTables.create(dataSource, listOf(CYC_POSTS, CYC_USERS))
    val driver = PostgresDriver(dataSource)
    driver.registerAll(listOf(CYC_POSTS, CYC_USERS))

    // Splitting the FK out of CREATE TABLE must not weaken it.
    val ex = assertFailsWith<PSQLException> {
      driver.insert("cyc_posts", mapOf("author_id" to 999_999L))
    }
    assertEquals("23503", ex.sqlState)

    // And a satisfied reference still inserts.
    val user = driver.insert("cyc_users", mapOf("pinned_post_id" to null))
    val post = driver.insert("cyc_posts", mapOf("author_id" to user["id"]))
    assertTrue(post["id"] != null)
  }

  /** Which of the two tables exist in the database. */
  private fun existingTables(): List<String> =
    dataSource.connection.use { conn ->
      conn.createStatement().use { stmt ->
        stmt.executeQuery(
          "SELECT table_name FROM information_schema.tables " +
            "WHERE table_schema = 'public' AND table_name IN ('cyc_posts', 'cyc_users') " +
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

  /** The posts schema, with its required `author_id` referencing users through [authorReference]. */
  private fun postsReferencingAuthorThrough(authorReference: ForeignKeyRef): EntitySchema =
    CYC_POSTS.copy(
      columns = listOf(
        ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
        ColumnMetadata("author_id", FieldType.LONG, isNullable = false, foreignKey = authorReference),
      ),
    )

  @Test
  fun `a schema with SET NULL on a required column creates nothing`() {
    val invalidAuthorReferences = listOf(
      ForeignKeyRef("cyc_users", "id", OnDelete.SET_NULL),
      ForeignKeyRef("cyc_users", "id", OnDelete.CASCADE, OnUpdate.SET_NULL),
    )

    for (authorReference in invalidAuthorReferences) {
      dropAll()
      val invalidPosts = postsReferencingAuthorThrough(authorReference)

      assertFailsWith<IllegalArgumentException>("$authorReference") {
        PostgresTables.create(dataSource, listOf(invalidPosts, CYC_USERS))
      }

      assertEquals(emptyList(), existingTables(), "the rejected schemas must not have created tables")
    }
  }

}
