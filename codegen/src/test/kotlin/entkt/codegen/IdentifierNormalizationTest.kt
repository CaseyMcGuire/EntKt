package entkt.codegen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class IdentifierNormalizationTest {
  @Test
  fun `a name within 63 bytes is kept and a longer one keeps its start and ends in a hash`() {
    val longestKeptName = "a".repeat(63)
    val tooLongName = "a".repeat(64)

    val shortened = normalizeIdentifier(tooLongName)

    assertEquals(longestKeptName, normalizeIdentifier(longestKeptName))
    assertEquals(63, shortened.toByteArray(Charsets.UTF_8).size)
    assertTrue(Regex("a{54}_[0-9a-f]{8}").matches(shortened), shortened)
    assertNotEquals(shortened, normalizeIdentifier("a".repeat(65)))
  }

  @Test
  fun `a long name is not cut in the middle of a multibyte character`() {
    // 53 one-byte characters, then two-byte characters, so byte 54 falls inside a character.
    val name = "a".repeat(53) + "é".repeat(10)

    val shortened = normalizeIdentifier(name)

    assertTrue(Regex("a{53}_[0-9a-f]{8}").matches(shortened), shortened)
  }
}
