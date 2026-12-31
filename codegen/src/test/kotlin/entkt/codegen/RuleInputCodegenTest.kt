package entkt.codegen

import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeAliasSpec
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.DeleteRuleInputGenerator
import entkt.codegen.mutation.UpdateRuleInputGenerator
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals

class RuleInputCodegenTest {
  private val updateGenerator = UpdateRuleInputGenerator("com.example.ent")
  private val deleteGenerator = DeleteRuleInputGenerator("com.example.ent")

  @Test
  fun `generates the update and delete input aliases in same-named files`() {
    val files = generateFileSpecs()

    assertEquals(
      listOf("UserUpdateRuleInput", "UserDeleteRuleInput"),
      files.map { it.name },
    )
    val (update, delete) = files
    assertEquals(listOf("UserUpdateRuleInput"), update.members.map { (it as TypeAliasSpec).name })
    assertEquals(listOf("UserDeleteRuleInput"), delete.members.map { (it as TypeAliasSpec).name })
  }

  @Test
  fun `update input aliases the runtime class with the entity patch candidate and edge change types`() {
    val output = output("UserUpdateRuleInput").replace("\\s+".toRegex(), " ")

    assert(
      output.contains(
        "typealias UserUpdateRuleInput = " +
          "UpdateRuleInput<User, UserUpdatePatch, UserWriteCandidate, UserEdgeChangesView>",
      ),
    ) { output }
    assert(output.contains("import entkt.runtime.mutation.UpdateRuleInput")) { output }
    assert(!output.contains("class ")) { output }
  }

  @Test
  fun `delete input aliases the runtime pair of existing entity and normalized candidate`() {
    val output = output("UserDeleteRuleInput")

    assert(output.contains("typealias UserDeleteRuleInput = DeleteRuleInput<User, UserWriteCandidate>")) { output }
    assert(output.contains("import entkt.runtime.mutation.DeleteRuleInput")) { output }
    assert(!output.contains("class ")) { output }
  }

  private fun output(fileName: String): String =
    generateFileSpecs().single { it.name == fileName }.toString()

  private fun generateFileSpecs(): List<FileSpec> {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val userSpec = EntityGenerationSpec.from(user)

    return listOf(updateGenerator.generateFileSpec(userSpec), deleteGenerator.generateFileSpec(userSpec))
  }
}
