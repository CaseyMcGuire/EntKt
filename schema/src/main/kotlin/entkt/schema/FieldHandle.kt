package entkt.schema

/**
 * A typed reference to a field a schema declares. The field builders return one, and `index(...)`
 * and `.field(...)` accept one. `T` is the field's value type.
 */
sealed interface FieldHandle<out T> : IndexableColumn {
  val fieldType: FieldType
}
