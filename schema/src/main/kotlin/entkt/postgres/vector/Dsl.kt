package entkt.postgres.vector

import entkt.schema.EntSchema
import entkt.schema.IndexBuilder
import entkt.schema.IndexableColumn
import entkt.schema.PgVectorFieldBuilder

/**
 * Declares a Postgres `pgvector` column of 1 to 16000 dimensions. It is available only with
 * `import entkt.postgres.vector.*`, so a Postgres-only field looks like one where it is declared.
 */
inline fun EntSchema.postgresVector(name: String, dimensions: Int): PgVectorFieldBuilder =
  registerPostgresVector(name, dimensions)

/**
 * Declare a `pgvector` index on [field]. Spell out the access method + metric
 * explicitly via `.hnsw(...)` / `.ivfflat(...)` — vector indexes are not btree.
 * Import-gated and registered through the same `@PublishedApi internal` bridge
 * as `postgresVector`.
 */
inline fun EntSchema.postgresVectorIndex(name: String, field: IndexableColumn): IndexBuilder =
  registerPostgresVectorIndex(name, field)

/** Configure this index as HNSW with the given [metric]. */
inline fun IndexBuilder.hnsw(metric: VectorMetric): IndexBuilder =
  apply { setVectorIndex("hnsw", listOf(metric.opclass), null) }

/** Configure this index as IVFFlat with the given [metric] and `lists` partition count (> 0). */
inline fun IndexBuilder.ivfflat(metric: VectorMetric, lists: Int): IndexBuilder =
  apply {
    require(lists > 0) { "ivfflat() lists must be > 0, got $lists" }
    setVectorIndex("ivfflat", listOf(metric.opclass), mapOf("lists" to lists.toString()))
  }
