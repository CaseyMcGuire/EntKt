package entkt.schema

sealed interface EdgeKind {
  data class BelongsTo(
    /** Exact physical FK column, independent of the relationship's Kotlin name. */
    val column: String,
    val required: Boolean = true,
    /** The foreign key column's own unique index, which makes the relationship one-to-one. */
    val uniqueIndex: ColumnUniqueIndex? = null,
    val field: String? = null,
    val onDelete: OnDelete? = null,
    val onUpdate: OnUpdate? = null,
    val immutable: Boolean = false,
    /** Declared name of the foreign key constraint; null uses `fk_<table>_<column>`. */
    val constraintName: String? = null,
  ) : EdgeKind

  data object HasMany : EdgeKind
  data class HasOne(val required: Boolean = false) : EdgeKind
  data class ManyToMany(val through: ManyToManyThrough) : EdgeKind
}
