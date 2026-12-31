package entkt.runtime.query.execution

import entkt.runtime.entity.EntEntity

/**
 * The targets that at least one source keeps after its offset and limit, each once, in the order
 * of [orderedTargets]. These are the ones that go through privacy and nested loading.
 */
internal fun <Key, Target : EntEntity<*>> retainTargets(
  groups: Map<Key, List<Target>>,
  orderedTargets: List<Target>,
): List<Target> {
  val retainedIds = groups.values.flatten().mapTo(linkedSetOf()) { it.id }
  return orderedTargets
    .filter { it.id in retainedIds }
    .distinctBy { it.id }
}

/**
 * Each source's targets, in their original order, replaced by the evaluated entity with the same
 * id. A target that is not in [evaluatedTargets], such as one a privacy rule filtered out, is
 * dropped.
 */
internal fun <Key, Target : EntEntity<*>> replaceWithEvaluatedTargets(
  groups: Map<Key, List<Target>>,
  evaluatedTargets: List<Target>,
): Map<Key, List<Target>> {
  val evaluatedById = evaluatedTargets.associateBy { it.id }
  return groups.mapValues { (_, targets) ->
    targets.mapNotNull { evaluatedById[it.id] }
  }
}
