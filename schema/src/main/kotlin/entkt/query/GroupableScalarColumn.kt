@file:MustUseReturnValues

package entkt.query

/**
 * A groupable scalar column with no order (BOOL).
 */
open class GroupableScalarColumn<E : Any, T>(name: String) : Column<E, T>(name), GroupableColumn<E, T> {
  @Suppress("UNCHECKED_CAST")
  override fun decodeKey(raw: Any?): T? = raw as T?
}
