package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.InstantFieldBuilder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoUpdateDefaultOnImmutableFieldRuleTest {

    /** A schema whose one field takes the modifiers a test gives it. */
    private class Article(
        modifyUpdatedAt: (InstantFieldBuilder) -> InstantFieldBuilder,
    ) : EntSchema("articles", clientName = "articles") {
        override val id = EntId.long()
        val updatedAt by modifyUpdatedAt(instant("updated_at"))
    }

    @Test
    fun `an immutable field without an update default is valid`() {
        val result = NoUpdateDefaultOnImmutableFieldRule.validate(Article { it.immutable() })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an update default on a field that is not immutable is valid`() {
        val result = NoUpdateDefaultOnImmutableFieldRule.validate(Article { it.updateDefaultNow() })

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `an immutable field with an update default is reported`() {
        val result = NoUpdateDefaultOnImmutableFieldRule.validate(Article { it.immutable().updateDefaultNow() })

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'Article': field 'updated_at' cannot be both immutable and have an updateDefault",
        )
    }
}
