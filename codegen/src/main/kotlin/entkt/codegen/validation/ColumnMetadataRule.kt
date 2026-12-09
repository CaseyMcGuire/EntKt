package entkt.codegen.validation

import entkt.codegen.metadata.columnMetadataFor
import entkt.schema.EntSchema

/** Resolves the schema's columns only to report why they cannot be resolved. */
internal object ColumnMetadataRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        try {
            columnMetadataFor(schema)
            return SchemaValidationResult.Valid
        } catch (e: Exception) {
            return SchemaValidationResult.Invalid(listOf(e.message ?: e.toString()))
        }
    }
}
