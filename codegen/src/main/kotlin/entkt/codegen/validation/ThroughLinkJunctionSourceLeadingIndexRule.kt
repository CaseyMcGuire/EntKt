package entkt.codegen.validation

import entkt.schema.EntSchema

/**
 * Each side of a two-sided relationship reads by its own source foreign key, so the junction needs
 * an index that leads with it; the unique pair index covers only one side. A lone declaration is
 * exempt, so its reads can be sequential scans when its pair index leads with the target key.
 */
internal object ThroughLinkJunctionSourceLeadingIndexRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            if (!junction.isTwoSided) {
                continue
            }

            val indexes = junction.findIndexes() ?: continue
            val sourceColumnName = junction.sourceColumnName
            val targetColumnName = junction.targetColumnName

            val hasSourceLeadingIndex = indexes.any { it.where == null && it.fields.firstOrNull() == sourceColumnName }
            if (hasSourceLeadingIndex) {
                continue
            }

            reasons.add(
                "${junction.description} is one side of a two-sided link table, so it reads by its source FK " +
                    "'$sourceColumnName', but the junction has no non-partial index leading with " +
                    "'$sourceColumnName'. Declare one leading with the source FK, e.g. " +
                    "`index(\"<name>\", <$sourceColumnName field>, <$targetColumnName field>)` " +
                    "(unique or not). The unique pair index only covers the side it leads with.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
