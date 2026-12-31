@file:MustUseReturnValues

package entkt.query

class NullableEnumColumn<E : Any, T : Enum<T>>(
  name: String,
  fromName: (String) -> T = {
    error("EnumColumn '$name' has no enum-decode metadata; build it via codegen to group by it")
  },
) : EnumColumn<E, T>(name, fromName), Nullable, NullableGroupableColumn<E, T>
