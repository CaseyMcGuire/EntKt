package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeAliasSpec
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.client.ClientGenerator
import entkt.codegen.client.ReadClientGenerator
import entkt.codegen.client.ReadRuntimeGenerator
import entkt.codegen.client.RepoGenerator
import entkt.codegen.entity.EntityGenerator
import entkt.codegen.entity.PrivacyGenerator
import entkt.codegen.entity.EntExplorerGenerator
import entkt.codegen.manifest.formatMemberCollisionDiagnostic
import entkt.codegen.manifest.runMemberCollisionCheck
import entkt.codegen.mutation.CreateGenerator
import entkt.codegen.mutation.CreateConverterGenerator
import entkt.codegen.mutation.DeleteConverterGenerator
import entkt.codegen.mutation.LifecycleRuleInputGenerator
import entkt.codegen.mutation.MutationGenerator
import entkt.codegen.mutation.UpdateGenerator
import entkt.codegen.mutation.ValidationGenerator
import entkt.codegen.query.EntityDescriptorGenerator
import entkt.codegen.query.IndexHelperGenerator
import entkt.codegen.query.QueryGenerator
import entkt.codegen.query.QueryScopeGenerator
import entkt.codegen.query.QuerySurface
import entkt.schema.EntSchema
import java.nio.file.Path

/**
 * One schema handed to codegen.
 *
 * [name] is derived from the concrete schema class and cannot be
 * overridden by the caller: the class name is the single authority for
 * entity and entity-prefixed generated type names (`User`, `UserQuery`,
 * `UserRepo`, …). A second caller-supplied name could disagree with the
 * class and silently produce artifacts that no schema declares.
 *
 * The generated *client* property comes from [EntSchema.clientName], and
 * storage identity from `tableName` — three independent names, none
 * derived from the others.
 *
 * See `docs/02-schema.md#names`.
 */
data class SchemaInput(
    val schema: EntSchema,
) {
    val name: String = schema::class.simpleName
        ?: error(
            "Anonymous schema classes cannot be generated: an entity name comes from the " +
                "concrete schema class, and an anonymous object has none. Declare the schema " +
                "as a named class.",
        )

    /** The generated client/configuration property name for this schema. */
    val clientName: String get() = schema.clientName
}

/**
 * Resolve the configured `viewerType`. Code generation needs only the name: the
 * type is compiled with the generated sources, not loaded from the schema classpath.
 *
 * The simple name must not be one of [SchemaValidator.SHADOWABLE_KOTLIN_NAMES]. Generated files
 * import the viewer type, and that import would shadow the Kotlin declaration
 * wherever an emitter writes it as raw text.
 */
internal fun parseViewerType(viewerType: String): ClassName {
    val segments = viewerType.split('.')
    val hasPackage = segments.size >= 2
    val wellFormed = hasPackage && segments.all { segment -> isIdentifier(segment) }
    require(wellFormed) {
        "viewerType must be the fully qualified name of a top-level, non-generic class or interface, " +
            "such as \"com.example.auth.AppViewer\", but was \"$viewerType\""
    }
    val packageName = segments.dropLast(1).joinToString(".")
    val simpleName = segments.last()
    require(simpleName !in SchemaValidator.SHADOWABLE_KOTLIN_NAMES) {
        "viewerType \"$viewerType\" is named after the Kotlin declaration '$simpleName'. Generated " +
            "sources import the viewer type, and that import would shadow the Kotlin declaration " +
            "and make the generated code uncompilable. Rename the viewer type."
    }
    return ClassName(packageName, simpleName)
}

private fun isIdentifier(segment: String): Boolean {
    if (segment.isEmpty()) {
        return false
    }
    if (!Character.isJavaIdentifierStart(segment[0])) {
        return false
    }
    return segment.all { character -> Character.isJavaIdentifierPart(character) }
}

class EntGenerator(
    private val packageName: String,
    /**
     * Fully qualified name of the application's viewer type: a public,
     * top-level, non-generic class or interface. Generated code binds the
     * runtime's viewer type parameter to it, so terminals take
     * `ViewerContext<ThatType>`. Only the name is used here; the type is
     * compiled with the generated sources. See [parseViewerType] for the names
     * that are rejected.
     */
    viewerType: String,
    /**
     * Which JSON mapper generated metadata targets — an id from
     * `entkt.runtime.driver.JsonMapperIds` (or a third-party codec id).
     * Kotlinx (the default) emits statically-resolved serializer
     * expressions, preserving the fail-at-compile-time contract; any other
     * id emits mapper-neutral metadata (kotlinClass/kotlinType/kotlinTypeName) only, and the
     * driver's configured codec must advertise the same id at register().
     */
    private val jsonMapper: String = entkt.runtime.driver.JsonMapperIds.KOTLINX,
    /**
     * Emit the Ent Explorer adapters (one `<Name>ExplorerEntity` per entity)
     * and `GeneratedEntExplorerRegistry`. Off by default: no explorer files,
     * and no `io.entkt:ent-explorer-core` dependency is needed.
     */
    private val generateEntExplorer: Boolean = false,
) {
    private val viewer = parseViewerType(viewerType)
    private val entityGenerator = EntityGenerator(packageName, jsonMapper)
    private val entExplorerGenerator = EntExplorerGenerator(packageName, viewer)
    private val mutationGenerator = MutationGenerator(packageName, viewer)
    private val createGenerator = CreateGenerator(packageName)
    private val createConverterGenerator = CreateConverterGenerator(packageName, viewer)
    private val deleteConverterGenerator = DeleteConverterGenerator(packageName)
    private val updateGenerator = UpdateGenerator(packageName, viewer)
    private val entityDescriptorGenerator = EntityDescriptorGenerator(packageName)
    private val queryGenerator = QueryGenerator(packageName, viewer)
    private val readQueryGenerator = QueryGenerator(packageName, viewer, QuerySurface.ReadOnly)
    private val queryScopeGenerator = QueryScopeGenerator(packageName)
    private val repoGenerator = RepoGenerator(packageName, viewer)
    private val indexHelperGenerator = IndexHelperGenerator(packageName, viewer)
    private val readIndexHelperGenerator = IndexHelperGenerator(packageName, viewer, QuerySurface.ReadOnly)
    private val privacyGenerator = PrivacyGenerator(packageName, viewer)
    private val validationGenerator = ValidationGenerator(packageName)
    private val lifecycleRuleInputGenerator = LifecycleRuleInputGenerator(packageName)
    private val readRuntimeGenerator = ReadRuntimeGenerator(packageName, viewer)
    private val readClientGenerator = ReadClientGenerator(packageName, viewer)
    private val clientGenerator = ClientGenerator(packageName, viewer)

    fun generate(schemas: List<SchemaInput>): List<FileSpec> {
        ensureFinalized(schemas)
        val schemaNames: Map<EntSchema, String> = schemas.associate { it.schema to it.name }

        // These client capability types are declared inside EntClient.kt
        // rather than in same-named FileSpecs, so the file-collision check
        // below cannot detect schemas that would emit the same top-level
        // Kotlin types.
        val reservedClientType = schemas.firstOrNull {
            it.name == "EntTransactionClient" || it.name == "EntClientScope"
        }?.name
        if (reservedClientType != null) {
            error(
                "Schema name '$reservedClientType' collides with a reserved generated " +
                    "client capability type",
            )
        }

        // generated-member collision checks: reject schemas that would emit duplicate Kotlin
        // member names on the same generated artifact. Runs here
        // (not only via SchemaInspector.validate) so direct callers
        // of EntGenerator.generate(...) can't bypass the check.
        // `strict = true` lets manifest-build failures propagate —
        // the hard validation path must not silently skip the
        // collision check for a schema with a broken manifest.
        // Throws with every detected collision joined, so callers
        // see all problems in one error message rather than
        // resolving them one at a time.
        val collisions = runMemberCollisionCheck(schemas, schemaNames, strict = true)
        if (collisions.isNotEmpty()) {
            error(
                "Generated member-name collisions detected:\n" +
                    collisions.joinToString("\n") { "  - " + formatMemberCollisionDiagnostic(it) },
            )
        }

        // Shared with [SchemaInspector.validate] via
        // [findClientNameErrors] so the inspector cannot report a schema
        // as valid that generation then rejects.
        val clientNameErrors = SchemaValidator.findClientNameErrors(schemas)
        if (clientNameErrors.isNotEmpty()) {
            error(
                "Generated client property errors detected:\n" +
                    clientNameErrors.joinToString("\n") { "  - $it" },
            )
        }

        // Shared with [SchemaInspector.validate] via
        // [findShadowedKotlinTypeNameErrors], same contract as above.
        val shadowedNameErrors = SchemaValidator.findShadowedKotlinTypeNameErrors(schemas)
        if (shadowedNameErrors.isNotEmpty()) {
            error(
                "Schema name errors detected:\n" +
                    shadowedNameErrors.joinToString("\n") { "  - $it" },
            )
        }
        val perSchema = schemas.flatMap { input ->
            val name = input.name
            val schema = input.schema
            buildList {
                add(entityGenerator.generate(name, schema, schemaNames))
                addAll(mutationGenerator.generate(name, schema, schemaNames))
                add(createGenerator.generate(name, schema, schemaNames))
                add(createConverterGenerator.generate(name, schema, schemaNames))
                add(deleteConverterGenerator.generate(name, schema, schemaNames))
                add(updateGenerator.generate(name, schema, schemaNames))
                addAll(entityDescriptorGenerator.generate(name, schema, schemaNames))
                add(queryGenerator.generate(name, schema, schemaNames))
                add(readQueryGenerator.generate(name, schema, schemaNames))
                add(queryScopeGenerator.generate(name, schema, schemaNames))
                add(repoGenerator.generate(name, schema, schemaNames))
                // Index helpers: only emitted when the schema has at least
                // one eligible index, so schemas without helpers don't get
                // an empty `${name}Indexes` file.
                indexHelperGenerator.generate(name, schema, schemaNames)?.let { add(it) }
                readIndexHelperGenerator.generate(name, schema, schemaNames)?.let { add(it) }
                add(privacyGenerator.generate(name, schema, schemaNames))
                add(validationGenerator.generate(name, schema, schemaNames))
                addAll(lifecycleRuleInputGenerator.generate(name))
            }
        }
        val entExplorerFiles = if (generateEntExplorer) {
            entExplorerGenerator.generate(schemas, schemaNames)
        } else {
            emptyList()
        }
        val files = perSchema +
            readRuntimeGenerator.generate(schemas) +
            readClientGenerator.generate(schemas, schemaNames) +
            clientGenerator.generate(schemas) +
            entExplorerFiles

        // Two same-named FileSpecs would silently overwrite each other in
        // writeTo(): raw-name uniqueness doesn't stop a schema name from
        // colliding with another schema's derived artifact (a schema named
        // `UserCreateDraft` vs schema `User`'s generated create draft). Check
        // the actual output set so any future generator is covered too.
        val fileCollisions = files
            .groupBy { it.packageName to it.name }
            .filterValues { it.size > 1 }
        if (fileCollisions.isNotEmpty()) {
            error(
                "Generated file collisions detected:\n" +
                    fileCollisions.keys.joinToString("\n") { (_, name) ->
                        "  - more than one artifact generates '$name.kt' — a schema name " +
                            "collides with a derived artifact name (<Schema>Descriptor/" +
                            "<Schema><Edge>EdgeDescriptor/CreateDraft/CreateConverter/DeleteConverter/UpdateDraft/Query/ReadQuery/QueryScope/Repo/" +
                            "Privacy/Validation/UpdateRuleInput/" +
                            "DeleteRuleInput/Indexes/ReadIndexes/Hooks) or a " +
                            "generated client-support file"
                    },
            )
        }

        // Different files can still emit classifiers with the same package
        // name. For example, schema `Post` emits the top-level class
        // `PostWriteCandidate`, which would collide with an entity whose
        // schema name is itself `PostWriteCandidate`. File-name checks
        // cannot see declarations inside PostPrivacy.kt, so inspect the actual
        // generated top-level types and aliases before returning them.
        val topLevelTypes = files.flatMap { file ->
            file.members.mapNotNull { member ->
                when (member) {
                    is TypeSpec -> member.name?.let { Triple(it, file.name, "type") }
                    is TypeAliasSpec -> Triple(member.name, file.name, "typealias")
                    else -> null
                }
            }
        }
        val topLevelTypeCollisions = topLevelTypes
            .groupBy { it.first }
            .filterValues { it.size > 1 }
        if (topLevelTypeCollisions.isNotEmpty()) {
            error(
                "Generated top-level type collisions detected:\n" +
                    topLevelTypeCollisions.entries.joinToString("\n") { (name, declarations) ->
                        "  - '$name' is generated by " + declarations.joinToString { (_, file, kind) ->
                            "$kind in $file.kt"
                        }
                    },
            )
        }
        return files
    }

    fun writeTo(outputDir: Path, schemas: List<SchemaInput>) {
        generate(schemas).forEach { fileSpec ->
            fileSpec.writeTo(outputDir)
        }
    }
}
