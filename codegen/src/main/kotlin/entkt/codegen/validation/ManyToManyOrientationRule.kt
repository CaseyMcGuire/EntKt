package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.EntSchema

/**
 * Two many-to-many declarations may share a junction and edge pair only as the two sides of one
 * relationship, with the source and target edges swapped.
 */
internal object ManyToManyOrientationRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val relationshipKeyToDeclarations = ManyToManyDeclaration.findAll(schemas).groupBy { it.relationshipKey }

        for (declarations in relationshipKeyToDeclarations.values) {
            // Three or more declarations always repeat an orientation, so this rejects them too.
            val orientationToDeclarations = declarations.groupBy { it.through.sourceEdge to it.through.targetEdge }

            for ((orientation, sameOrientation) in orientationToDeclarations) {
                if (sameOrientation.size < 2) {
                    continue
                }

                val descriptions = sameOrientation.joinToString(", ") {
                    "'${it.declaringSchema.entityName}.${it.edge.apiName}' (storage '${it.edge.name}')"
                }

                reasons.add(
                    "Same-orientation alias M2M declarations on junction '${declarations[0].junctionEntityName}' " +
                        "with orientation key (${orientation.first}, ${orientation.second}): $descriptions. " +
                        "Two declarations over one junction must be pair-swapped (the two endpoints, " +
                        "one (source, target) and the other (target, source)); multiple declarations " +
                        "sharing the same (sourceEdge, targetEdge) alias the same relationship and " +
                        "direction and aren't supported.",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
