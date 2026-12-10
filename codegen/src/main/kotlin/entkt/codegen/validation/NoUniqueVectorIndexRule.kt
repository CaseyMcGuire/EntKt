package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/** A pgvector index has no UNIQUE form. */
internal object NoUniqueVectorIndexRule : SchemaValidationRule.PerSchema {
    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()

        for (index in schema.indexes()) {
            // Only a `postgresVectorIndex(...)` can name an access method.
            val isVectorIndex = index.using != null

            if (isVectorIndex && index.unique) {
                reasons.add("Schema '${schema.entityName}': pgvector index '${index.name}' cannot be UNIQUE")
            }
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
