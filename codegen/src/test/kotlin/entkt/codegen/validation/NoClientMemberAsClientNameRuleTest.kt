package entkt.codegen.validation

import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.EntGenerator
import entkt.codegen.TEST_VIEWER_TYPE
import entkt.runtime.repository.AbstractEntClient
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.reflect.full.declaredMembers
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

class NoClientMemberAsClientNameRuleTest {

  /** A schema whose client name a test chooses. */
  private class Vehicle(clientName: String) : EntSchema("vehicles", clientName = clientName) {
    override val id = EntId.int()
  }

  @Test
  fun `a client name the generated client does not use is valid`() {
    val result = NoClientMemberAsClientNameRule.validate(Vehicle(clientName = "vehicles"))

    assertEquals(SchemaValidationResult.Valid, result)
  }

  @Test
  fun `a client name that is a member of the generated client is reported`() {
    val result = NoClientMemberAsClientNameRule.validate(Vehicle(clientName = "driver"))

    assertIs<SchemaValidationResult.Invalid>(result)
    assertContains(
      result.reasons.single(),
      "Schema 'Vehicle': clientName = 'driver' collides with a fixed member of the generated client",
    )
  }

  @Test
  fun `every member the generated client classes declare besides the client names is reported`() {
    val schemas = listOf(Vehicle(clientName = "vehicles"))
    EntSchema.resolveEdges(schemas)
    val clientClassNames =
      setOf("EntClient", "EntClientConfig", "EntClientHooks", "EntClientPolicies", "EntClientInterceptors")
    val clientTypes = EntGenerator("com.example.ent", TEST_VIEWER_TYPE)
      .generateFileSpecs(schemas)
      .filter { it.name in clientClassNames }
      .map { it.members.filterIsInstance<TypeSpec>().single() }
    val generatedMemberNames = clientTypes
      .flatMap { type -> type.propertySpecs.map { it.name } + type.funSpecs.map { it.name } }
      .filter { !it.startsWith("vehicles") && !it.startsWith("constructor") }
    // EntClient inherits the rest of its members from the runtime base class.
    val inheritedMemberNames = AbstractEntClient::class.declaredMembers.map { it.name }
    val fixedMemberNames = (generatedMemberNames + inheritedMemberNames).toSortedSet()

    val unreported = fixedMemberNames.filter { name ->
      NoClientMemberAsClientNameRule.validate(Vehicle(clientName = name)) == SchemaValidationResult.Valid
    }

    assertEquals(clientClassNames.size, clientTypes.size)
    assertEquals(emptyList(), unreported, "members: $fixedMemberNames")
  }
}
