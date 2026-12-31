package entkt.schema

import java.time.LocalDate

/** A calendar date without a time of day or timezone. */
class DateFieldBuilder internal constructor(name: String) :
  FieldBuilder<DateFieldBuilder, LocalDate>(name, FieldType.DATE) {
  fun uniqueIndex(name: String? = null): DateFieldBuilder = apply { setUniqueIndex(name) }
  fun default(value: LocalDate): DateFieldBuilder = apply { setDefault(value) }
}
