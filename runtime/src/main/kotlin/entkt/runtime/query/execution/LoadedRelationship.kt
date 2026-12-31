package entkt.runtime.query.execution

import entkt.runtime.entity.EntEntity

/** A loaded target batch and the correlation needed to attach it to its sources. */
internal class LoadedRelationship<
  Source : EntEntity<*>,
  Target : EntEntity<*>,
>(
  val targets: List<Target>,
  private val attachTargets: (List<Target>) -> List<Source>,
) {
  /** Attach evaluated targets, preserving the sources' order and cardinality. */
  fun attach(evaluatedTargets: List<Target>): List<Source> = attachTargets(evaluatedTargets)
}
