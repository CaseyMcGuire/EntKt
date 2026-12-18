package entkt.runtime.validation

import entkt.runtime.rule.EntRuleClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private typealias ScopeTestValidationConfig = EntityValidationConfig<EntRuleClient, String, String, String>

class EntityValidationScopeTest {
    private class Scope(config: ScopeTestValidationConfig) : EntityValidationScope<EntRuleClient, String, String, String>(config)

    @Test
    fun `registration preserves mixed rule order duplicates and empty inputs in every phase`() {
        val scalar = ValidationRule<EntRuleClient, String> { _, _ -> error("registration must not evaluate rules") }
        val batch = batchValidationRule<EntRuleClient, String> { _, _ -> error("registration must not evaluate rules") }
        val config = ScopeTestValidationConfig()
        val scope = Scope(config)

        scope.create(scalar, batch, scalar)
        scope.create(*arrayOf(batch))
        scope.create()
        scope.create(*emptyArray())
        scope.update(batch, scalar)
        scope.update(*arrayOf(scalar, batch))
        scope.update()
        scope.update(*emptyArray())
        scope.delete(scalar)
        scope.delete(*arrayOf(batch, scalar))
        scope.delete()
        scope.delete(*emptyArray())

        assertEquals(listOf(scalar, batch, scalar, batch), config.createRules)
        assertEquals(listOf(batch, scalar, scalar, batch), config.updateRules)
        assertEquals(listOf(scalar, batch, scalar), config.deleteRules)
    }

    @Test
    fun `all validators use exactly one vararg registration method per operation in Java`() {
        val methods = EntityValidationScope::class.java.declaredMethods.filterNot { it.isSynthetic }

        assertEquals(listOf("create", "delete", "update"), methods.map { it.name }.sorted())
        for (registration in methods) {
            assertTrue(registration.isVarArgs)
            assertEquals(BatchValidationRule::class.java, registration.parameterTypes.single().componentType)
        }
    }
}
