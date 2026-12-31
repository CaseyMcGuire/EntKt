package entkt.runtime.driver

import entkt.query.EntktInternal

/**
 * A target row and the key used to group it with its parent. [sourceKey] must
 * equal the row's decoded [DirectToManyQuery.targetForeignKey] value.
 */
@EntktInternal
public data class RelatedRow(
  val sourceKey: Any?,
  val targetRow: Map<String, Any?>,
)
