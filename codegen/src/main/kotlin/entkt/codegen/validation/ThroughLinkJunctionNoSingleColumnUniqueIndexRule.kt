package entkt.codegen.validation

import entkt.schema.EntSchema

/**
 * A unique index on one foreign key alone allows each endpoint one junction row, which makes the
 * relationship one-to-one.
 */
internal object ThroughLinkJunctionNoSingleColumnUniqueIndexRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            val indexes = junction.findIndexes() ?: continue
            val foreignKeyColumnNames = setOf(junction.sourceColumnName, junction.targetColumnName)

            val singleColumnUniqueIndex = indexes.firstOrNull {
                it.unique && it.fields.size == 1 && it.fields.single() in foreignKeyColumnNames
            }
            if (singleColumnUniqueIndex == null) {
                continue
            }

            reasons.add(
                "${junction.description}: junction declares unique single-column index " +
                    "'${singleColumnUniqueIndex.name}' " +
                    "on '${singleColumnUniqueIndex.fields.single()}'; this constrains each endpoint " +
                    "to at most one junction row, turning the M2M into 1:1 and breaking helper " +
                    "semantics. Drop the `.unique()` (a non-unique single-column index for " +
                    "join planning is fine) or model this relationship as throughEntity.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
