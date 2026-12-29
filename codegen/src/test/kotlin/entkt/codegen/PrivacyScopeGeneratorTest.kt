package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.PrivacyScopeGenerator
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrivacyScopeGeneratorTest {

  private val privacyScopeGenerator = PrivacyScopeGenerator("com.example.ent", TEST_VIEWER)

  @Test
  fun `LOAD rules use the entity directly without a generated wrapper`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = privacyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

    assertFalse(
      output.contains("LoadPrivacyItem"),
      "LOAD rules should not require a generated wrapper\n$output",
    )
    assertFalse(
      output.contains("val client: EntClient"),
      "Privacy artifacts should not carry hook-only client state\n$output",
    )
  }

  @Test
  fun `privacy scope only binds the viewer, the client and lifecycle items and passes config to the runtime base`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val scope = privacyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).members
      .filterIsInstance<TypeSpec>()
      .single { it.name == "UserPrivacyScope" }

    assertEquals(
      ClassName("entkt.runtime.privacy", "EntityPrivacyScope").parameterizedBy(
        TEST_VIEWER,
        ClassName("com.example.ent", "ReadOnlyEntClient"),
        ClassName("com.example.ent", "User"),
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
      ClassName("entkt.runtime.privacy", "EntityPrivacyConfig").parameterizedBy(
        TEST_VIEWER,
        ClassName("com.example.ent", "ReadOnlyEntClient"),
        ClassName("com.example.ent", "User"),
        ClassName("com.example.ent", "UserWriteCandidate"),
        ClassName("com.example.ent", "UserUpdateRuleInput"),
        ClassName("com.example.ent", "UserDeleteRuleInput"),
      ),
      constructor.parameters.single().type,
    )
    assertEquals(listOf("config"), scope.superclassConstructorParameters.map { it.toString() })
    assertTrue(scope.propertySpecs.isEmpty(), "The config is stored only by the runtime base")
    assertTrue(scope.funSpecs.isEmpty(), "All registration forms belong in runtime")
  }
}
