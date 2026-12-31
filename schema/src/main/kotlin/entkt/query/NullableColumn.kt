@file:MustUseReturnValues

package entkt.query

class NullableColumn<E : Any, T>(name: String) : Column<E, T>(name), Nullable
