package entkt.codegen

import entkt.schema.EntId
import entkt.schema.EntSchema
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class CollectSchemasTest {

    /** A schema the collector cannot instantiate: it has no no-arg constructor. */
    class RequiresTableName(tableName: String) : EntSchema(tableName, clientName = "requiresTableNames") {
        override val id = EntId.long()
    }

    /** A classpath directory holding only [schemaClass]'s class file. */
    private fun classpathDirectoryWithOnly(schemaClass: Class<*>): File {
        val root = Files.createTempDirectory("entkt_collect_schemas").toFile()
        val classFilePath = schemaClass.name.replace('.', '/') + ".class"
        val target = File(root, classFilePath)
        target.parentFile.mkdirs()
        val classFile = checkNotNull(schemaClass.classLoader.getResourceAsStream(classFilePath))
        classFile.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return root
    }

    @Test
    fun `a schema that cannot be instantiated fails with SchemaCollectionException`() {
        val classpathDirectory = classpathDirectoryWithOnly(RequiresTableName::class.java)
        try {
            val failure = assertFailsWith<SchemaCollectionException> {
                collectSchemas(listOf(classpathDirectory))
            }

            assertContains(failure.message!!, "RequiresTableName: no no-arg or all-defaults constructor")
        } finally {
            classpathDirectory.deleteRecursively()
        }
    }

    @Test
    fun `an unreadable jar fails with SchemaCollectionException and keeps the cause`() {
        val directory = Files.createTempDirectory("entkt_collect_schemas").toFile()
        try {
            val brokenJar = File(directory, "broken.jar")
            brokenJar.writeText("not a jar")

            val failure = assertFailsWith<SchemaCollectionException> {
                collectSchemas(listOf(brokenJar))
            }

            assertIs<IOException>(failure.cause)
        } finally {
            directory.deleteRecursively()
        }
    }
}
