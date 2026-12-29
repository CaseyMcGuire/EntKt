package entkt.codegen

import entkt.schema.EntId
import entkt.schema.EntSchema
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

private class BinaryRecord : EntSchema("binary_records", clientName = "binaryRecords") {
    override val id = EntId.long()
    val payload by bytes("payload")
    val thumbnail by bytes("thumbnail").nullable()
}

class BytesCodegenTest {
    private val files: Map<String, String> by lazy {
        val schema = BinaryRecord()
        EntSchema.resolveEdges(listOf(schema))
        EntGenerator("com.example.ent", TEST_VIEWER_TYPE, generateEntExplorer = true)
            .generateFileSpecs(listOf(schema))
            .associate { it.name to it.toString().replace(Regex("\\s+"), " ") }
    }

    @Test
    fun `binary types propagate through entities columns drafts and lifecycle values`() {
        val entity = files.getValue("BinaryRecord")
        assertContains(entity, "Column<BinaryRecord, Bytes>(\"payload\")")
        assertContains(entity, "NullableColumn<BinaryRecord, Bytes>(\"thumbnail\")")
        assertContains(entity, "row[\"payload\"] as Bytes")
        assertContains(entity, "row[\"thumbnail\"] as Bytes?")

        for (name in listOf(
            "BinaryRecord", "BinaryRecordCreateDraft", "BinaryRecordUpdateDraft",
            "BinaryRecordWriteCandidate", "BinaryRecordUpdatePatch",
            "BinaryRecordBeforeSaveState", "BinaryRecordBeforeCreateState", "BinaryRecordBeforeUpdateState",
        )) {
            val source = files.getValue(name)
            assertContains(source, "import entkt.types.Bytes", message = name)
            assertFalse("ByteArray" in source, name)
        }
        assertContains(files.getValue("BinaryRecordWriteCandidate"), "data class BinaryRecordWriteCandidate")
        val updatePatch = files.getValue("BinaryRecordUpdatePatch")
        assertContains(updatePatch, "data class BinaryRecordUpdatePatch")
        assertContains(updatePatch, "val payload: FieldPatch<Bytes>")
        assertContains(updatePatch, "val thumbnail: FieldPatch<Bytes?>")
    }

    @Test
    fun `binary fields do not generate equality overrides or lifecycle array copies`() {
        for ((name, source) in files) {
            assertFalse("override fun equals" in source, name)
            assertFalse("override fun hashCode" in source, name)
            assertFalse("copyOf" in source, name)
            assertFalse("toByteArray" in source, name)
        }
    }

    @Test
    fun `explorer shows Bytes without changing binary filtering capabilities`() {
        val explorer = files.getValue("BinaryRecordExplorerEntity")
        assertContains(
            explorer,
            """EntExplorerColumn(name = "payload", type = FieldType.BYTES, nullable = false, unique = false, sensitive = false, filterable = false, orderable = false, entType = "Bytes")""",
        )
        assertContains(explorer, "entity.payload.size")
    }
}
