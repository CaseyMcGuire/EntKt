@file:MustUseReturnValues

package entkt.query

/** Common typed identity shared by every generated column-reference kind. */
interface ColumnReference<E : Any> {
  val name: String
}
