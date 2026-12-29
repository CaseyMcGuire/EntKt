package entkt.runtime.repository

import entkt.runtime.entity.EntEntity
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.EntityQueryBuilder
import entkt.runtime.result.ReadResult

/**
 * The read half of an entity repository, which is what privacy and validation rules are given.
 *
 * [EntityRepository] implements it. A generated `${Entity}ReadRepo` extends it with the entity's
 * `query { }` block and index helpers.
 */
@MustUseReturnValues
interface EntityReadRepository<
  Viewer : Any,
  Entity : EntEntity<ID>,
  ID : Any,
  Query : EntityQueryBuilder<Viewer, Entity, Query>,
> {
  /** A new query over the entity's rows. */
  fun query(): Query

  /** The entity with this id. Absence is a successful null. */
  fun findById(viewerContext: ViewerContext<Viewer>, id: ID): ReadResult<Entity?>
}
