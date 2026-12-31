package entkt.codegen

import entkt.schema.FieldType

data class ExplainedField(
  /** Storage column name. */
  val name: String,
  /** Kotlin declaration name — the generated field API. */
  val apiName: String,
  val type: FieldType,
  val nullable: Boolean,
  val unique: Boolean = false,
  val immutable: Boolean = false,
  val sensitive: Boolean = false,
  val default: String? = null,
  val comment: String? = null,
)
