package entkt.codegen.validation

import entkt.codegen.entityName
import entkt.schema.EntSchema

/**
 * A unique field makes the relationship one-to-one, so the edge it backs must say so too. When both
 * declare the unique index, they must declare the same one.
 */
internal object BackingFieldUniquenessRule : SchemaValidationRule.PerSchema {
  override fun validate(schema: EntSchema): SchemaValidationResult {
    val reasons = mutableListOf<String>()

    for (fieldBackedEdge in FieldBackedEdge.findAll(schema)) {
      val fieldUniqueIndex = fieldBackedEdge.backingField.uniqueIndex ?: continue
      val edgeUniqueIndex = fieldBackedEdge.kind.uniqueIndex

      if (edgeUniqueIndex == null) {
        reasons.add(
          "Schema '${schema.entityName}': ${fieldBackedEdge.description} does not declare " +
            ".uniqueIndex() but its ${fieldBackedEdge.backingFieldDescription} has a unique index — " +
            "add .uniqueIndex() to the edge or remove .uniqueIndex() from the field",
        )
      } else if (edgeUniqueIndex != fieldUniqueIndex) {
        reasons.add(
          "Schema '${schema.entityName}': ${fieldBackedEdge.description} and its " +
            "${fieldBackedEdge.backingFieldDescription} declare different unique indexes — " +
            "give .uniqueIndex() the same name on both, or remove it from the field",
        )
      }
    }

    return SchemaValidationResult.fromReasons(reasons)
  }
}
