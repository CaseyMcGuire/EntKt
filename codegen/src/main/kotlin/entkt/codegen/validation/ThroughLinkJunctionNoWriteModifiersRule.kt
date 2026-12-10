package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.schema.EdgeKind
import entkt.schema.EntSchema

/**
 * The helpers insert and delete junction rows through the driver and never update them, so a
 * modifier that acts on writes through the repo would not apply to a junction edge or its field.
 */
internal object ThroughLinkJunctionNoWriteModifiersRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            val description = junction.description
            val columnNameToField = junction.schema.fields().associateBy { it.name }

            for ((sideName, edge) in junction.sideNameToEdge) {
                val belongsTo = edge.kind as EdgeKind.BelongsTo
                if (belongsTo.immutable) {
                    reasons.add(
                        "$description: $sideName FK edge '${edge.apiName}' (storage '${edge.name}') " +
                            "is `.immutable()`; " +
                            "throughLink helpers never update junction rows, so the marker adds " +
                            "no enforcement on this path. Drop it or use throughEntity.",
                    )
                }

                // A synthesized foreign key has no backing field, so there is nothing more to check.
                val backing = columnNameToField[belongsTo.column] ?: continue

                if (backing.sensitive) {
                    reasons.add(
                        "$description: $sideName FK backing field '${backing.apiName}' (column '${backing.name}') " +
                            "is `.sensitive()`; " +
                            "throughLink helpers bypass junction toString redaction, so the " +
                            "modifier would silently not apply. Drop it or use throughEntity.",
                    )
                }

                if (backing.default != null) {
                    reasons.add(
                        "$description: $sideName FK backing field '${backing.apiName}' (column '${backing.name}') " +
                            "has a `.default(...)`; " +
                            "throughLink helpers insert junction rows directly through the driver " +
                            "and never apply field defaults. Drop the default or use throughEntity.",
                    )
                }

                if (backing.updateDefault != null) {
                    reasons.add(
                        "$description: $sideName FK backing field '${backing.apiName}' (column '${backing.name}') " +
                            "has an " +
                            "`.updateDefault(...)`; throughLink helpers do not update junction " +
                            "rows after insert, so the marker is inert. Drop it or use throughEntity.",
                    )
                }

                if (backing.immutable) {
                    reasons.add(
                        "$description: $sideName FK backing field '${backing.apiName}' (column '${backing.name}') " +
                            "is `.immutable()`; " +
                            "throughLink helpers never update junction rows, so the marker adds " +
                            "no enforcement on this path. Drop it or use throughEntity.",
                    )
                }

                // No check for a unique backing field: BackingFieldUniquenessRule requires its edge to
                // be unique too, and ThroughLinkJunctionNoUniqueEdgeRule rejects that.
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
