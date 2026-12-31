package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** DatabaseDriver-facing lowering metadata for a chained entity query. */
@EntktInternal
sealed interface EdgeTraversal<Source : EntEntity<*>> {
  /** Column selected from the source query before crossing the relationship. */
  val selectedColumn: String

  /** A direct relationship lowered through the inverse edge on the target entity. */
  data class Direct<Source : EntEntity<*>>(
    val inverseStorageName: String,
    override val selectedColumn: String,
  ) : EdgeTraversal<Source>

  /** A many-to-many relationship lowered through the source entity's junction edge. */
  data class ManyToMany<Source : EntEntity<*>>(
    val sourceStorageName: String,
    override val selectedColumn: String,
  ) : EdgeTraversal<Source>
}
