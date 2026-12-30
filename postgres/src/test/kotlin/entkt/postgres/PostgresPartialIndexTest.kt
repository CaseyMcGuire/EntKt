package entkt.postgres

import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.IndexMetadata
import entkt.schema.FieldType
import kotlin.test.BeforeTest
import kotlin.test.Test

class PostgresPartialIndexTest {
  private val activeStatus = IndexMetadata(
    columnNames = listOf("status"),
    isUnique = false,
    name = "idx_partial_active_status",
    whereClause = "status = 'active'",
  )

  private val docs = EntitySchema(
    tableName = "partial_index_docs",
    idColumnName = "id",
    idStrategy = IdStrategy.AUTO_LONG,
    columns = listOf(
      ColumnMetadata("id", FieldType.LONG, isNullable = false, isPrimaryKey = true),
      ColumnMetadata("status", FieldType.STRING, isNullable = false),
    ),
    edgeNameToEdgeMetadata = emptyMap(),
    indexes = listOf(activeStatus),
  )

  @BeforeTest
  fun resetTable() {
    SharedPostgres.dataSource.connection.use { conn ->
      conn.createStatement().use { it.execute("DROP TABLE IF EXISTS \"partial_index_docs\"") }
    }
  }

  @Test
  fun `a partial index predicate matches its declaration after the database rewrites it`() {
    // PostgreSQL reports the predicate as ((status = 'active'::text)). The second call fails
    // unless the two forms compare equal.
    PostgresTables.create(SharedPostgres.dataSource, listOf(docs))
    PostgresTables.create(SharedPostgres.dataSource, listOf(docs))
  }
}
