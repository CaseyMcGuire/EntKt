package entkt.codegen.validation

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoClientTypeAsSchemaClassNameRuleTest {

    private class Ledger : EntSchema("ledgers", clientName = "ledgers") {
        override val id = EntId.int()
    }

    private class EntTransactionClient : EntSchema("reserved_transactions", clientName = "reservedTransactions") {
        override val id = EntId.int()
    }

    private class EntClientScope : EntSchema("reserved_scopes", clientName = "reservedScopes") {
        override val id = EntId.int()
    }

    @Test
    fun `a schema class with an ordinary name is valid`() {
        val result = NoClientTypeAsSchemaClassNameRule.validate(Ledger())

        assertEquals(SchemaValidationResult.Valid, result)
    }

    @Test
    fun `a schema class named EntTransactionClient is reported`() {
        val result = NoClientTypeAsSchemaClassNameRule.validate(EntTransactionClient())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'EntTransactionClient': the schema class name collides with a reserved generated client " +
                "capability type",
        )
    }

    @Test
    fun `a schema class named EntClientScope is reported`() {
        val result = NoClientTypeAsSchemaClassNameRule.validate(EntClientScope())

        assertIs<SchemaValidationResult.Invalid>(result)
        assertContains(
            result.reasons.single(),
            "Schema 'EntClientScope': the schema class name collides with a reserved generated client " +
                "capability type",
        )
    }
}
