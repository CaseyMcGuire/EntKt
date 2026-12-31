package entkt.runtime.query

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping

/**
 * One edge of an entity, as the query code sees it. A generated entity descriptor has one per
 * edge. An edge that can be loaded is a [ToOneEdgeMapping] or a [ToManyEdgeMapping].
 */
@EntktInternal
open class EdgeMapping<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
>(
  /** The edge's name in the generated API: its Kotlin declaration. */
  val name: String,
  /** The name edge predicates carry and drivers look the edge up by; not a column name. */
  val storageName: String,
  /** The entity the edge is declared on. */
  val source: EntityMapping<Source>,
  /** The entity the edge leads to. */
  val target: EntityMapping<Target>,
  /** What a chained query needs to follow this edge, or null when it cannot be followed. */
  val traversal: EdgeTraversal<Source>?,
)
