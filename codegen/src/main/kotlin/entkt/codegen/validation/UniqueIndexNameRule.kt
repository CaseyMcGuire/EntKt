package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.ColumnDescriptor
import entkt.schema.EntSchema

/**
 * PostgreSQL keeps tables and indexes in one namespace, so an index name can collide with a
 * table name or with an index on another table.
 */
internal object UniqueIndexNameRule : SchemaValidationRule.AcrossSchemas {
  override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
    val reasons = mutableListOf<String>()
    val relationOwners = mutableMapOf<String, String>()
    for (schema in schemas) {
      relationOwners[schema.tableName] = "table '${schema.entityName}'"
    }
    for (schema in schemas) {
      val table = schema.tableName
      val indexes = schema.indexes()
      val columns = ColumnDescriptor.allOf(schema)
      for (idx in indexes) {
        val prev = relationOwners.put(idx.name, "index '${idx.name}' on '${schema.entityName}'")
        if (prev != null) {
          reasons.add(
            "Index name '${idx.name}' on schema '${schema.entityName}' collides with " +
              "$prev — relation names must be globally unique",
          )
        }
      }
      // Every unique column that is not the primary key has an index of its own.
      for (col in columns) {
        val uniqueIndex = col.uniqueIndex
        if (uniqueIndex == null || col.primaryKey) continue
        val indexName = uniqueIndex.resolveName(table, col.name)
        val prev = relationOwners.put(indexName, "unique index '$indexName' on '${schema.entityName}'")
        if (prev != null) {
          reasons.add(
            "Unique index '$indexName' for column '${col.name}' on " +
              "schema '${schema.entityName}' collides with $prev — " +
              "relation names must be globally unique",
          )
        }
      }
    }
    return SchemaValidationResult.fromReasons(reasons)
  }
}
