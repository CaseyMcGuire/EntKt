package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.codegen.metadata.IndexGenerationSpec
import entkt.codegen.metadata.IndexPrefixNode
import entkt.schema.EntSchema

/** A named index accessor lives in the generated `indexes` object, beside its members and the column helpers. */
internal object UniqueIndexAccessorNameRule : SchemaValidationRule.PerSchema {
    /** Members every generated `indexes` object has before any accessor is added. */
    private val EXISTING_MEMBER_NAMES: List<String> = listOf(
        "driver", "client", "equals", "hashCode", "toString", "getClass", "wait", "notify", "notifyAll",
    )

    override fun validate(schema: EntSchema): SchemaValidationResult {
        val reasons = mutableListOf<String>()
        val root = IndexPrefixNode.rootOf(schema) ?: return SchemaValidationResult.Valid
        val nameToOwner = mutableMapOf<String, String>()

        for (memberName in EXISTING_MEMBER_NAMES) {
            nameToOwner[memberName] = "existing member '$memberName'"
        }
        for (child in root.children) {
            val helperName = child.column.propertyName
            nameToOwner[helperName] = "column helper '$helperName'"
        }

        for (index in IndexGenerationSpec.allOf(schema)) {
            val accessorName = index.declarationName ?: continue
            val previousOwner = nameToOwner.put(accessorName, "index '${index.name}'") ?: continue

            reasons.add(
                "Schema '${schema.entityName}': named index accessor '$accessorName' for index '${index.name}' " +
                    "collides with $previousOwner in the indexes namespace. Rename the index declaration.",
            )
        }

        return SchemaValidationResult.fromReasons(reasons)
    }
}
