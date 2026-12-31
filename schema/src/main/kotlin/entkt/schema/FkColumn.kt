package entkt.schema

/**
 * An [IndexableColumn] for a synthesized or explicit FK column on a
 * `belongsTo` edge. Carries the declaring schema so [EntSchema.index]
 * can verify same-schema ownership at declaration time.
 */
internal class FkColumn(
  private val edgeBuilder: BelongsToBuilder<*>,
) : IndexableColumn {
  internal val declarationOwner: EntSchema? get() = edgeBuilder.declarationOwner
  override val fieldName: String get() = edgeBuilder.column
}
