@file:OptIn(entkt.query.EntktInternal::class)

package entkt.runtime.query.execution

import entkt.runtime.driver.DatabaseDriver
import entkt.runtime.driver.DirectToManyQuery
import entkt.runtime.driver.DirectToManyWindowCapability
import entkt.runtime.driver.PerParentWindow
import entkt.runtime.driver.executeDirectToMany
import entkt.runtime.driver.executeRead
import entkt.runtime.entity.EntEntity
import entkt.runtime.entity.EntityMapping
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.EdgeSelection
import entkt.runtime.query.EdgeStorage
import entkt.runtime.query.EagerWindowStrategy
import entkt.runtime.query.EntityQuery
import entkt.runtime.query.QueryLockMode
import entkt.runtime.query.ReadOperation
import entkt.runtime.query.StorageQuerySpec
import entkt.runtime.query.ToManyEdgeMapping
import entkt.runtime.query.ToOneEdgeMapping

/**
 * Reads root entities and loaded relationships from the database. It resolves each query, runs
 * the reads, decodes the rows and keeps track of which targets belong to which source. It does
 * not run LOAD privacy or load nested edges; [EntityGraphLoader] does. Many-to-many relationships
 * go to [JunctionRelationshipReader].
 */
internal class DatabaseGraphStorage<Viewer : Any>(
  private val driver: DatabaseDriver,
  private val queryResolver: ReadQueryResolver<Viewer>,
) : GraphStorage<Viewer> {
  private val junctionRelationshipReader = JunctionRelationshipReader(driver, queryResolver)

  /**
   * Reads the root entities of [query], in the order the database returns them. [maximumRows] can
   * only lower the query's limit, as `firstOrNull` does. The entities have not been through LOAD
   * privacy yet.
   */
  override fun <Entity : EntEntity<*>> loadRoot(
    query: EntityQuery<Entity>,
    operation: ReadOperation,
    maximumRows: Int?,
    viewerContext: ViewerContext<Viewer>,
    lockMode: QueryLockMode,
  ): List<Entity> {
    val queryForStorage = queryResolver.resolve(query, operation, viewerContext, lockMode)
    val storageLimit = maximumRows?.let { maximum ->
      minOf(maximum, queryForStorage.limit ?: maximum)
    } ?: queryForStorage.limit
    return readEntities(
      entity = query.entity,
      query = queryForStorage,
      limit = storageLimit,
      offset = queryForStorage.offset,
      maximumEntities = maximumRows,
    )
  }

  /**
   * Loads one edge for a batch of source entities. The result has each target once, in order, and a
   * function that puts the targets back on their sources after privacy and nested loading. The
   * query is resolved even for no sources, so that interceptors run the same either way.
   */
  @Suppress("UNCHECKED_CAST")
  override fun <Source : EntEntity<*>, Target : EntEntity<*>> loadRelationship(
    selection: EdgeSelection<Source, Target>,
    sources: List<Source>,
    context: RelationshipReadContext<Viewer>,
  ): LoadedRelationship<Source, Target> = when (val storage = selection.edge.storageStrategy) {
    is EdgeStorage.ForeignKeyOnSource<*, *, *> -> loadForeignKeyOnSource(
      selection,
      sources,
      storage,
      context,
    )

    is EdgeStorage.ForeignKeyOnTarget<*, *, *> -> loadForeignKeyOnTarget(
      selection,
      sources,
      storage,
      context,
    )

    is EdgeStorage.Junction<*, *, *, *, *> -> junctionRelationshipReader.loadRelationship(
      selection = selection,
      sources = sources,
      storage = storage as EdgeStorage.Junction<Source, Target, *, *, *>,
      context = context,
    )
  }

  /** Load a nullable target whose foreign key is stored on each source entity. */
  @Suppress("UNCHECKED_CAST")
  private fun <Source : EntEntity<*>, Target : EntEntity<*>> loadForeignKeyOnSource(
    selection: EdgeSelection<Source, Target>,
    sources: List<Source>,
    untypedStorage: EdgeStorage.ForeignKeyOnSource<*, *, *>,
    context: RelationshipReadContext<Viewer>,
  ): LoadedRelationship<Source, Target> {
    val storage = untypedStorage as EdgeStorage.ForeignKeyOnSource<Source, Target, Any>
    val edge = selection.edge as? ToOneEdgeMapping<Source, Target>
      ?: error("Foreign-key-on-source edge '${selection.edge.name}' must be to-one")
    val targetKeys = sources.mapNotNull(storage.sourceForeignKey).distinct()
    val targetQuery = queryResolver.resolveRelationshipTargetQuery(
      query = selection.target,
      targetColumn = storage.targetColumn,
      targetKeys = targetKeys,
      context = context,
    )
    val targets = readToOneRelationshipTargets(
      entity = selection.target.entity,
      query = targetQuery,
      targetKeys = targetKeys,
    )

    return LoadedRelationship(targets) { evaluatedTargets ->
      val targetsByKey = evaluatedTargets.associateBy(storage.targetKey)
      sources.map { source ->
        edge.attach(source, storage.sourceForeignKey(source)?.let(targetsByKey::get))
      }
    }
  }

  /** Dispatch an inverse foreign-key relationship according to its declared cardinality. */
  @Suppress("UNCHECKED_CAST")
  private fun <Source : EntEntity<*>, Target : EntEntity<*>> loadForeignKeyOnTarget(
    selection: EdgeSelection<Source, Target>,
    sources: List<Source>,
    untypedStorage: EdgeStorage.ForeignKeyOnTarget<*, *, *>,
    context: RelationshipReadContext<Viewer>,
  ): LoadedRelationship<Source, Target> {
    val storage = untypedStorage as EdgeStorage.ForeignKeyOnTarget<Source, Target, Any>
    val sourceKeys = sources.map(storage.sourceKey)
    return when (val edge = selection.edge) {
      is ToOneEdgeMapping<Source, Target> -> loadToOneForeignKeyOnTarget(
        selection,
        edge,
        storage,
        sources,
        sourceKeys,
        context,
      )

      is ToManyEdgeMapping<Source, Target> -> loadToManyForeignKeyOnTarget(
        selection,
        edge,
        storage,
        sources,
        sourceKeys,
        context,
      )

      else -> error("Foreign-key-on-target edge '${edge.name}' must be to-one or to-many")
    }
  }

  /** Load inverse to-one targets and preserve their correlation with each source entity. */
  private fun <Source : EntEntity<*>, Target : EntEntity<*>> loadToOneForeignKeyOnTarget(
    selection: EdgeSelection<Source, Target>,
    edge: ToOneEdgeMapping<Source, Target>,
    storage: EdgeStorage.ForeignKeyOnTarget<Source, Target, Any>,
    sources: List<Source>,
    sourceKeys: List<Any>,
    context: RelationshipReadContext<Viewer>,
  ): LoadedRelationship<Source, Target> {
    val targetQuery = queryResolver.resolveRelationshipTargetQuery(
      query = selection.target,
      targetColumn = storage.targetColumn,
      targetKeys = sourceKeys,
      context = context,
    )
    val offset = targetQuery.offset ?: 0
    val limit = targetQuery.limit ?: Int.MAX_VALUE
    val orderedTargets = readToOneRelationshipTargets(
      entity = selection.target.entity,
      query = targetQuery,
      targetKeys = sourceKeys,
    )
    val groups = orderedTargets
      .groupBy(storage.targetForeignKey)
      .mapValues { (_, targets) -> targets.drop(offset).take(limit) }
    val retainedTargets = retainTargets(groups, orderedTargets)

    return LoadedRelationship(retainedTargets) { evaluatedTargets ->
      val evaluatedGroups = replaceWithEvaluatedTargets(groups, evaluatedTargets)
      sources.map { source ->
        edge.attach(source, evaluatedGroups[storage.sourceKey(source)]?.firstOrNull())
      }
    }
  }

  /** Load inverse to-many targets using native or emulated per-source windows. */
  private fun <Source : EntEntity<*>, Target : EntEntity<*>> loadToManyForeignKeyOnTarget(
    selection: EdgeSelection<Source, Target>,
    edge: ToManyEdgeMapping<Source, Target>,
    storage: EdgeStorage.ForeignKeyOnTarget<Source, Target, Any>,
    sources: List<Source>,
    sourceKeys: List<Any>,
    context: RelationshipReadContext<Viewer>,
  ): LoadedRelationship<Source, Target> {
    val capability = driver.directToManyWindowCapability()
    val targetQuery = queryResolver.resolveRelationshipTargetQuery(
      query = selection.target,
      targetColumn = storage.targetColumn,
      targetKeys = sourceKeys,
      context = context,
      structuralSingleBindTransport = capability == DirectToManyWindowCapability.NATIVE,
    )
    val relatedRows = executeDirectToMany(
      driver = driver,
      query = DirectToManyQuery(
        targetTable = targetQuery.table,
        sourceKeys = sourceKeys,
        targetForeignKey = storage.targetColumn,
        targetPredicates = targetQuery.nonStructuralPredicates,
        effectiveOrder = targetQuery.orderBy,
        window = PerParentWindow(
          offset = targetQuery.offset ?: 0,
          limit = targetQuery.limit,
        ),
      ),
      emulationPredicates = targetQuery.predicates,
      capability = capability,
    )
    val orderedPairs = relatedRows.rows.map { related ->
      related.sourceKey to selection.target.entity.decode(related.targetRow)
    }
    val groupedPairs = orderedPairs.groupBy { it.first }
    val groups = if (relatedRows.strategy == EagerWindowStrategy.STORAGE_NATIVE) {
      groupedPairs.mapValues { (_, pairs) -> pairs.map { it.second } }
    } else {
      val offset = targetQuery.offset ?: 0
      val limit = targetQuery.limit ?: Int.MAX_VALUE
      groupedPairs.mapValues { (_, pairs) ->
        pairs.drop(offset).take(limit).map { it.second }
      }
    }
    val retainedTargets = retainTargets(groups, orderedPairs.map { it.second })

    return LoadedRelationship(retainedTargets) { evaluatedTargets ->
      val evaluatedGroups = replaceWithEvaluatedTargets(groups, evaluatedTargets)
      sources.map { source ->
        edge.attach(source, evaluatedGroups[storage.sourceKey(source)] ?: emptyList())
      }
    }
  }

  /** Read to-one targets only when the keys and per-source window can produce a value. */
  private fun <Target : EntEntity<*>> readToOneRelationshipTargets(
    entity: EntityMapping<Target>,
    query: StorageQuerySpec<Target>,
    targetKeys: Collection<*>,
  ): List<Target> {
    val windowCanContainTarget =
      (query.offset ?: 0) == 0 && (query.limit ?: Int.MAX_VALUE) > 0
    if (targetKeys.isEmpty() || !windowCanContainTarget) {
      return emptyList()
    }

    return readEntities(
      entity = entity,
      query = query,
      limit = null,
      offset = null,
    )
  }

  /** Execute a resolved storage query and decode its bounded result rows. */
  private fun <Entity : EntEntity<*>> readEntities(
    entity: EntityMapping<Entity>,
    query: StorageQuerySpec<Entity>,
    limit: Int?,
    offset: Int?,
    maximumEntities: Int? = null,
  ): List<Entity> {
    val rows = driver.executeRead {
      driver.query(
        query.table,
        query.predicates,
        query.orderBy,
        limit,
        offset,
        query.lockMode,
      )
    }
    val boundedRows = maximumEntities?.let(rows::take) ?: rows
    return boundedRows.map(entity::decode)
  }
}
