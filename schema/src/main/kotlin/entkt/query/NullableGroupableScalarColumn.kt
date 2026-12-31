@file:MustUseReturnValues

package entkt.query

class NullableGroupableScalarColumn<E : Any, T>(name: String) :
  GroupableScalarColumn<E, T>(name), Nullable, NullableGroupableColumn<E, T>
