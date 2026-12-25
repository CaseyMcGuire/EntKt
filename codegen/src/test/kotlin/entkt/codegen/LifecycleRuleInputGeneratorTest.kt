package entkt.codegen

import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeAliasSpec
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.DeleteRuleInputGenerator
import entkt.codegen.mutation.UpdateRuleInputGenerator
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertEquals

class LifecycleRuleInputGeneratorTest {
    private val updateGenerator = UpdateRuleInputGenerator("com.example.ent")
    private val deleteGenerator = DeleteRuleInputGenerator("com.example.ent")

    @Test
    fun `generates only the update input class and the delete input alias in same-named files`() {
        val files = generateFileSpecs()

        assertEquals(
            listOf("UserUpdateRuleInput", "UserDeleteRuleInput"),
            files.map { it.name },
        )
        val (update, delete) = files
        assertEquals(listOf("UserUpdateRuleInput"), update.members.map { (it as TypeSpec).name })
        assertEquals(listOf("UserDeleteRuleInput"), delete.members.map { (it as TypeAliasSpec).name })
    }

    @Test
    fun `update input implements the rule input marker for its entity`() {
        assert(output("UserUpdateRuleInput").contains(") : UpdateRuleInput<User>"))
    }

    @Test
    fun `update input contains before patches candidate and edge changes`() {
        val output = output("UserUpdateRuleInput")
        val constructor = constructorOf(output, "UserUpdateRuleInput")

        assert(constructor.contains("val before: User"))
        assert(constructor.contains("val requestedPatch: UserUpdatePatch"))
        assert(constructor.contains("val effectivePatch: UserUpdatePatch"))
        assert(constructor.contains("val candidate: UserWriteCandidate"))
        assert(constructor.contains("val edgeChanges: UserEdgeChangesView"))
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

    private fun constructorOf(output: String, className: String): String {
        val classStart = output.indexOf("data class $className")
        check(classStart >= 0) { "Missing $className in generated output" }
        val constructorEnd = output.indexOf("\n)", classStart)
        check(constructorEnd >= 0) { "Missing constructor end for $className" }
        return output.substring(classStart, constructorEnd)
    }
}
