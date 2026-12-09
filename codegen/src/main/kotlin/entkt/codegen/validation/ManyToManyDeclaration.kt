package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.ManyToManyThrough

/** One `manyToMany` edge and the schema that declares it. */
internal class ManyToManyDeclaration(
    val declaringSchema: EntSchema,
    val edge: Edge,
    val through: ManyToManyThrough,
) {
    val junctionEntityName: String
        get() = through.junction.entityName

    /** Declarations with one key are over the same junction and the same pair of its edges. */
    val relationshipKey: ManyToManyRelationshipKey
        get() = ManyToManyRelationshipKey(junctionEntityName, setOf(through.sourceEdge, through.targetEdge))

    /** The DSL call that chose how junction rows are written: `throughLink` or `throughEntity`. */
    val writeModelName: String
        get() = when (through) {
            is ManyToManyThrough.LinkTable -> "throughLink"
            is ManyToManyThrough.ThroughEntity -> "throughEntity"
        }

    companion object {
        /** Lists every `manyToMany` edge that [schemas] declare. */
        fun findAll(schemas: List<EntSchema>): List<ManyToManyDeclaration> {
            val declarations = mutableListOf<ManyToManyDeclaration>()

            for (schema in schemas) {
                for (edge in schema.edges()) {
                    val manyToMany = edge.kind as? EdgeKind.ManyToMany ?: continue
                    declarations.add(ManyToManyDeclaration(schema, edge, manyToMany.through))
                }
            }

            return declarations
        }
    }
}
