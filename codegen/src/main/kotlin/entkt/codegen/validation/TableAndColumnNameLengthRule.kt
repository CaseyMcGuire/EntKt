package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.ColumnDescriptor
import entkt.schema.EntSchema

/**
 * A table or column name must be short enough that PostgreSQL does not truncate it, because a
 * truncated name never matches its declaration again. Index and constraint names are not checked:
 * normalizeIdentifier shortens them.
 */
internal object TableAndColumnNameLengthRule : SchemaValidationRule.PerSchema {
    /** PostgreSQL NAMEDATALEN - 1: identifiers beyond this are silently truncated. */
    private const val MAX_IDENTIFIER_BYTES = 63

    override fun validate(schema: EntSchema): SchemaValidationResult {
        val columnNames = ColumnDescriptor.allOf(schema).map { column -> column.name }
        val kindAndIdentifierPairs = listOf("table" to schema.tableName) + columnNames.map { columnName -> "column" to columnName }
        val reasons = mutableListOf<String>()
        for ((kind, identifier) in kindAndIdentifierPairs) {
            val byteCount = identifier.toByteArray(Charsets.UTF_8).size
            if (byteCount > MAX_IDENTIFIER_BYTES) {
                reasons.add(
                    "Schema '${schema.entityName}': $kind name '$identifier' is $byteCount bytes, but PostgreSQL " +
                        "silently truncates identifiers longer than $MAX_IDENTIFIER_BYTES bytes (quoted or not). " +
                        "The truncated name would permanently desynchronize the migration differ from " +
                        "the database — shorten the name.",
                )
            }
        }
        return SchemaValidationResult.fromReasons(reasons)
    }
}
