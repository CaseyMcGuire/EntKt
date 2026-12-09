package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.EntSchema

/** Declarations that share a junction and edge pair must all be `throughLink` or all be `throughEntity`. */
internal object ManyToManyWriteModelRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val relationshipKeyToDeclarations = ManyToManyDeclaration.findAll(schemas).groupBy { it.relationshipKey }

        for (declarations in relationshipKeyToDeclarations.values) {
            val writeModelNames = declarations.map { it.writeModelName }.toSet()
            if (writeModelNames.size < 2) {
                continue
            }

            val first = declarations[0]
            val descriptions = declarations.joinToString(", ") {
                "${it.writeModelName} on '${it.declaringSchema.entityName}.${it.edge.apiName}' " +
                    "(storage '${it.edge.name}'; junction edges ${it.through.sourceEdge}, ${it.through.targetEdge})"
            }

            reasons.add(
                "Mixed M2M write models for the same canonical relationship over junction " +
                    "'${first.junctionEntityName}' with edge pair " +
                    "{${first.through.sourceEdge}, ${first.through.targetEdge}}: " +
                    "$descriptions. The same junction edge pair must be modelled consistently — " +
                    "both sides as throughLink (pair-swapped) or both as throughEntity, not one of each.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
