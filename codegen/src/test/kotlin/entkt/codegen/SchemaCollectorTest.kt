package entkt.codegen

import entkt.schema.EntId
import entkt.schema.EntSchema
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/** Checks which classes [SchemaCollector] collects from a classpath and how it reports the ones it cannot use. */
class SchemaCollectorTest {

    /** Holds every classpath entry a test builds. JUnit deletes it after the test. */
    @field:TempDir
    lateinit var temporaryDirectory: File

    class Zebra : EntSchema("zebras", clientName = "zebras") {
        override val id = EntId.long()
    }

    class Apple : EntSchema("apples", clientName = "apples") {
        override val id = EntId.long()
    }

    abstract class AbstractSchema : EntSchema("abstract_schemas", clientName = "abstractSchemas") {
        override val id = EntId.long()
    }

    inner class InnerSchema : EntSchema("inner_schemas", clientName = "innerSchemas") {
        override val id = EntId.long()
    }

    class NotASchema

    /** A schema the collector cannot instantiate: it has no no-arg constructor. */
    class RequiresTableName(tableName: String) : EntSchema(tableName, clientName = "requiresTableNames") {
        override val id = EntId.long()
    }

    object SingletonSchema : EntSchema("singleton_schemas", clientName = "singletonSchemas") {
        override val id = EntId.long()
    }

    class ThrowsWhenConstructed : EntSchema("throwing_schemas", clientName = "throwingSchemas") {
        override val id = EntId.long()

        init {
            error("constructor failed on purpose")
        }
    }

    @Test
    fun `concrete schema classes in a directory or a jar are returned sorted by entity name`() {
        // Zebra comes before Apple so the jar is scanned out of order. The last five cannot be
        // schemas: abstract, inner, local, anonymous, and not an EntSchema.
        val classFilePathToBytes = readClassFiles(
            listOf(
                Zebra::class.java,
                Apple::class.java,
                AbstractSchema::class.java,
                InnerSchema::class.java,
                declareLocalSchemaClass(),
                declareAnonymousSchemaClass(),
                NotASchema::class.java,
            ),
        )
        val entryKindToClasspathEntry = mapOf(
            "directory" to createClasspathDirectory(classFilePathToBytes),
            "jar" to createClasspathJar(classFilePathToBytes),
        )

        for ((entryKind, classpathEntry) in entryKindToClasspathEntry) {
            val schemas = SchemaCollector(listOf(classpathEntry)).collectSchemas()

            assertEquals(listOf(Apple::class, Zebra::class), schemas.map { schema -> schema::class }, entryKind)
        }
    }

    @Test
    fun `a schema class that cannot be instantiated fails the collection with the class and the reason`() {
        val schemaClassToReason = mapOf(
            RequiresTableName::class.java to
                "RequiresTableName: no no-arg or all-defaults constructor",
            SingletonSchema::class.java to
                "SingletonSchema: object singleton (EntSchema must be a class, not an object)",
            ThrowsWhenConstructed::class.java to
                "ThrowsWhenConstructed: construction failed: constructor failed on purpose",
        )

        for ((schemaClass, reason) in schemaClassToReason) {
            // Apple is valid, so the failure shows that one bad schema stops the whole collection.
            val classFilePathToBytes = readClassFiles(listOf(Apple::class.java, schemaClass))
            val classpathDirectory = createClasspathDirectory(classFilePathToBytes)

            val failure = assertFailsWith<SchemaCollectionException> {
                SchemaCollector(listOf(classpathDirectory)).collectSchemas()
            }

            assertContains(failure.message!!, reason)
        }
    }

    @Test
    fun `a class that cannot be loaded is reported only when no schema is found`() {
        // A class file the JVM rejects. It stands in for a class with a missing dependency: both fail to link.
        val unloadableClassFile = mapOf("Unloadable.class" to "not a class file".toByteArray())
        val appleClassFile = readClassFiles(listOf(Apple::class.java))
        val unloadableClassOnly = createClasspathDirectory(unloadableClassFile)
        val unloadableClassBesideSchema = createClasspathDirectory(unloadableClassFile + appleClassFile)

        val failure = assertFailsWith<SchemaCollectionException> {
            SchemaCollector(listOf(unloadableClassOnly)).collectSchemas()
        }
        val schemas = SchemaCollector(listOf(unloadableClassBesideSchema)).collectSchemas()

        assertContains(failure.message!!, "No EntSchema classes found")
        assertContains(failure.message!!, "Unloadable")
        assertEquals(listOf(Apple::class), schemas.map { schema -> schema::class })
    }

    @Test
    fun `an unreadable jar fails with SchemaCollectionException and keeps the cause`() {
        val brokenJar = File(temporaryDirectory, "broken.jar")
        brokenJar.writeText("not a jar")

        val failure = assertFailsWith<SchemaCollectionException> {
            SchemaCollector(listOf(brokenJar)).collectSchemas()
        }

        assertIs<IOException>(failure.cause)
    }

    /** The class of a schema that is declared inside a function. */
    private fun declareLocalSchemaClass(): Class<*> {
        class LocalSchema : EntSchema("local_schemas", clientName = "localSchemas") {
            override val id = EntId.long()
        }

        return LocalSchema::class.java
    }

    /** The class of a schema that is declared as an anonymous object. */
    private fun declareAnonymousSchemaClass(): Class<*> {
        val anonymousSchema = object : EntSchema("anonymous_schemas", clientName = "anonymousSchemas") {
            override val id = EntId.long()
        }

        return anonymousSchema.javaClass
    }

    /** The class files of [classes], read from the test classpath and keyed by their path in a classpath entry. */
    private fun readClassFiles(classes: List<Class<*>>): Map<String, ByteArray> =
        classes.associate { loadedClass ->
            val classFilePath = loadedClass.name.replace('.', '/') + ".class"
            val classFile = checkNotNull(loadedClass.classLoader.getResourceAsStream(classFilePath))

            classFilePath to classFile.use { input -> input.readBytes() }
        }

    /** A new directory, laid out like a classpath entry, that holds [filePathToBytes]. */
    private fun createClasspathDirectory(filePathToBytes: Map<String, ByteArray>): File {
        val directory = Files.createTempDirectory(temporaryDirectory.toPath(), "classes").toFile()

        for ((filePath, bytes) in filePathToBytes) {
            val file = File(directory, filePath)
            file.parentFile.mkdirs()
            file.writeBytes(bytes)
        }

        return directory
    }

    /** A new jar whose entries are [filePathToBytes], in that order. */
    private fun createClasspathJar(filePathToBytes: Map<String, ByteArray>): File {
        val jar = Files.createTempFile(temporaryDirectory.toPath(), "classes", ".jar").toFile()

        JarOutputStream(jar.outputStream()).use { output ->
            for ((filePath, bytes) in filePathToBytes) {
                output.putNextEntry(JarEntry(filePath))
                output.write(bytes)
                output.closeEntry()
            }
        }

        return jar
    }
}
