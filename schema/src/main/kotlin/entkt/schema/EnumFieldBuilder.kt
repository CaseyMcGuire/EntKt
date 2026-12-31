package entkt.schema

class EnumFieldBuilder<E : Enum<E>> internal constructor(name: String) :
  FieldBuilder<EnumFieldBuilder<E>, E>(name, FieldType.ENUM) {
  fun uniqueIndex(name: String? = null): EnumFieldBuilder<E> = apply { setUniqueIndex(name) }

  /**
   * Sets the default to [value], written into migrations as the constant's name. Renaming the constant
   * later changes the default and does not update existing rows.
   */
  fun default(value: E): EnumFieldBuilder<E> = apply { setDefault(value) }
}
