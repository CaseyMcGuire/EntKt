package entkt.flyway

import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ParseVersionNumberTest {

  @Test
  fun `reads the leading number of a versioned migration filename`() {
    assertEquals(BigInteger.valueOf(3), FlywayMigrationWorkflow.parseVersionNumber("V3__foo.sql"))
    assertEquals(BigInteger.valueOf(7), FlywayMigrationWorkflow.parseVersionNumber("V007__padded.sql"))
    assertEquals(BigInteger.valueOf(1), FlywayMigrationWorkflow.parseVersionNumber("V1.2__dotted.sql"))
  }

  @Test
  fun `reads versions too large for Int or Long`() {
    assertEquals(
      BigInteger("20261201093000"),
      FlywayMigrationWorkflow.parseVersionNumber("V20261201093000__timestamp.sql"),
    )
    assertEquals(
      BigInteger("123456789012345678901234567890"),
      FlywayMigrationWorkflow.parseVersionNumber("V123456789012345678901234567890__huge.sql"),
    )
  }

  @Test
  fun `returns null for names that are not versioned migrations`() {
    assertNull(FlywayMigrationWorkflow.parseVersionNumber("R__repeatable.sql"))
    assertNull(FlywayMigrationWorkflow.parseVersionNumber("notes.sql"))
    assertNull(FlywayMigrationWorkflow.parseVersionNumber("V__no_number.sql"))
  }
}
