package entkt.codegen.validation

import entkt.schema.EntSchema

/** The junction needs a non-partial unique index on its two foreign keys, in either order. */
internal object ThroughLinkJunctionUniquePairIndexRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            val indexes = junction.findIndexes() ?: continue
            val sourceColumnName = junction.sourceColumnName
            val targetColumnName = junction.targetColumnName

            val hasUniquePairIndex = indexes.any {
                it.unique &&
                    it.where == null &&
                    it.fields.size == 2 &&
                    it.fields.toSet() == setOf(sourceColumnName, targetColumnName)
            }
            if (hasUniquePairIndex) {
                continue
            }

            reasons.add(
                "${junction.description}: junction is missing a non-partial unique composite index on the " +
                    "pair ($sourceColumnName, $targetColumnName) (either column order). Declare one with " +
                    "`index(\"<name>\", <source_fk>, <target_fk>).unique()` (no `.where(...)`), " +
                    "or model this relationship as throughEntity.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
