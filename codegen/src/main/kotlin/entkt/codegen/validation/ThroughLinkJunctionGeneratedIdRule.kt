package entkt.codegen.validation

import entkt.codegen.metadata.toIdStrategy
import entkt.runtime.driver.IdStrategy
import entkt.schema.EntSchema

/** The helpers cannot supply an id the caller would have to provide, so the junction's id must be generated. */
internal object ThroughLinkJunctionGeneratedIdRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            if (junction.schema.id.toIdStrategy() != IdStrategy.EXPLICIT) {
                continue
            }

            reasons.add(
                "${junction.description}: junction id strategy is EXPLICIT (caller-provided id); throughLink " +
                    "helpers cannot mint caller ids. Use an auto-numeric id (EntId.long() / " +
                    "EntId.int()) or a client-UUID id (EntId.uuid()), or model this " +
                    "relationship as throughEntity.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
