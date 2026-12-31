@file:MustUseReturnValues

package entkt.query

class NullableOrderedColumn<E : Any, T>(name: String) :
  OrderedColumn<E, T>(name), Nullable, NullableGroupableColumn<E, T>
