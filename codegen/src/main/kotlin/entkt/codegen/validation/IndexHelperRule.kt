package entkt.codegen.validation

import entkt.codegen.query.indexHelperTree
import entkt.schema.EntSchema

/** Builds the index-helper tree only to report the name collisions that would fail generation. */
internal object IndexHelperRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        try {
            indexHelperTree(schema)
            return SchemaValidationResult.Valid
        } catch (e: Exception) {
            return SchemaValidationResult.Invalid(listOf(e.message ?: e.toString()))
        }
    }
}
