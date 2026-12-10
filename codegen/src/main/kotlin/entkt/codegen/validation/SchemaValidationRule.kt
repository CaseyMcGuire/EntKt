package entkt.codegen.validation

import entkt.schema.EntSchema

/** One check that schemas must pass. A rule reports every problem it finds and never throws. */
internal sealed interface SchemaValidationRule {
    /** A rule about one schema on its own. */
    sealed interface PerSchema : SchemaValidationRule {
        fun validate(schema: EntSchema): SchemaValidationResult
    }

    /** A rule about how the schemas fit together. */
    sealed interface AcrossSchemas : SchemaValidationRule {
        fun validate(schemas: List<EntSchema>): SchemaValidationResult
    }
}
