package entkt.runtime.query

/**
 * Which generated read terminal is firing the interceptor.
 */
enum class ReadOperation {
  BY_ID, FIRST, ALL,
  EDGE_TRAVERSAL, EDGE_PREDICATE, EAGER_LOAD,

  /**
   * The junction-discovery read of an eager many-to-many step: the
   * framework queries the junction entity's table to discover which
   * targets each source is related to, and runs the JUNCTION
   * entity's read interceptors with this operation so predicates
   * registered on the junction (tenant scoping, `ExcludeDeleted`)
   * narrow relationship discovery exactly as they narrow direct
   * junction reads.
   *
   * Context convention: `currentEntity` is the JUNCTION entity;
   * `sourceEntity`, `edgeName`, and `path` describe the eager M2M
   * step being discovered (`path.last()` names the edge's declared
   * source and target — not the junction, which no schema edge
   * names). Limit operations are silent no-ops: discovery must see
   * every membership or associations would silently vanish.
   * `addPredicate`, `addAnnotation`, and `reject` apply normally.
   * Junction LOAD privacy deliberately does NOT run on discovery —
   * junction rows are never materialized to the caller here, and a
   * fail-closed privacy pass would fail every M2M read for schemas
   * without junction Allow rules.
   */
  EAGER_JUNCTION,

  /**
   * `deleteMany(...)` candidate fetch — the bulk-delete API runs
   * its row-selection query through the interceptor chain with
   * this operation so predicate-shaping interceptors (tenant
   * scoping, framework `soft-delete` filtering, etc.) apply
   * uniformly to bulk deletes. Limit operations are silent no-ops
   * on this shape by contract — a `MaxLimitInterceptor(maxLimit = 500)`
   * should not turn `deleteMany(...)` into "delete the first 500
   * matching rows" without the caller knowing. `addPredicate`,
   * `addAnnotation`, and `reject` apply normally.
   */
  DELETE_CANDIDATES,
}
