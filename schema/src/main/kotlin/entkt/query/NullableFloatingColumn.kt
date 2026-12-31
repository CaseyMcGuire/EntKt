@file:MustUseReturnValues

package entkt.query

class NullableFloatingColumn<E : Any, T : Comparable<T>>(name: String) :
  FloatingColumn<E, T>(name), Nullable, NullableGroupableColumn<E, T>
