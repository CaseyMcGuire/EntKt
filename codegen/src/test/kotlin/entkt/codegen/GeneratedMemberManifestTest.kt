package entkt.codegen

import entkt.codegen.manifest.GeneratedMember
import entkt.codegen.manifest.GeneratedMemberKind
import entkt.codegen.manifest.GeneratedMemberManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * verification for the generated-member collision checks manifest model. Pins the
 * grouping contract (`(artifact, name)` regardless of kind),
 * ordering stability, and the single-vs-multiple-source split.
 * covers end-to-end collision detection against real
 * schemas.
 */
class GeneratedMemberManifestTest {

    @Test
    fun `empty manifest reports no collisions`() {
        val manifest = GeneratedMemberManifest("Post", emptyList())
        assertTrue(manifest.findCollisions().isEmpty())
    }

    @Test
    fun `same name on different artifacts is not a collision`() {
        // A field property
        // can appear on both the entity class and a mutation
        // interface independently. The collision is per-artifact.
        val members = listOf(
            GeneratedMember("Post", "title", GeneratedMemberKind.PROPERTY, source = "field 'title'"),
            GeneratedMember("PostUpdate", "title", GeneratedMemberKind.PROPERTY, source = "field 'title' setter"),
        )
        val manifest = GeneratedMemberManifest("Post", members)
        assertTrue(manifest.findCollisions().isEmpty())
    }

    @Test
    fun `duplicate (artifact, name) is a collision`() {
        val members = listOf(
            GeneratedMember("PostUpdateMutationView", "unsetAuthor", GeneratedMemberKind.FUNCTION, source = "unset for FK 'author'"),
            GeneratedMember("PostUpdateMutationView", "unsetAuthor", GeneratedMemberKind.PROPERTY, source = "field 'unset_author'"),
        )
        val manifest = GeneratedMemberManifest("Post", members)

        val collisions = manifest.findCollisions()
        assertEquals(1, collisions.size)
        val c = collisions.single()
        assertEquals("Post", c.schema)
        assertEquals("PostUpdateMutationView", c.artifact)
        assertEquals("unsetAuthor", c.name)
        assertEquals(2, c.sources.size)
    }

    @Test
    fun `property-vs-function collision still triggers (V1 rejects regardless of kind)`() {
        // A property and a function with the same
        // generated name in the same artifact are a collision, even
        // if Kotlin might distinguish some callable forms by
        // signature.
        val members = listOf(
            GeneratedMember("Article", "copy", GeneratedMemberKind.PROPERTY, source = "field 'copy'"),
            GeneratedMember("Article", "copy", GeneratedMemberKind.FUNCTION, source = "data-class synthesized copy"),
        )
        val manifest = GeneratedMemberManifest("Article", members)
        assertEquals(1, manifest.findCollisions().size)
    }

    @Test
    fun `findCollisions sorts by (artifact, name) for determinism`() {
        // Listed out of order; expect sorted output.
        val members = listOf(
            GeneratedMember("PostUpdate", "zeta", GeneratedMemberKind.PROPERTY, "a"),
            GeneratedMember("PostUpdate", "zeta", GeneratedMemberKind.FUNCTION, "b"),
            GeneratedMember("PostCreateDraft", "alpha", GeneratedMemberKind.PROPERTY, "a"),
            GeneratedMember("PostCreateDraft", "alpha", GeneratedMemberKind.PROPERTY, "b"),
            GeneratedMember("PostUpdate", "alpha", GeneratedMemberKind.PROPERTY, "a"),
            GeneratedMember("PostUpdate", "alpha", GeneratedMemberKind.PROPERTY, "b"),
        )
        val manifest = GeneratedMemberManifest("Post", members)

        val collisions = manifest.findCollisions()
        assertEquals(3, collisions.size)
        // (artifact, name) ordering: PostCreateDraft/alpha, PostUpdate/alpha, PostUpdate/zeta
        assertEquals("PostCreateDraft" to "alpha", collisions[0].artifact to collisions[0].name)
        assertEquals("PostUpdate" to "alpha", collisions[1].artifact to collisions[1].name)
        assertEquals("PostUpdate" to "zeta", collisions[2].artifact to collisions[2].name)
    }

    @Test
    fun `three sources on the same name produce one collision with all three listed`() {
        // Sanity check that the validator's diagnostic gets every
        // contributing source, not just the first pair.
        val members = listOf(
            GeneratedMember("PostUpdateMutationView", "unsetName", GeneratedMemberKind.FUNCTION, "unset for field 'name'"),
            GeneratedMember("PostUpdateMutationView", "unsetName", GeneratedMemberKind.FUNCTION, "unset for FK 'name'"),
            GeneratedMember("PostUpdateMutationView", "unsetName", GeneratedMemberKind.PROPERTY, "field 'unset_name'"),
        )
        val manifest = GeneratedMemberManifest("Post", members)

        val collisions = manifest.findCollisions()
        assertEquals(1, collisions.size)
        assertEquals(3, collisions.single().sources.size)
    }
}
