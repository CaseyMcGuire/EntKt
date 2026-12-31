package entkt.runtime.driver

import entkt.query.EntktInternal
import entkt.runtime.query.EagerWindowStrategy

@EntktInternal
public data class RelatedRows(
  val rows: List<RelatedRow>,
  val strategy: EagerWindowStrategy,
)
