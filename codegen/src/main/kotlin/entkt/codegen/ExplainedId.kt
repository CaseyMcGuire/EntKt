package entkt.codegen

import entkt.schema.FieldType

data class ExplainedId(
  val type: FieldType,
  val strategy: String,
)
