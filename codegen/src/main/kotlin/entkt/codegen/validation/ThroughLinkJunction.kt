package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.entityName
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.Index
import entkt.schema.ManyToManyThrough

/**
 * One `throughLink` declaration with its junction and the junction's two edges. `throughLink`
 * helpers write junction rows straight through the driver, without the junction's repo, so each
 * `ThroughLinkJunction...` rule rejects a junction that those writes would get wrong.
 */
internal class ThroughLinkJunction(
    val declaration: ManyToManyDeclaration,
    /** Every edge the junction declares, which includes [sourceEdge] and [targetEdge]. */
    val edges: List<Edge>,
    val sourceEdge: Edge,
    val targetEdge: Edge,
    /** True when the relationship's other side also declares a `throughLink` over this pair. */
    val isTwoSided: Boolean,
) {
    val schema: EntSchema
        get() = declaration.through.junction

    val sourceColumnName: String
        get() = (sourceEdge.kind as EdgeKind.BelongsTo).column

    val targetColumnName: String
        get() = (targetEdge.kind as EdgeKind.BelongsTo).column

    /** The two named edges under the side each is on, for rules that check both the same way. */
    val sideNameToEdge: Map<String, Edge>
        get() = linkedMapOf("source" to sourceEdge, "target" to targetEdge)

    /** Names the declaration at the start of every reason. */
    val description: String
        get() = "throughLink edge '${declaration.declaringSchema.entityName}.${declaration.edge.apiName}' " +
            "(storage '${declaration.edge.name}', junction '${declaration.junctionEntityName}')"

    /** The junction's indexes, or null when they cannot be resolved; `IndexHelperRule` reports why. */
    fun findIndexes(): List<Index>? =
        try {
            schema.indexes()
        } catch (e: Exception) {
            null
        }

    companion object {
        /** Lists every `throughLink` declaration in [schemas] with its junction. */
        fun findAll(schemas: List<EntSchema>): List<ThroughLinkJunction> {
            val declarations = ManyToManyDeclaration.findAll(schemas)
                .filter { it.through is ManyToManyThrough.LinkTable }
            val relationshipKeyToCount = declarations.groupingBy { it.relationshipKey }.eachCount()
            val junctions = mutableListOf<ThroughLinkJunction>()

            for (declaration in declarations) {
                val through = declaration.through
                val edges = through.junction.edges()

                junctions.add(
                    ThroughLinkJunction(
                        declaration = declaration,
                        edges = edges,
                        sourceEdge = edges.first { it.name == through.sourceEdge },
                        targetEdge = edges.first { it.name == through.targetEdge },
                        isTwoSided = relationshipKeyToCount[declaration.relationshipKey] == 2,
                    ),
                )
            }

            return junctions
        }
    }
}
