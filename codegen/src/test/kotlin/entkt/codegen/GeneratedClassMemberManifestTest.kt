package entkt.codegen

import entkt.codegen.manifest.GeneratedClassMember
import entkt.codegen.manifest.GeneratedClassMemberKind
import entkt.codegen.manifest.GeneratedClassMemberManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * verification for the generated-member collision checks manifest model. Pins the
 * grouping contract (`(class, name)` regardless of kind),
 * ordering stability, and the single-vs-multiple-source split.
 * covers end-to-end collision detection against real
 * schemas.
 */
class GeneratedClassMemberManifestTest {

    private fun declaredMember(
        className: String,
        name: String,
        kind: GeneratedClassMemberKind,
        source: String,
    ): GeneratedClassMember {
        return GeneratedClassMember(className, name, kind, source, isFrameworkMember = false)
    }

    private fun frameworkMember(
        className: String,
        name: String,
        kind: GeneratedClassMemberKind,
        source: String,
    ): GeneratedClassMember {
        return GeneratedClassMember(className, name, kind, source, isFrameworkMember = true)
    }

    @Test
    fun `empty manifest reports no collisions`() {
        val manifest = GeneratedClassMemberManifest("Post", emptyList())
        assertTrue(manifest.findCollisions().isEmpty())
    }

    @Test
    fun `same name on different classes is not a collision`() {
        // A field property
        // can appear on both the entity class and a mutation
        // interface independently. The collision is per class.
        val members = listOf(
            declaredMember("Post", "title", GeneratedClassMemberKind.PROPERTY, source = "field 'title'"),
            declaredMember("PostUpdate", "title", GeneratedClassMemberKind.PROPERTY, source = "field 'title' setter"),
        )
        val manifest = GeneratedClassMemberManifest("Post", members)
        assertTrue(manifest.findCollisions().isEmpty())
    }

    @Test
    fun `duplicate (class, name) is a collision`() {
        val members = listOf(
            declaredMember("PostUpdateMutationView", "unsetAuthor", GeneratedClassMemberKind.FUNCTION, source = "unset for FK 'author'"),
            declaredMember("PostUpdateMutationView", "unsetAuthor", GeneratedClassMemberKind.PROPERTY, source = "field 'unset_author'"),
        )
        val manifest = GeneratedClassMemberManifest("Post", members)

        val collisions = manifest.findCollisions()
        assertEquals(1, collisions.size)
        val c = collisions.single()
        assertEquals("Post", c.schema)
        assertEquals("PostUpdateMutationView", c.className)
        assertEquals("unsetAuthor", c.name)
        assertEquals(2, c.sources.size)
    }

    @Test
    fun `property-vs-function collision still triggers (V1 rejects regardless of kind)`() {
        // A property and a function with the same
        // generated name in the same class are a collision, even
        // if Kotlin might distinguish some callable forms by
        // signature.
        val members = listOf(
            declaredMember("Article", "copy", GeneratedClassMemberKind.PROPERTY, source = "field 'copy'"),
            frameworkMember("Article", "copy", GeneratedClassMemberKind.FUNCTION, source = "data-class synthesized copy"),
        )
        val manifest = GeneratedClassMemberManifest("Article", members)
        assertEquals(1, manifest.findCollisions().size)
    }

    @Test
    fun `findCollisions sorts by (class, name) for determinism`() {
        // Listed out of order; expect sorted output.
        val members = listOf(
            declaredMember("PostUpdate", "zeta", GeneratedClassMemberKind.PROPERTY, "a"),
            declaredMember("PostUpdate", "zeta", GeneratedClassMemberKind.FUNCTION, "b"),
            declaredMember("PostCreateDraft", "alpha", GeneratedClassMemberKind.PROPERTY, "a"),
            declaredMember("PostCreateDraft", "alpha", GeneratedClassMemberKind.PROPERTY, "b"),
            declaredMember("PostUpdate", "alpha", GeneratedClassMemberKind.PROPERTY, "a"),
            declaredMember("PostUpdate", "alpha", GeneratedClassMemberKind.PROPERTY, "b"),
        )
        val manifest = GeneratedClassMemberManifest("Post", members)

        val collisions = manifest.findCollisions()
        assertEquals(3, collisions.size)
        // (class, name) ordering: PostCreateDraft/alpha, PostUpdate/alpha, PostUpdate/zeta
        assertEquals("PostCreateDraft" to "alpha", collisions[0].className to collisions[0].name)
        assertEquals("PostUpdate" to "alpha", collisions[1].className to collisions[1].name)
        assertEquals("PostUpdate" to "zeta", collisions[2].className to collisions[2].name)
    }

    @Test
    fun `three sources on the same name produce one collision with all three listed`() {
        // Sanity check that the validator's diagnostic gets every
        // contributing source, not just the first pair.
        val members = listOf(
            declaredMember("PostUpdateMutationView", "unsetName", GeneratedClassMemberKind.FUNCTION, "unset for field 'name'"),
            declaredMember("PostUpdateMutationView", "unsetName", GeneratedClassMemberKind.FUNCTION, "unset for FK 'name'"),
            declaredMember("PostUpdateMutationView", "unsetName", GeneratedClassMemberKind.PROPERTY, "field 'unset_name'"),
        )
        val manifest = GeneratedClassMemberManifest("Post", members)

        val collisions = manifest.findCollisions()
        assertEquals(1, collisions.size)
        assertEquals(3, collisions.single().sources.size)
    }
}
