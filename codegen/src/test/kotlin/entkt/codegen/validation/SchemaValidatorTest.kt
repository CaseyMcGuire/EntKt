package entkt.codegen.validation

import kotlin.test.Test
import kotlin.test.assertEquals

class SchemaValidatorTest {

    @Test
    fun `the validator applies every rule`() {
        val appliedRules = SchemaValidator.rulesBeforeResolvingEdges + SchemaValidator.rules

        val unappliedRules = findDeclaredRules() - appliedRules.toSet()

        assertEquals(emptyList(), unappliedRules)
    }

    /** The rule interfaces are sealed, so every rule in the module is one of their subclasses. */
    private fun findDeclaredRules(): List<SchemaValidationRule> {
        val ruleClasses = SchemaValidationRule.PerSchema::class.sealedSubclasses +
            SchemaValidationRule.AcrossSchemas::class.sealedSubclasses

        return ruleClasses.map { ruleClass ->
            checkNotNull(ruleClass.objectInstance) { "${ruleClass.simpleName} is not an object" }
        }
    }
}
