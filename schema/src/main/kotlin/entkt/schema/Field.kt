package entkt.schema

data class Field(
  val name: String,
  val type: FieldType,
  val nullable: Boolean = false,
  /** The column's own unique index, or null when it has none. */
  val uniqueIndex: ColumnUniqueIndex? = null,
  val immutable: Boolean = false,
  val sensitive: Boolean = false,
  val default: Any? = null,
  val updateDefault: UpdateDefault? = null,
  val enumClass: kotlin.reflect.KClass<out Enum<*>>? = null,
  val comment: String? = null,
  /**
   * The name of the `val` that declared the field, which every generated field API uses. [name] is the
   * column. Null only for a builder that was never bound, which [EntSchema.findDeclarationProblems]
   * reports.
   */
  val declarationName: String? = null,
  /**
   * Native/rich storage metadata when this field is more than a plain
   * [FieldType] → SQL-type mapping.
   * Null for ordinary scalar/enum fields. Set by builders via
   * `FieldBuilder.setNativeStorage(...)` and folded in by `build()`.
   */
  val storage: ColumnStorage? = null,
  /**
   * The full Kotlin type of a JSON field, with its type arguments, such as `List<HighlightRect>`.
   * Null for any other field.
   */
  val jsonType: kotlin.reflect.KType? = null,
) {
  /**
   * Raw classifier class of [jsonType] (`List::class` for
   * `List<HighlightRect>`), or null for non-JSON fields. Registration
   * guarantees every classifier in [jsonType] is a concrete class, so for
   * JSON fields this never returns null.
   */
  val jsonClass: kotlin.reflect.KClass<*>?
    get() = jsonType?.classifier as? kotlin.reflect.KClass<*>
}
