package entkt.runtime.result

/**
 * A type-erased runtime wrapper around an entity's generated ID field.
 * Permits trusted callers to correlate a privacy denial or absent
 * target with a concrete row without exposing the hydrated entity or
 * its non-key fields.
 *
 * [field] is the schema field name (e.g. `"id"`); [value] is the key's
 * runtime value. Erased because exception types cannot be generic on
 * the JVM and denial payloads must not depend on generated entity
 * classes.
 */
data class EntityKey(
  val field: String,
  val value: Any,
)
