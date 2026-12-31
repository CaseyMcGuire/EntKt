package entkt.runtime.result

/**
 * An entity's id, as a field name and a value. It lets a privacy denial or an absent target name
 * its row without holding the entity or its other fields.
 */
data class EntityKey(
  val field: String,
  val value: Any,
)
