package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * The helpers fill only the two foreign keys named in the declaration, so the junction cannot have
 * another `belongsTo`. [ThroughLinkJunctionNoPayloadRule] cannot catch one, because `nonForeignKeyFields`
 * leaves out every `belongsTo` column.
 */
internal object ThroughLinkJunctionTwoEdgesRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            val extraBelongsToEdges = junction.edges
                .filter { it.kind is EdgeKind.BelongsTo }
                .filter { it !== junction.sourceEdge && it !== junction.targetEdge }
            if (extraBelongsToEdges.isEmpty()) {
                continue
            }

            val names = extraBelongsToEdges.joinToString(", ") {
                val belongsTo = it.kind as EdgeKind.BelongsTo
                "'${it.apiName}' (storage '${it.name}', FK column '${belongsTo.column}' → ${it.target.entityName})"
            }

            reasons.add(
                "${junction.description}: junction declares extra belongsTo edge(s) beyond the named " +
                    "sourceEdge/targetEdge: $names. throughLink helpers only populate the two " +
                    "FK columns named in the manyToMany declaration, so any additional " +
                    "junction FK would be left unset on insert. Drop the extra edge(s) or " +
                    "model this relationship as throughEntity.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
