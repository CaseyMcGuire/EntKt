@file:MustUseReturnValues

package entkt.query

class NullableStringColumn<E : Any>(name: String) :
  StringColumn<E>(name), Nullable, NullableGroupableColumn<E, String>
