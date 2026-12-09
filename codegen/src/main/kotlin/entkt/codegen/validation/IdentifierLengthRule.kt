package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.columnMetadataFor
import entkt.schema.EntSchema

/**
 * Only table and column names are checked: index and constraint names are shortened by
 * normalizeIdentifier, but a truncated table or column name never matches its declaration again.
 */
internal object IdentifierLengthRule : SchemaValidationRule.PerSchema {
    /** PostgreSQL NAMEDATALEN - 1: identifiers beyond this are silently truncated. */
    private const val MAX_IDENTIFIER_BYTES = 63

    override fun validate(schema: EntSchema): SchemaValidationResult {
        val columnNames = try {
            columnMetadataFor(schema).map { column -> column.name }
        } catch (e: Exception) {
            // ColumnMetadataRule reports why the columns cannot be resolved.
            emptyList()
        }
        val kindAndIdentifierPairs = listOf("table" to schema.tableName) + columnNames.map { columnName -> "column" to columnName }
        val reasons = mutableListOf<String>()
        for ((kind, identifier) in kindAndIdentifierPairs) {
            val byteCount = identifier.toByteArray(Charsets.UTF_8).size
            if (byteCount > MAX_IDENTIFIER_BYTES) {
                reasons.add(
                    "${schema.entityName}: $kind name '$identifier' is $byteCount bytes, but PostgreSQL silently " +
                        "truncates identifiers longer than $MAX_IDENTIFIER_BYTES bytes (quoted or not). " +
                        "The truncated name would permanently desynchronize the migration differ from " +
                        "the database — shorten the name.",
                )
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
