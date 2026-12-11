package entkt.integrationtest

import entkt.integrationtest.ent.User
import entkt.integrationtest.ent.UserUpdatePatch
import entkt.integrationtest.ent.UserWriteCandidate
import entkt.runtime.mutation.FieldPatch
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SensitiveFieldRedactionTest {
    @Test
    fun `entity and validation inputs mask the sensitive value in their string representations`() {
        val token = "demo-only"
        val user = User(id = 7L, name = "Ada", email = "ada@example.test", apiToken = token)
        val candidate = UserWriteCandidate(user.name, user.email, token)
        val patch = UserUpdatePatch(name = FieldPatch.Set(user.name), apiToken = FieldPatch.Set(token))

        for (text in listOf(user.toString(), candidate.toString(), patch.toString())) {
            assertContains(text, "apiToken=<redacted by EntKt>")
            assertFalse(token in text)
        }
        assertContains(candidate.toString(), "name=Ada")
        assertContains(patch.toString(), "name=Set(value=Ada)")
    }

    @Test
    fun `sensitive patches have the same display when unset or explicitly cleared`() {
        val unset = UserUpdatePatch()
        val cleared = UserUpdatePatch(apiToken = FieldPatch.Set(null))

        assertContains(unset.toString(), "apiToken=<redacted by EntKt>")
        assertEquals(unset.toString(), cleared.toString())
    }
}
