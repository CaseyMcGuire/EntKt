@file:MustUseReturnValues

package entkt.query

class NullableComparableColumn<E : Any, T : Comparable<T>>(name: String) :
  ComparableColumn<E, T>(name), Nullable, NullableGroupableColumn<E, T>
