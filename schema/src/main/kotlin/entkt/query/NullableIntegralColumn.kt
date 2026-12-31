@file:MustUseReturnValues

package entkt.query

class NullableIntegralColumn<E : Any, T : Comparable<T>>(name: String) :
  IntegralColumn<E, T>(name), Nullable, NullableGroupableColumn<E, T>
