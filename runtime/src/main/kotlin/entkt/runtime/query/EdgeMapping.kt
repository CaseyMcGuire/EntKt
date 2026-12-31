package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping

/** Generated relationship identity and traversal metadata. */
@EntktInternal
interface EdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
> {
  /** Declaration-derived edge name. */
  val name: String

  /** Entity on which the edge is declared. */
  val source: EntityMapping<Source>

  /** Entity reached through the edge. */
  val target: EntityMapping<Target>

  /** Driver lookup key carried by generated edge predicates; not a column name. */
  val storageName: String

  /** Information required to lower a chained query across this edge. */
  val traversal: EdgeTraversal<Source>?
}
