package entkt.codegen

import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.PolicyScopeGenerator
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains

class PolicyScopeGeneratorTest {

  private val policyScopeGenerator = PolicyScopeGenerator("com.example.ent", TEST_VIEWER)

  @Test
  fun `generates PolicyScope with privacy block`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = policyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

    assertContains(output, "class UserPolicyScope")
    assertContains(output, "fun privacy(block: UserPrivacyScope.() -> Unit)")
  }

  @Test
  fun `generates PolicyScope with validation block`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = policyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

    assertContains(output, "fun validation(block: UserValidationScope.() -> Unit)")
  }

  @Test
  fun `PolicyScope constructor takes both privacy and validation config`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = policyScopeGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()
      .replace("\\s+".toRegex(), " ")

    assertContains(
      output,
      "privacyConfig: EntityPrivacyConfig<AppViewer, ReadOnlyEntClient, User, UserWriteCandidate, " +
        "UserUpdateRuleInput, UserDeleteRuleInput>",
    )
    assertContains(
      output,
      "validationConfig: EntityValidationConfig<ReadOnlyEntClient, UserWriteCandidate, " +
        "UserUpdateRuleInput, UserDeleteRuleInput>",
    )
  }
}
