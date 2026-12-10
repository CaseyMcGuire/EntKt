package entkt.postgres.vector

import entkt.schema.ColumnStorage
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.FieldType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class VecSchema : EntSchema("articles", clientName = "vecSchemas") {
    override val id = EntId.long()
    val title by string("title")
    val embedding by postgresVector("embedding", dimensions = 1536).nullable()
}

class PgVectorDslTest {

    @Test
    fun `postgresVector builds a PGVECTOR field carrying native storage`() {
        val s = VecSchema()
        EntSchema.resolveEdges(listOf(s))
        val f = s.fields().first { it.name == "embedding" }
        assertEquals(FieldType.PGVECTOR, f.type)
        assertTrue(f.nullable)
        val storage = f.storage
        assertTrue(storage is ColumnStorage.Native, "expected Native storage, got $storage")
        storage as ColumnStorage.Native
        assertEquals("postgres", storage.dialect)
        assertEquals("vector", storage.typeName)
        assertEquals("vector(1536)", storage.sqlType)
        assertEquals("postgres.vector", storage.codec)
        assertEquals("vector", storage.requiredExtension)
        assertEquals(1536, storage.dimensions)
    }

    @Test
    fun `dimensions out of 1_16000 throw at declaration`() {
        assertFailsWith<IllegalArgumentException> {
            object : EntSchema("t0", clientName = "t0") {
                override val id = EntId.long()
                val e by postgresVector("e", 0)
            }
        }
        assertFailsWith<IllegalArgumentException> {
            object : EntSchema("t1", clientName = "t1") {
                override val id = EntId.long()
                val e by postgresVector("e", 16001)
            }
        }
        // 3072 (e.g. OpenAI text-embedding-3-large) is valid.
        object : EntSchema("t2", clientName = "t2") {
            override val id = EntId.long()
            val e by postgresVector("e", 3072)
        }
    }

    // ── Vector index validation ────────────────────────────────────

    @Test
    fun `postgresVectorIndex on a non-vector column is rejected at declaration`() {
        val err = assertFailsWith<IllegalArgumentException> {
            object : EntSchema("nv", clientName = "nv") {
                override val id = EntId.long()
                val title by string("title")
                val i = postgresVectorIndex("i", title).hnsw(VectorMetric.Cosine)
            }
        }
        assertTrue("requires a pgvector column" in (err.message ?: ""), err.message ?: "")
    }

    @Test
    fun `postgresVectorIndex on the id is rejected at declaration`() {
        val err = assertFailsWith<IllegalArgumentException> {
            object : EntSchema("vid", clientName = "vid") {
                override val id = EntId.long()
                val i = postgresVectorIndex("i", id)
            }
        }
        assertTrue("requires a pgvector column" in (err.message ?: ""), err.message ?: "")
    }

    @Test
    fun `postgresVectorIndex on a column wider than 2000 dimensions is rejected`() {
        val err = assertFailsWith<IllegalArgumentException> {
            object : EntSchema("big", clientName = "big") {
                override val id = EntId.long()
                val emb by postgresVector("emb", 3072)
                val i = postgresVectorIndex("i", emb).hnsw(VectorMetric.Cosine)
            }
        }
        assertTrue("2000 dimensions" in (err.message ?: ""), err.message ?: "")
    }

    @Test
    fun `hnsw on a plain index() is rejected`() {
        val err = assertFailsWith<IllegalArgumentException> {
            object : EntSchema("plain", clientName = "plain") {
                override val id = EntId.long()
                val emb by postgresVector("emb", 4)
                val i = index("i", emb).hnsw(VectorMetric.Cosine)
            }
        }
        assertTrue("only valid on a postgresVectorIndex" in (err.message ?: ""), err.message ?: "")
    }

    @Test
    fun `ivfflat with non-positive lists is rejected`() {
        val err = assertFailsWith<IllegalArgumentException> {
            object : EntSchema("ivf", clientName = "ivf") {
                override val id = EntId.long()
                val emb by postgresVector("emb", 4)
                val i = postgresVectorIndex("i", emb).ivfflat(VectorMetric.L2, lists = 0)
            }
        }
        assertTrue("lists must be > 0" in (err.message ?: ""), err.message ?: "")
    }

    @Test
    fun `vector index without an access method is a declaration problem`() {
        val s = object : EntSchema("noam", clientName = "noam") {
            override val id = EntId.long()
            val emb by postgresVector("emb", 4)
            val i = postgresVectorIndex("i", emb)
        }

        val problem = s.findDeclarationProblems().single()

        assertTrue("requires an access method" in problem, problem)
    }

    @Test
    fun `valid hnsw index builds with its native metadata`() {
        val s = object : EntSchema("okh", clientName = "okh") {
            override val id = EntId.long()
            val emb by postgresVector("emb", 4)
            val h = postgresVectorIndex("h", emb).hnsw(VectorMetric.Cosine)
        }
        EntSchema.resolveEdges(listOf(s))
        val h = s.indexes().single()

        assertEquals(emptyList(), s.findDeclarationProblems())
        assertEquals("hnsw", h.using)
        assertEquals(listOf("vector_cosine_ops"), h.opclasses)
        assertEquals(null, h.with)
        assertEquals(false, h.unique)
    }

    @Test
    fun `valid ivfflat index builds with its native metadata`() {
        val s = object : EntSchema("okv", clientName = "okv") {
            override val id = EntId.long()
            val emb by postgresVector("emb", 4)
            val v = postgresVectorIndex("v", emb).ivfflat(VectorMetric.L2, lists = 100)
        }
        EntSchema.resolveEdges(listOf(s))
        val v = s.indexes().single()

        assertEquals(emptyList(), s.findDeclarationProblems())
        assertEquals("ivfflat", v.using)
        assertEquals(listOf("vector_l2_ops"), v.opclasses)
        assertEquals(mapOf("lists" to "100"), v.with)
    }
}
