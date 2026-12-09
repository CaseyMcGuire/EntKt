package entkt.codegen.validation

import entkt.codegen.apiName
import entkt.codegen.metadata.scalarFields
import entkt.schema.EntSchema

/** The helpers bypass the junction's repo, so a payload field would skip its defaults, hooks and validation. */
internal object ThroughLinkJunctionNoPayloadRule : SchemaValidationRule.AcrossSchemas {
    override fun validate(schemas: List<EntSchema>): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (junction in ThroughLinkJunction.findAll(schemas)) {
            val payloadFields = scalarFields(junction.schema)
            if (payloadFields.isEmpty()) {
                continue
            }

            val names = payloadFields.joinToString(", ") { "'${it.apiName}' (column '${it.name}')" }

            reasons.add(
                "${junction.description}: junction carries payload field(s) $names besides the id and the two " +
                    "FK columns; throughLink helpers bypass the junction repo, so payload " +
                    "fields would silently skip defaults/hooks/validation. Move these fields " +
                    "to a domain-entity junction declared with throughEntity, or drop them.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
