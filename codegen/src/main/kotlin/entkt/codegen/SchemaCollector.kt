package entkt.codegen

import entkt.schema.EntSchema
import java.io.File
import java.lang.reflect.Modifier
import java.net.URLClassLoader
import java.util.jar.JarFile
import kotlin.reflect.full.createInstance

/**
 * Finds the [EntSchema] subclasses on a classpath and instantiates them,
 * but does **not** validate them or resolve their edges. Pass the collected
 * schemas to [SchemaInspector.validate], [EntGenerator.generateFileSpecs] or
 * [EntitySchemaBuilder.buildEntitySchemas], which do both, before accessing
 * edges.
 */
class SchemaCollector(private val classpath: Iterable<File>) {
    /** What loading one class from the classpath produced. */
    private sealed interface SchemaLoadResult {
        data class Loaded(val schema: EntSchema) : SchemaLoadResult

        data object NotASchema : SchemaLoadResult

        /** A concrete [EntSchema] subclass that could not be instantiated. */
        data class SchemaFailure(val reason: String) : SchemaLoadResult

        /** A class that failed to link. It may be a schema behind a missing dependency. */
        data class LoadFailure(val reason: String) : SchemaLoadResult
    }

    /**
     * Returns one instance of each schema class on the classpath, sorted by entity name.
     *
     * @throws SchemaCollectionException when the classpath cannot be scanned
     *   or a schema class cannot be instantiated
     */
    fun collectSchemas(): List<EntSchema> {
        try {
            return instantiateSchemas()
        } catch (e: Exception) {
            throw SchemaCollectionException(e.message ?: e.toString(), e)
        }
    }

    private fun instantiateSchemas(): List<EntSchema> {
        val classLoader = URLClassLoader(
            classpath.map { it.toURI().toURL() }.toTypedArray(),
            EntSchema::class.java.classLoader,
        )
        val loadResults = findClassNames().map { className -> loadSchema(classLoader, className) }

        // Concrete EntSchema subclasses that couldn't be instantiated are always
        // fatal — silently dropping them would remove entities from codegen output.
        val schemaFailures = loadResults.filterIsInstance<SchemaLoadResult.SchemaFailure>()
        if (schemaFailures.isNotEmpty()) {
            val detail = schemaFailures.joinToString("\n  - ", prefix = "\n  - ") { it.reason }
            error("Found EntSchema classes that could not be loaded:$detail")
        }

        // Generic class-loading failures are only reported when no schemas were
        // found at all — they may include the user's schemas behind a missing dep.
        val schemas = loadResults.filterIsInstance<SchemaLoadResult.Loaded>().map { it.schema }
        val loadFailures = loadResults.filterIsInstance<SchemaLoadResult.LoadFailure>()
        if (schemas.isEmpty() && loadFailures.isNotEmpty()) {
            val detail = loadFailures.joinToString("\n  - ", prefix = "\n  - ") { it.reason }
            error(
                "No EntSchema classes found. The following classes failed to load " +
                    "(missing dependency?) and may include your schemas:$detail",
            )
        }

        // Sort by schema name so output is deterministic regardless of
        // classpath scan order (directory walk, JAR entry order).
        return schemas.sortedBy { it.entityName }
    }

    private fun findClassNames(): List<String> =
        classpath.flatMap { entry -> findClassNamesInEntry(entry) }

    private fun findClassNamesInEntry(entry: File): List<String> = when {
        entry.isDirectory -> findClassNamesInDirectory(entry)
        entry.isFile && entry.extension == "jar" -> findClassNamesInJar(entry)
        else -> emptyList()
    }

    private fun findClassNamesInDirectory(root: File): List<String> =
        root.walkTopDown()
            .filter { file -> file.isFile && file.extension == "class" }
            .map { file -> file.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .toList()

    private fun findClassNamesInJar(jar: File): List<String> =
        JarFile(jar).use { jarFile ->
            jarFile.entries().asSequence()
                .filter { entry -> !entry.isDirectory && entry.name.endsWith(".class") && "META-INF/" !in entry.name }
                .map { entry -> entry.name.removeSuffix(".class").replace('/', '.') }
                .toList()
        }

    private fun loadSchema(classLoader: ClassLoader, className: String): SchemaLoadResult {
        val loadedClass = try {
            classLoader.loadClass(className)
        } catch (_: ClassNotFoundException) {
            return SchemaLoadResult.NotASchema
        } catch (e: LinkageError) {
            return SchemaLoadResult.LoadFailure("$className: ${e.message}")
        }

        if (!isSchemaClass(loadedClass)) {
            return SchemaLoadResult.NotASchema
        }

        return instantiateSchema(loadedClass.asSubclass(EntSchema::class.java))
    }

    /** Whether [loadedClass] is a concrete, named [EntSchema] subclass at top level or statically nested. */
    private fun isSchemaClass(loadedClass: Class<*>): Boolean {
        if (!EntSchema::class.java.isAssignableFrom(loadedClass)) {
            return false
        }
        // Skip abstract base classes — they can't be instantiated and are intentionally not schemas
        if (Modifier.isAbstract(loadedClass.modifiers)) {
            return false
        }
        // Skip anonymous, local, synthetic, and non-static inner classes —
        // only named top-level or static-nested classes are schemas
        if (loadedClass.isAnonymousClass || loadedClass.isLocalClass || loadedClass.isSynthetic) {
            return false
        }
        if (loadedClass.isMemberClass && !Modifier.isStatic(loadedClass.modifiers)) {
            return false
        }

        return !loadedClass.simpleName.isNullOrEmpty()
    }

    private fun instantiateSchema(schemaClass: Class<out EntSchema>): SchemaLoadResult {
        // Concrete EntSchema subclass failures are always fatal — silently
        // dropping a schema would remove entities from codegen output.
        if (schemaClass.kotlin.objectInstance != null) {
            return SchemaLoadResult.SchemaFailure(
                "${schemaClass.simpleName}: object singleton (EntSchema must be a class, not an object)",
            )
        }

        val schema = try {
            schemaClass.kotlin.createInstance()
        } catch (_: IllegalArgumentException) {
            // createInstance() throws IllegalArgumentException when there is no
            // callable no-arg or all-defaults constructor.
            return SchemaLoadResult.SchemaFailure("${schemaClass.simpleName}: no no-arg or all-defaults constructor")
        } catch (e: Exception) {
            return SchemaLoadResult.SchemaFailure(
                "${schemaClass.simpleName}: construction failed: ${e.cause?.message ?: e.message}",
            )
        }

        return SchemaLoadResult.Loaded(schema)
    }
}
