package entkt.codegen

import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.entity.EntityGenerator
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.UpdatePatchGenerator
import entkt.codegen.mutation.WriteCandidateGenerator
import entkt.runtime.driver.JsonMapperIds
import entkt.runtime.mutation.FieldPatch
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class WriteCandidateGeneratorTest {

  private val writeCandidateGenerator = WriteCandidateGenerator("com.example.ent")
  private val updatePatchGenerator = UpdatePatchGenerator("com.example.ent")

  @Test
  fun `generates WriteCandidate with all schema fields except id`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = writeCandidateGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()

    assertContains(output, "data class UserWriteCandidate")
    assertContains(output, ": WriteCandidate<User>")
    assertContains(output, "val name: String")
    assertContains(output, "val email: String")
    assertContains(output, "val age: Int?")
    assertFalse(
      output.contains("val id:"),
      "WriteCandidate should not have id\n$output",
    )
  }

  @Test
  fun `redacting an immutable field preserves array display and leaves the patch formatter alone`() {
    class Credential : EntSchema("credentials", clientName = "credentials") {
      override val id = EntId.long()
      val token by string("token").sensitive().immutable()
      val bytes by json<ByteArray>("bytes").nullable()
    }
    val schema = Credential()
    EntSchema.resolveEdges(listOf(schema))
    val entitySpec = EntityGenerationSpec.from(schema)
    val files = listOf(
      writeCandidateGenerator.generateFileSpec(entitySpec),
      updatePatchGenerator.generateFileSpec(entitySpec),
    )
    val types = files.flatMap { file -> file.members }
      .filterIsInstance<TypeSpec>()
      .associateBy { it.name }

    val candidate = types.getValue("CredentialWriteCandidate").funSpecs.single { it.name == "toString" }
    assertContains(candidate.body.toString(), "token=<redacted by EntKt>")
    assertContains(candidate.body.toString(), "bytes=\${bytes.contentToString()}")
    assertFalse(types.getValue("CredentialUpdatePatch").funSpecs.any { it.name == "toString" })
  }

  @Test
  fun `a sensitive FieldPatch stored as JSON only exposes the outer update assignment`() {
    class AuditEntry : EntSchema("audit_entries", clientName = "auditEntries") {
      override val id = EntId.long()
      val change by json<FieldPatch<String>>("change").nullable().sensitive()
    }
    val schema = AuditEntry()
    EntSchema.resolveEdges(listOf(schema))
    val entity = EntityGenerator("com.example.ent", jsonMapper = JsonMapperIds.JACKSON)
      .generateFileSpec(EntityGenerationSpec.from(schema))
    val writeCandidate = writeCandidateGenerator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()
    val updatePatch = updatePatchGenerator.generateFileSpec(EntityGenerationSpec.from(schema)).toString()

    assertContains(entity.toString(), "change=<redacted by EntKt>")
    assertContains(writeCandidate, "change=<redacted by EntKt>")
    assertContains(updatePatch, "change=\${change.toRedactedString()}")
  }

  @Test
  fun `id-only schema emits constructible WriteCandidate class`() {
    class Empty : EntSchema("empties", clientName = "empties") {
      override val id = EntId.int()
    }
    val idOnly = Empty()
    EntSchema.resolveEdges(listOf(idOnly))
    val output = writeCandidateGenerator.generateFileSpec(EntityGenerationSpec.from(idOnly)).toString()

    assertContains(output, "class EmptyWriteCandidate")
    assertContains(output, ": WriteCandidate<Empty>")
    assertFalse(
      output.contains("data class EmptyWriteCandidate"),
      "Should not be a data class (no properties)\n$output",
    )
    assertFalse(
      output.contains("object EmptyWriteCandidate"),
      "Should not be an object (must be constructible with parens)\n$output",
    )
  }
}
