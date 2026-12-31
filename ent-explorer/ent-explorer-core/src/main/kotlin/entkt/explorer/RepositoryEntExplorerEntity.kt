package entkt.explorer

import entkt.query.OrderDirection
import entkt.query.OrderField
import entkt.query.Predicate
import entkt.runtime.entity.EntEntity
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.EntityQueryBuilder
import entkt.runtime.repository.EntityReadRepository
import entkt.runtime.result.EntPrivacyDeniedException
import entkt.runtime.result.LoadDenialOrigin
import entkt.runtime.result.visibleOrNull

/**
 * An [EntExplorerEntity] that reads through the entity's generated repository. The generated
 * adapter of each entity extends it and supplies the repository, the id parser and the row
 * conversion.
 */
abstract class RepositoryEntExplorerEntity<
  Viewer : Any,
  C : Any,
  Entity : EntEntity<ID>,
  ID : Any,
  Query : EntityQueryBuilder<Viewer, Entity, Query>,
> : EntExplorerEntity<Viewer, C> {
  /** The constant names of each enum column, by column name. */
  protected abstract val enumColumnNameToConstantNames: Map<String, Set<String>>

  private val columnNameToColumn: Map<String, EntExplorerColumn> by lazy(LazyThreadSafetyMode.PUBLICATION) {
    columns.associateBy { it.name }
  }

  protected abstract fun readRepository(client: C): EntityReadRepository<Viewer, Entity, ID, Query>

  /** The id that a route's id string stands for, or null when the string is not an id. */
  protected abstract fun parseId(id: String): ID?

  protected abstract fun toRow(entity: Entity): EntExplorerRow

  final override fun list(
    client: C,
    viewerContext: ViewerContext<Viewer>,
    request: EntExplorerListRequest,
  ): EntExplorerListResult {
    var query = readRepository(client).query()
    for (filter in request.filters) {
      query = query.where(buildPredicate(filter))
    }
    val order = request.order
    if (order != null) {
      query = query.orderBy(buildOrderField(order))
    }

    // One row more than the page, to know whether a next page exists.
    val result = query.limit(request.pageSize + 1).offset(request.offset).all(viewerContext)

    val entities = try {
      result.getOrThrow()
    } catch (exception: EntPrivacyDeniedException) {
      if (exception.origin is LoadDenialOrigin.Root) {
        return EntExplorerListResult(emptyList(), hasNext = null, privacyFiltered = true)
      }

      throw exception
    }

    return EntExplorerListResult(
      rows = entities.take(request.pageSize).map { toRow(it) },
      hasNext = entities.size > request.pageSize,
    )
  }

  final override fun get(client: C, viewerContext: ViewerContext<Viewer>, id: String): EntExplorerRow? {
    val parsedId = parseId(id) ?: return null
    val entity = readRepository(client).findById(viewerContext, parsedId).visibleOrNull().getOrThrow()
      ?: return null

    return toRow(entity)
  }

  private fun buildPredicate(filter: EntExplorerFilter): Predicate<Entity> {
    val column = columnNameToColumn[filter.column]
      ?: throw EntExplorerBadRequestException("Unknown filter column '${filter.column}'.")

    return EntExplorerFilters.predicate(column, filter, enumColumnNameToConstantNames[column.name])
  }

  private fun buildOrderField(order: EntExplorerOrder): OrderField<Entity> {
    val column = columnNameToColumn[order.column]
      ?: throw EntExplorerBadRequestException("Unknown order column '${order.column}'.")
    if (!column.orderable) {
      throw EntExplorerBadRequestException("Column '${column.name}' is not orderable.")
    }

    val direction = if (order.descending) OrderDirection.DESC else OrderDirection.ASC
    return OrderField(order.column, direction)
  }
}
