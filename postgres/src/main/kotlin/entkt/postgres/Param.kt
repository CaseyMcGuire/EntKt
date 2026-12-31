package entkt.postgres

import entkt.schema.FieldType

/**
 * One positional `?` binding: the column's [FieldType] (null when the
 * column is unknown to the registered schema) and the raw value.
 */
internal data class Param(val type: FieldType?, val value: Any?)
