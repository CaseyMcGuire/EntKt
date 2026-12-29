package entkt.codegen

import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HookStateCodegenTest {
  private class Record : EntSchema("records", clientName = "records") {
    override val id = EntId.long()
    val name by string("name")
    val description by string("description").nullable()
    val createdAt by instant("created_at").immutable()
  }

  private class Empty : EntSchema("empty", clientName = "empty") {
    override val id = EntId.long()
  }

  private class ImmutableOnly : EntSchema("immutable_only", clientName = "immutableOnly") {
    override val id = EntId.long()
    val name by string("name").immutable()
  }

  private class PrivM2MPost : EntSchema("m2m_priv_posts", clientName = "privM2MPosts") {
    override val id = EntId.long()
    val title by string("title")
    val tags by manyToMany<PrivM2MTag>()
      .throughLink<PrivM2MPostTagJunction>(PrivM2MPostTagJunction::post, PrivM2MPostTagJunction::tag)
  }

  private class PrivM2MTag : EntSchema("m2m_priv_tags", clientName = "privM2MTags") {
    override val id = EntId.uuid()
    val name by string("name")
  }

  private class PrivM2MPostTagJunction : EntSchema("m2m_priv_post_tags", clientName = "privM2MPostTagJunctions") {
    override val id = EntId.long()
    val post by belongsTo<PrivM2MPost>("post_id").onDelete(entkt.schema.OnDelete.CASCADE)
    val tag by belongsTo<PrivM2MTag>("tag_id").onDelete(entkt.schema.OnDelete.CASCADE)
    val pair = index("idx_m2m_priv_post_tags_pair", post.fk, tag.fk).unique()
  }

  private fun states(schema: EntSchema): Map<String, TypeSpec> =
    generateHookStateFileSpecs(EntityGenerationSpec.from(schema))
      .associate { it.name to it.members.filterIsInstance<TypeSpec>().single() }

  @Test
  fun `setters share one private reconstruction function per state`() {
    for ((name, state) in states(Record())) {
      val copy = state.funSpecs.single { it.name == "copy" }
      assertEquals(setOf(KModifier.PRIVATE), copy.modifiers, name)

      val expectedFields = if (name == "RecordBeforeCreateState") {
        listOf("name", "description", "createdAt")
      } else {
        listOf("name", "description")
      }
      assertEquals(expectedFields, copy.parameters.map { it.name }, name)
      for (parameter in copy.parameters) {
        assertEquals("this.${parameter.name}", parameter.defaultValue.toString(), name)
      }

      val replacements = state.funSpecs.filterNot { it.name == "copy" }
      assertEquals(expectedFields.size * 2, replacements.size, name)
      for (replacement in replacements) {
        val code = replacement.body.toString()
        assertTrue(code.startsWith("return copy("), "$name.${replacement.name}: $code")
        assertEquals(1, code.lineSequence().count { it.isNotBlank() }, code)
      }
      assertEquals(1, state.funSpecs.count { "$name(" in it.body.toString() }, name)
    }
  }

  @Test
  fun `empty states do not emit unused copy helpers`() {
    for ((name, state) in states(Empty())) {
      assertTrue(state.funSpecs.isEmpty(), name)
    }
  }

  @Test
  fun `immutable-only fields need a copy helper only in before-create state`() {
    val states = states(ImmutableOnly())

    assertTrue(states.getValue("ImmutableOnlyBeforeSaveState").funSpecs.isEmpty())
    assertTrue(states.getValue("ImmutableOnlyBeforeUpdateState").funSpecs.isEmpty())
    assertEquals(
      setOf("setName", "unsetName", "copy"),
      states.getValue("ImmutableOnlyBeforeCreateState").funSpecs.map { it.name }.toSet(),
    )
  }

  private fun makeLinkM2MHookStateOutput(): String {
    val post = PrivM2MPost()
    val tag = PrivM2MTag()
    val postTag = PrivM2MPostTagJunction()
    EntSchema.resolveEdges(listOf(post, tag, postTag))
    return generateHookStateFileSpecs(EntityGenerationSpec.from(post))
      .single { it.name == "PrivM2MPostBeforeUpdateState" }
      .toString()
      .replace("\\s+".toRegex(), " ")
  }

  @Test
  fun `beforeUpdate state gains a pendingEdges field`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = generateHookStateFileSpecs(EntityGenerationSpec.from(user))
      .single { it.name == "UserBeforeUpdateState" }.toString()
      .replace("\\s+".toRegex(), " ")

    assertContains(output, "pendingEdges: UserPendingEdgeOps")
    assertContains(output, "public val pendingEdges: UserPendingEdgeOps")
    assertContains(output, ": BeforeUpdateHookState<User>")
  }

  @Test
  fun `beforeSave state implements its lifecycle marker`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = generateHookStateFileSpecs(EntityGenerationSpec.from(user))
      .single { it.name == "UserBeforeSaveState" }.toString()

    assertContains(output, ": BeforeSaveHookState<User>")
  }

  @Test
  fun `beforeUpdate state for entity with M2M edge is typed against per-entity aggregator`() {
    val output = makeLinkM2MHookStateOutput()

    // The pendingEdges field is typed to the per-entity aggregator,
    // not the generic PendingEdgeOps<ID>.
    assertContains(output, "pendingEdges: PrivM2MPostPendingEdgeOps")
  }
}
