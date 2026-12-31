@file:MustUseReturnValues

package entkt.query

/**
 * A column that an aggregate can group by. [decodeKey] turns the driver's raw group value into the
 * key type. Bytes and vector columns do not implement it, so grouping by them does not compile.
 */
interface GroupableColumn<E : Any, K> {
  val name: String
  fun decodeKey(raw: Any?): K?
}
