package entkt.codegen

import entkt.codegen.metadata.EdgeJoin
import entkt.codegen.metadata.columnMetadataFor
import entkt.codegen.metadata.idStrategyName
import entkt.codegen.metadata.indexableColumnMap
import entkt.codegen.metadata.resolveEdgeJoin
import entkt.codegen.metadata.resolveM2MEdgeJoin
import entkt.codegen.metadata.requiredOneConstraintsFor
import entkt.runtime.driver.ColumnMetadata
import entkt.runtime.driver.EdgeMetadata
import entkt.runtime.driver.EntitySchema
import entkt.runtime.driver.ForeignKeyRef
import entkt.runtime.driver.IdStrategy
import entkt.runtime.driver.IndexMetadata
import entkt.schema.Edge
import entkt.schema.EntSchema
import java.io.File
import java.net.URLClassLoader
import java.util.jar.JarFile
import kotlin.reflect.KClass
import kotlin.reflect.full.createInstance

/**
 * Scan the given classpath entries (directories and JARs) for [EntSchema]
 * subclasses. Instantiates each class, collects all schema instances,
 * finalizes cross-schema references, and returns [SchemaInput] ready for
 * codegen or [buildEntitySchemas].
 */
fun scanForSchemas(classpath: Iterable<File>): List<SchemaInput> {
    val schemas = collectSchemas(classpath)
    ensureFinalized(schemas)
    return schemas
}

/**
 * Scan the given classpath entries for [EntSchema] subclasses and
 * instantiate them, but do **not** finalize or validate. The returned
 * inputs are unfinalized — callers must run [ensureFinalized] (or pass
 * them to [SchemaInspector.validate]/[SchemaInspector.explain]) before
 * accessing edges or generating code.
 *
 * @throws SchemaCollectionException when the classpath cannot be scanned
 *   or a schema class cannot be instantiated
 */
fun collectSchemas(classpath: Iterable<File>): List<SchemaInput> {
    try {
        return instantiateSchemasOnClasspath(classpath)
    } catch (e: Exception) {
        throw SchemaCollectionException(e.message ?: e.toString(), e)
    }
}

private fun instantiateSchemasOnClasspath(classpath: Iterable<File>): List<SchemaInput> {
    val classLoader = URLClassLoader(
        classpath.map { it.toURI().toURL() }.toTypedArray(),
        EntSchema::class.java.classLoader,
    )
    val schemas = mutableListOf<SchemaInput>()
    val loadFailures = mutableListOf<String>()
    val schemaFailures = mutableListOf<String>()
    for (file in classpath) {
        when {
            file.isDirectory -> scanDirectory(file, file, classLoader, schemas, loadFailures, schemaFailures)
            file.isFile && file.extension == "jar" -> scanJar(file, classLoader, schemas, loadFailures, schemaFailures)
        }
    }
    // Concrete EntSchema subclasses that couldn't be instantiated are always
    // fatal — silently dropping them would remove entities from codegen output.
    if (schemaFailures.isNotEmpty()) {
        val detail = schemaFailures.joinToString("\n  - ", prefix = "\n  - ")
        error("Found EntSchema classes that could not be loaded:$detail")
    }
    // Generic class-loading failures are only reported when no schemas were
    // found at all — they may include the user's schemas behind a missing dep.
    if (schemas.isEmpty() && loadFailures.isNotEmpty()) {
        val detail = loadFailures.joinToString("\n  - ", prefix = "\n  - ")
        error(
            "No EntSchema classes found. The following classes failed to load " +
                "(missing dependency?) and may include your schemas:$detail",
        )
    }
    // Sort by schema name so output is deterministic regardless of
    // classpath scan order (directory walk, JAR entry order).
    return schemas.sortedBy { it.name }
}

private fun scanDirectory(
    root: File,
    dir: File,
    classLoader: ClassLoader,
    out: MutableList<SchemaInput>,
    loadFailures: MutableList<String>,
    schemaFailures: MutableList<String>,
) {
    dir.listFiles()?.forEach { file ->
        if (file.isDirectory) {
            scanDirectory(root, file, classLoader, out, loadFailures, schemaFailures)
        } else if (file.extension == "class") {
            val className = file.relativeTo(root).path
                .removeSuffix(".class")
                .replace(File.separatorChar, '.')
            tryLoadSchema(classLoader, className, loadFailures, schemaFailures)?.let { out.add(it) }
        }
    }
}

private fun scanJar(
    jar: File,
    classLoader: ClassLoader,
    out: MutableList<SchemaInput>,
    loadFailures: MutableList<String>,
    schemaFailures: MutableList<String>,
) {
    JarFile(jar).use { jf ->
        for (entry in jf.entries()) {
            if (entry.isDirectory) continue
            val name = entry.name
            if (!name.endsWith(".class")) continue
            if ("META-INF/" in name) continue
            val className = name.removeSuffix(".class").replace('/', '.')
            tryLoadSchema(classLoader, className, loadFailures, schemaFailures)?.let { out.add(it) }
        }
    }
}

private fun tryLoadSchema(
    classLoader: ClassLoader,
    className: String,
    loadFailures: MutableList<String>,
    schemaFailures: MutableList<String>,
): SchemaInput? {
    val clazz = try {
        classLoader.loadClass(className)
    } catch (_: ClassNotFoundException) {
        return null
    } catch (e: LinkageError) {
        loadFailures.add("$className: ${e.message}")
        return null
    }
    if (!EntSchema::class.java.isAssignableFrom(clazz)) return null
    // Skip abstract base classes — they can't be instantiated and are intentionally not schemas
    if (java.lang.reflect.Modifier.isAbstract(clazz.modifiers)) return null
    // Skip anonymous, local, synthetic, and non-static inner classes —
    // only named top-level or static-nested classes are schemas
    if (clazz.isAnonymousClass || clazz.isLocalClass || clazz.isSynthetic) return null
    if (clazz.isMemberClass && !java.lang.reflect.Modifier.isStatic(clazz.modifiers)) return null
    if (clazz.simpleName.isNullOrEmpty()) return null
    // Concrete EntSchema subclass failures are always fatal — silently
    // dropping a schema would remove entities from codegen output.
    if (clazz.kotlin.objectInstance != null) {
        schemaFailures.add("${clazz.simpleName}: object singleton (EntSchema must be a class, not an object)")
        return null
    }
    val instance = try {
        clazz.kotlin.createInstance() as? EntSchema ?: return null
    } catch (e: IllegalArgumentException) {
        // createInstance() throws IllegalArgumentException when there is no
        // callable no-arg or all-defaults constructor.
        schemaFailures.add("${clazz.simpleName}: no no-arg or all-defaults constructor")
        return null
    } catch (e: Exception) {
        schemaFailures.add("${clazz.simpleName}: construction failed: ${e.cause?.message ?: e.message}")
        return null
    }
    return SchemaInput(instance)
}

/**
 * Builds [EntitySchema] objects directly from [SchemaInput] definitions,
 * using the same logic as the codegen emitter but producing runtime
 * objects instead of KotlinPoet code.
 *
 * This is used by the Flyway migration workflow so it can compute
 * schema diffs without needing the compiled generated code.
 */
fun buildEntitySchemas(inputs: List<SchemaInput>): List<EntitySchema> {
    ensureFinalized(inputs)
    val schemaNames = inputs.associate { it.schema to it.name }
    return inputs.map { input ->
        buildEntitySchema(input.name, input.schema, schemaNames)
    }
}

internal fun buildEntitySchema(
    name: String,
    schema: EntSchema,
    schemaNames: Map<EntSchema, String>,
): EntitySchema {
    val table = schema.tableName
    val columns = columnMetadataFor(schema, schemaNames)
    val schemaIndexes = schema.indexes()
    val idxColMap = indexableColumnMap(schema, schemaNames)

    return EntitySchema(
        tableName = table,
        idColumnName = "id",
        idStrategy = IdStrategy.valueOf(idStrategyName(schema)),
        columns = columns.map { col ->
            ColumnMetadata(
                name = col.name,
                fieldType = col.type,
                isNullable = col.nullable,
                isPrimaryKey = col.primaryKey,
                hasUniqueIndex = col.unique,
                foreignKey = col.references?.let { (t, c) -> ForeignKeyRef(t, c, col.onDelete, col.onUpdate, col.constraintName) },
                comment = col.comment,
                isSensitive = col.sensitive,
                defaultValue = col.default,
                storage = col.storage,
            )
        },
        edgeNameToEdgeMetadata = buildEdgeMap(schema, schemaNames),
        requiredOneConstraints = requiredOneConstraintsFor(schema),
        indexes = schemaIndexes.map { idx ->
            IndexMetadata(
                columnNames = idx.fields.map { idxColMap[it] ?: error("Index references field '$it' but no field with that name exists on the schema") },
                isUnique = idx.unique,
                name = idx.name,
                whereClause = idx.where,
                accessMethod = idx.using,
                operatorClasses = idx.opclasses,
                storageParameterNameToValue = idx.with,
            )
        },
        comment = schema.comment,
    )
}

private fun buildEdgeMap(
    schema: EntSchema,
    schemaNames: Map<EntSchema, String>,
): Map<String, EdgeMetadata> {
    val map = mutableMapOf<String, EdgeMetadata>()
    for (edge in schema.edges()) {
        val join = if (edge.kind is entkt.schema.EdgeKind.ManyToMany) {
            resolveM2MEdgeJoin(edge, schema, schemaNames)
        } else {
            resolveEdgeJoin(edge, schema)
        } ?: continue
        val existing = map.put(edge.name, buildEdgeMetadata(edge, join))
        if (existing != null) {
            error("Duplicate edge name '${edge.name}' — edge names must be unique per entity")
        }
    }
    return map
}

private fun buildEdgeMetadata(edge: Edge, join: EdgeJoin): EdgeMetadata {
    val junctionTable = join.junctionTable
    if (junctionTable == null) {
        return EdgeMetadata.Direct(
            targetTableName = edge.target.tableName,
            sourceColumnName = join.sourceColumn,
            targetColumnName = join.targetColumn,
            comment = edge.comment,
        )
    }
    return EdgeMetadata.Junction(
        targetTableName = edge.target.tableName,
        sourceColumnName = join.sourceColumn,
        targetColumnName = join.targetColumn,
        junctionTableName = junctionTable,
        junctionSourceColumnName = checkNotNull(join.junctionSourceColumn),
        junctionTargetColumnName = checkNotNull(join.junctionTargetColumn),
        comment = edge.comment,
    )
}
