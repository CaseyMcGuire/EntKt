package entkt.migrations

import entkt.schema.FieldType
import java.time.LocalDate
import java.time.temporal.ChronoField
import java.util.Locale

/** The PostgreSQL `DEFAULT` expression for a declared default [value], or null when there is none. */
fun formatSqlDefault(fieldType: FieldType, value: Any?): String? {
  if (value == null) return null
  return when (fieldType) {
    // defaultNow() is the only INSTANT default the DSL exposes, stored
    // as the sentinel string "now".
    FieldType.INSTANT -> if (value == "now") "now()" else sqlStringLiteral(value.toString())
    FieldType.DATE -> sqlDateLiteral(value as LocalDate)
    FieldType.ENUM -> sqlStringLiteral((value as? Enum<*>)?.name ?: value.toString())
    FieldType.STRING -> sqlStringLiteral(value.toString())
    FieldType.BOOL -> value.toString()
    // Numeric literals render bare. Schema validation rejects non-finite
    // floats (NaN / ±Infinity), so value.toString() is always a valid SQL
    // numeric here.
    FieldType.INT, FieldType.LONG, FieldType.FLOAT, FieldType.DOUBLE -> value.toString()
    // UUID / BYTES have no DSL default surface today; treat any value
    // defensively as a quoted literal.
    FieldType.UUID, FieldType.BYTES -> sqlStringLiteral(value.toString())
    // pgvector columns expose no default (the builder has no .default()),
    // so this is only reached defensively (value != null can't happen).
    FieldType.PGVECTOR -> error("pgvector columns have no default")
    // JSON columns expose no default (the builder has no .default()), so this
    // is only reached defensively (value != null can't happen).
    FieldType.JSON -> error("json columns have no default")
  }
}

/** Single-quote a SQL string literal, doubling embedded single quotes. */
private fun sqlStringLiteral(value: String): String = "'" + value.replace("'", "''") + "'"

/** Use PostgreSQL's BC era notation and pgJDBC's infinity mapping for LocalDate.MIN/MAX. */
private fun sqlDateLiteral(value: LocalDate): String {
  val date = when (value) {
    LocalDate.MIN -> "-infinity"
    LocalDate.MAX -> "infinity"
    else -> {
      val calendarDate = String.format(
        Locale.ROOT, "%04d-%02d-%02d",
        value.get(ChronoField.YEAR_OF_ERA), value.monthValue, value.dayOfMonth,
      )
      if (value.year <= 0) "$calendarDate BC" else calendarDate
    }
  }
  return sqlStringLiteral(date)
}
