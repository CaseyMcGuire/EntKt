package entkt.codegen.validation

import entkt.schema.EntSchema

/** Each edge must be one that `EntSchema.resolveEdges` can resolve among the schemas. */
internal object ResolvableEdgeRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult =
        SchemaValidationResult.fromReasons(EntSchema.findEdgeResolutionProblems(schemas))
}
