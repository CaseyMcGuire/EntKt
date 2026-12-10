package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** NaN and the infinities have no portable SQL literal, and generated Kotlin would emit a bare `NaN` token. */
internal object FiniteDefaultRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (field in schema.fields()) {
            val defaultValue = field.default
            val isNonFiniteDouble = defaultValue is Double && !defaultValue.isFinite()
            val isNonFiniteFloat = defaultValue is Float && !defaultValue.isFinite()

            if (isNonFiniteDouble || isNonFiniteFloat) {
                reasons.add(
                    "Schema '${schema.entityName}': field '${field.name}' default must be a finite number, " +
                        "got $defaultValue",
                )
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
