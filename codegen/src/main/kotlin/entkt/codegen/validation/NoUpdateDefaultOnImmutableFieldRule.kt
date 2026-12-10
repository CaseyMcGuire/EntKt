package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** An immutable field is never updated, so it cannot also have an update default. */
internal object NoUpdateDefaultOnImmutableFieldRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (field in schema.fields()) {
            if (field.immutable && field.updateDefault != null) {
                reasons.add(
                    "Schema '${schema.entityName}': field '${field.name}' cannot be both immutable and have an " +
                        "updateDefault — immutable fields are never updated",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
