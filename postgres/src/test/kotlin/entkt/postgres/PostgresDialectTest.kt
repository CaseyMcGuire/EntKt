package entkt.postgres

import entkt.migrations.ColumnDefaultNormalizer
import entkt.schema.FieldType
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PostgresDialectTest {
  private enum class Color { RED, GREEN }

  private val dialect = PostgresDialect()

  @Test
  fun `formatDefault writes each type of default as a PostgreSQL expression`() {
    assertEquals("'hi'", dialect.formatDefault(FieldType.STRING, "hi"))
    assertEquals("'O''Brien'", dialect.formatDefault(FieldType.STRING, "O'Brien"))
    assertEquals("true", dialect.formatDefault(FieldType.BOOL, true))
    assertEquals("42", dialect.formatDefault(FieldType.INT, 42))
    assertEquals("100", dialect.formatDefault(FieldType.LONG, 100L))
    assertEquals("1.5", dialect.formatDefault(FieldType.DOUBLE, 1.5))
    assertEquals("'GREEN'", dialect.formatDefault(FieldType.ENUM, Color.GREEN))
    assertEquals("now()", dialect.formatDefault(FieldType.INSTANT, "now"))
    assertEquals("2.5", dialect.formatDefault(FieldType.FLOAT, 2.5f))
    assertNull(dialect.formatDefault(FieldType.INT, null))
  }

  @Test
  fun `date defaults use PostgreSQL calendar literals without timezone conversions`() {
    val defaults = mapOf(
      LocalDate.of(2024, 2, 29) to "'2024-02-29'",
      LocalDate.of(1, 1, 1) to "'0001-01-01'",
      LocalDate.of(0, 1, 1) to "'0001-01-01 BC'",
      LocalDate.of(-1, 12, 31) to "'0002-12-31 BC'",
      LocalDate.of(10000, 1, 1) to "'10000-01-01'",
      LocalDate.MIN to "'-infinity'",
      LocalDate.MAX to "'infinity'",
    )
    val normalizer = ColumnDefaultNormalizer()
    for ((date, literal) in defaults) {
      assertEquals(literal, dialect.formatDefault(FieldType.DATE, date))
      assertEquals(normalizer.normalize(literal), normalizer.normalize("$literal::date"))
    }
    assertNull(dialect.formatDefault(FieldType.DATE, null))
  }
}
