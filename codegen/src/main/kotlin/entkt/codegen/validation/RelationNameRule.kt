package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.ColumnDescriptor
import entkt.codegen.metadata.columnMetadataFor
import entkt.schema.EntSchema
import entkt.schema.Index

/**
 * PostgreSQL keeps tables and indexes in one namespace, so an index name can collide with a
 * table name or with an index on another table.
 */
internal object RelationNameRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val relationOwners = mutableMapOf<String, String>()
        for (schema in schemas) {
            relationOwners[schema.tableName] = "table '${schema.entityName}'"
        }
        for (schema in schemas) {
            val table = schema.tableName
            val indexes: List<Index>
            val columns: List<ColumnDescriptor>
            try {
                indexes = schema.indexes()
                columns = columnMetadataFor(schema)
            } catch (e: Exception) {
                // IndexHelperRule and ColumnMetadataRule report why these cannot be resolved.
                continue
            }
            for (idx in indexes) {
                val prev = relationOwners.put(idx.name, "index '${idx.name}' on '${schema.entityName}'")
                if (prev != null) {
                    reasons.add(
                        "Index name '${idx.name}' on schema '${schema.entityName}' collides with " +
                            "$prev — relation names must be globally unique",
                    )
                }
            }
            // The Postgres driver creates idx_<table>_<col>_unique for every unique column that is
            // not the primary key.
            for (col in columns) {
                if (!col.unique || col.primaryKey) continue
                val synth = "idx_${table}_${col.name}_unique"
                val prev = relationOwners.put(synth, "synthesized unique index '$synth' on '${schema.entityName}'")
                if (prev != null) {
                    reasons.add(
                        "Synthesized unique index '$synth' for column '${col.name}' on " +
                            "schema '${schema.entityName}' collides with $prev — " +
                            "relation names must be globally unique",
                    )
                }
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
