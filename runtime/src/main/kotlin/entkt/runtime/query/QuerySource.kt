package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/** Relational origin from which an entity query was reached. */
@EntktInternal
sealed interface QuerySource<Target : EntEntity<*>> {
  /** A query entered directly from its generated repository. */
  class Root<Target : EntEntity<*>> : QuerySource<Target> {
    override fun equals(other: Any?): Boolean = other is Root<*>

    override fun hashCode(): Int = Root::class.hashCode()

    override fun toString(): String = "Root"
  }

  /** A target query relationally constrained by an originating source query. */
  data class Traversal<
    Source : EntEntity<*>,
    Target : EntEntity<*>,
  >(
    val source: EntityQuery<Source>,
    val edge: EdgeMapping<Source, Target>,
  ) : QuerySource<Target>
}
