package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema
import entkt.schema.OnDelete
import entkt.schema.OnUpdate

/** A required edge's foreign key is NOT NULL, so no referential action can set it to null. */
internal object NoSetNullOnRequiredEdgeRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (edge in schema.edges()) {
            val kind = edge.kind
            if (kind !is EdgeKind.BelongsTo || !kind.required) {
                continue
            }

            if (kind.onDelete == OnDelete.SET_NULL) {
                reasons.add(
                    "Schema '${schema.entityName}': onDelete SET_NULL is incompatible with required edges — " +
                        "edge '${edge.name}' cannot be both required (NOT NULL) and SET_NULL on delete",
                )
            }
            if (kind.onUpdate == OnUpdate.SET_NULL) {
                reasons.add(
                    "Schema '${schema.entityName}': onUpdate SET_NULL is incompatible with required edges — " +
                        "edge '${edge.name}' cannot be both required (NOT NULL) and SET_NULL on update",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
