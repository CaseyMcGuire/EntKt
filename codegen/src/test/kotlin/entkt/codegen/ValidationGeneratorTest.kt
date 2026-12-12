package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeAliasSpec
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.mutation.ValidationGenerator
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ValidationGeneratorTest {

    private val generator = ValidationGenerator("com.example.ent")

    @Test
    fun `generates only the validation scope`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val file = generator.generateFileSpec(user)

        assertEquals(emptyList(), file.members.filterIsInstance<TypeAliasSpec>().map { it.name })
        assertEquals(listOf("UserValidationScope"), file.members.filterIsInstance<TypeSpec>().map { it.name })
    }

    @Test
    fun `does not generate load typealias`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(user).toString()

        assert(!output.contains("LoadValidationRule")) {
            "Should not generate load validation rule\n$output"
        }
        assert(!output.contains("LoadValidationItem")) {
            "Should not generate load validation item\n$output"
        }
    }

    @Test
    fun `no per-entity validation config type is generated`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val file = generator.generateFileSpec(user)

        val declaredNames = file.members.filterIsInstance<TypeSpec>().map { it.name } +
            file.members.filterIsInstance<TypeAliasSpec>().map { it.name }
        assertFalse("UserValidationConfig" in declaredNames, declaredNames.toString())
    }

    @Test
    fun `ValidationConfig does not have deleteDerivesFromCreate`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(user).toString()

        assert(!output.contains("deleteDerivesFromCreate")) {
            "Should not have deleteDerivesFromCreate\n$output"
        }
    }

    @Test
    fun `validation scope only binds the client and lifecycle items and passes config to the runtime base`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val scope = generator.generateFileSpec(user).members.filterIsInstance<TypeSpec>()
            .single { it.name == "UserValidationScope" }

        assertEquals(
            ClassName("entkt.runtime.validation", "EntityValidationScope").parameterizedBy(
                ClassName("com.example.ent", "ReadOnlyEntClient"),
                ClassName("com.example.ent", "UserWriteCandidate"),
                ClassName("com.example.ent", "UserUpdateRuleInput"),
                ClassName("com.example.ent", "UserDeleteRuleInput"),
            ),
            scope.superclass,
        )
        val constructor = requireNotNull(scope.primaryConstructor)
        assertEquals(setOf(KModifier.INTERNAL), constructor.modifiers)
        assertEquals("config", constructor.parameters.single().name)
        assertEquals(
            ClassName("entkt.runtime.validation", "EntityValidationConfig").parameterizedBy(
                ClassName("com.example.ent", "ReadOnlyEntClient"),
                ClassName("com.example.ent", "UserWriteCandidate"),
                ClassName("com.example.ent", "UserUpdateRuleInput"),
                ClassName("com.example.ent", "UserDeleteRuleInput"),
            ),
            constructor.parameters.single().type,
        )
        assertEquals(listOf("config"), scope.superclassConstructorParameters.map { it.toString() })
        assertTrue(scope.propertySpecs.isEmpty(), "The config is stored only by the runtime base")
        assertTrue(scope.funSpecs.isEmpty(), "Registration and derivation belong in runtime")
    }

    @Test
    fun `ValidationScope has no load method`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(user).toString()

        // Check there's no load method on the ValidationScope
        assert(!output.contains("fun load(")) {
            "ValidationScope should not have load method\n$output"
        }
    }

    @Test
    fun `does not generate WriteCandidate`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(user).toString()

        assert(!output.contains("WriteCandidate(")) {
            "Should not generate WriteCandidate (reused from privacy)\n$output"
        }
        assert(!output.contains("data class UserWriteCandidate")) {
            "Should not generate WriteCandidate class\n$output"
        }
    }

    @Test
    fun `does not generate PolicyScope`() {
        val user = User()
        EntSchema.resolveEdges(listOf(user, Car()))
        val output = generator.generateFileSpec(user).toString()

        assert(!output.contains("PolicyScope")) {
            "Should not generate PolicyScope (handled by privacy generator)\n$output"
        }
    }

}
