package entkt.codegen

import entkt.codegen.fixtures.Car
import entkt.codegen.fixtures.User
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.PendingEdgeOpsGenerator
import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class PendingEdgeOpsGeneratorTest {

  private val pendingEdgeOpsGenerator = PendingEdgeOpsGenerator("com.example.ent")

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

  private fun makeLinkM2MEntitySpec(): EntityGenerationSpec {
    val post = PrivM2MPost()
    val tag = PrivM2MTag()
    val postTag = PrivM2MPostTagJunction()
    EntSchema.resolveEdges(listOf(post, tag, postTag))

    return EntityGenerationSpec.from(post)
  }

  @Test
  fun `emits empty PendingEdgeOps aggregator for schemas without link-table edges`() {
    val user = User()
    EntSchema.resolveEdges(listOf(user, Car()))
    val output = pendingEdgeOpsGenerator.generateFileSpec(EntityGenerationSpec.from(user)).toString()
      .replace("\\s+".toRegex(), " ")

    // Aggregator type exists so the hook context has uniform shape.
    // It's a plain class (not data) because Kotlin rejects zero-param
    // data classes. The no-arg constructor lets the hook context
    // default-construct it.
    assertContains(output, "public class UserPendingEdgeOps()")
    assertContains(output, ": UpdatePendingEdges<User>")
    assertFalse(
      output.contains("public data class UserPendingEdgeOps"),
      "Empty aggregator must not be a data class\n$output",
    )
  }

  @Test
  fun `emits typed PendingEdgeOps aggregator with one field per link-table edge`() {
    val output = pendingEdgeOpsGenerator.generateFileSpec(makeLinkM2MEntitySpec()).toString()
      .replace("\\s+".toRegex(), " ")

    // Data class with typed `tags: PendingEdgeOps<UUID>` field
    // defaulting to empty (so callers can construct without args).
    assertContains(output, "public data class PrivM2MPostPendingEdgeOps")
    assertContains(output, ": UpdatePendingEdges<PrivM2MPost>")
    assertContains(output, "public val tags: PendingEdgeOps<UUID>")
    assertContains(output, "PendingEdgeOps()")
  }
}
