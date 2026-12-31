package entkt.schema

/**
 * A typed reference to a declared field on an [EntSchema]. Field handles
 * are returned by field builder methods (`string(...)`, `long(...)`, etc.)
 * and can be used as linkage inputs for `index(...)` and `.field(...)`.
 *
 * The type parameter [T] carries the field's value type so that
 * codegen-time validation can verify FK type compatibility.
 *
 * Sealed, so every handle is a field that a schema declared.
 */
sealed interface FieldHandle<out T> : IndexableColumn {
  val fieldType: FieldType
}
