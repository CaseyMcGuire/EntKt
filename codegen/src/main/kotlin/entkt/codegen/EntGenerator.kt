package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeAliasSpec
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.client.ClientGenerator
import entkt.codegen.client.EntClientConfigGenerator
import entkt.codegen.client.EntClientHooksGenerator
import entkt.codegen.client.EntClientInterceptorsGenerator
import entkt.codegen.client.EntClientPoliciesGenerator
import entkt.codegen.client.EntClientScopeGenerator
import entkt.codegen.client.EntTransactionClientGenerator
import entkt.codegen.client.HookClientScopeGenerator
import entkt.codegen.client.ReadClientGenerator
import entkt.codegen.client.ReadClientImplGenerator
import entkt.codegen.client.ReadRepoGenerator
import entkt.codegen.client.ReadRuntimeGenerator
import entkt.codegen.client.ReadSurfaceGenerator
import entkt.codegen.client.RepoGenerator
import entkt.codegen.entity.EntExplorerRegistryGenerator
import entkt.codegen.entity.EntityGenerator
import entkt.codegen.entity.ExplorerEntityGenerator
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.mutation.BeforeCreateStateGenerator
import entkt.codegen.mutation.BeforeSaveStateGenerator
import entkt.codegen.mutation.BeforeUpdateStateGenerator
import entkt.codegen.mutation.CreateCallbacksGenerator
import entkt.codegen.mutation.CreateDraftGenerator
import entkt.codegen.mutation.DeleteCallbacksGenerator
import entkt.codegen.mutation.DeleteRuleInputGenerator
import entkt.codegen.mutation.EdgeChangesViewGenerator
import entkt.codegen.mutation.PendingEdgeOpsGenerator
import entkt.codegen.mutation.PolicyScopeGenerator
import entkt.codegen.mutation.PrivacyScopeGenerator
import entkt.codegen.mutation.UpdateCallbacksGenerator
import entkt.codegen.mutation.UpdateDraftGenerator
import entkt.codegen.mutation.UpdatePatchGenerator
import entkt.codegen.mutation.UpdateRuleInputGenerator
import entkt.codegen.mutation.ValidationGenerator
import entkt.codegen.mutation.WriteCandidateGenerator
import entkt.codegen.query.EdgeDescriptorGenerator
import entkt.codegen.query.EntityDescriptorGenerator
import entkt.codegen.query.IndexHelperGenerator
import entkt.codegen.query.QueryGenerator
import entkt.codegen.query.QueryScopeGenerator
import entkt.codegen.query.QuerySurface
import entkt.codegen.validation.NoKotlinTypeAsSchemaClassNameRule
import entkt.codegen.validation.SchemaValidator
import entkt.schema.EntSchema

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
    private val explorerEntityGenerator = ExplorerEntityGenerator(packageName, viewer)
    private val entExplorerRegistryGenerator = EntExplorerRegistryGenerator(packageName, viewer)
    private val beforeSaveStateGenerator = BeforeSaveStateGenerator(packageName)
    private val beforeCreateStateGenerator = BeforeCreateStateGenerator(packageName, viewer)
    private val beforeUpdateStateGenerator = BeforeUpdateStateGenerator(packageName, viewer)
    private val createDraftGenerator = CreateDraftGenerator(packageName)
    private val createCallbacksGenerator = CreateCallbacksGenerator(packageName, viewer)
    private val deleteCallbacksGenerator = DeleteCallbacksGenerator(packageName)
    private val updateDraftGenerator = UpdateDraftGenerator(packageName)
    private val updateCallbacksGenerator = UpdateCallbacksGenerator(packageName, viewer)
    private val entityDescriptorGenerator = EntityDescriptorGenerator(packageName)
    private val edgeDescriptorGenerator = EdgeDescriptorGenerator(packageName)
    private val queryGenerator = QueryGenerator(packageName, viewer)
    private val readQueryGenerator = QueryGenerator(packageName, viewer, QuerySurface.ReadOnly)
    private val queryScopeGenerator = QueryScopeGenerator(packageName)
    private val repoGenerator = RepoGenerator(packageName, viewer)
    private val readSurfaceGenerator = ReadSurfaceGenerator(packageName, viewer)
    private val readRepoGenerator = ReadRepoGenerator(packageName, viewer)
    private val indexHelperGenerator = IndexHelperGenerator(packageName, viewer)
    private val readIndexHelperGenerator = IndexHelperGenerator(packageName, viewer, QuerySurface.ReadOnly)
    private val writeCandidateGenerator = WriteCandidateGenerator(packageName)
    private val updatePatchGenerator = UpdatePatchGenerator(packageName)
    private val pendingEdgeOpsGenerator = PendingEdgeOpsGenerator(packageName)
    private val edgeChangesViewGenerator = EdgeChangesViewGenerator(packageName)
    private val privacyScopeGenerator = PrivacyScopeGenerator(packageName, viewer)
    private val policyScopeGenerator = PolicyScopeGenerator(packageName, viewer)
    private val validationGenerator = ValidationGenerator(packageName)
    private val updateRuleInputGenerator = UpdateRuleInputGenerator(packageName)
    private val deleteRuleInputGenerator = DeleteRuleInputGenerator(packageName)
    private val readRuntimeGenerator = ReadRuntimeGenerator(packageName, viewer)
    private val readClientGenerator = ReadClientGenerator(packageName)
    private val readClientImplGenerator = ReadClientImplGenerator(packageName, viewer)
    private val entClientHooksGenerator = EntClientHooksGenerator(packageName)
    private val entClientPoliciesGenerator = EntClientPoliciesGenerator(packageName, viewer)
    private val entClientInterceptorsGenerator = EntClientInterceptorsGenerator(packageName, viewer)
    private val entClientConfigGenerator = EntClientConfigGenerator(packageName)
    private val entClientScopeGenerator = EntClientScopeGenerator(packageName)
    private val hookClientScopeGenerator = HookClientScopeGenerator(packageName)
    private val entTransactionClientGenerator = EntTransactionClientGenerator(packageName)
    private val clientGenerator = ClientGenerator(packageName, viewer)

    fun generateFileSpecs(schemas: List<EntSchema>): List<FileSpec> {
        SchemaValidator.validateOrThrow(schemas)
        val entitySpecs = schemas.map { schema -> EntityGenerationSpec.from(schema) }
        val entityFileSpecs = entitySpecs.flatMap { entitySpec -> generateEntityFileSpecs(entitySpec) }
        val fileSpecs = entityFileSpecs + generateClientFileSpecs(entitySpecs) + generateExplorerFileSpecs(entitySpecs)

        // A schema name can collide with a name generated for another schema, which only the
        // generated files show.
        requireUniqueFileNames(fileSpecs)
        requireUniqueTopLevelTypeNames(fileSpecs)
        return fileSpecs
    }

    private fun generateEntityFileSpecs(entitySpec: EntityGenerationSpec): List<FileSpec> {
        return buildList {
            add(entityGenerator.generateFileSpec(entitySpec))
            add(beforeSaveStateGenerator.generateFileSpec(entitySpec))
            add(beforeCreateStateGenerator.generateFileSpec(entitySpec))
            add(beforeUpdateStateGenerator.generateFileSpec(entitySpec))
            add(createDraftGenerator.generateFileSpec(entitySpec))
            add(createCallbacksGenerator.generateFileSpec(entitySpec))
            add(deleteCallbacksGenerator.generateFileSpec(entitySpec))
            add(updateDraftGenerator.generateFileSpec(entitySpec))
            add(updateCallbacksGenerator.generateFileSpec(entitySpec))
            add(entityDescriptorGenerator.generateFileSpec(entitySpec))
            addAll(edgeDescriptorGenerator.generateFileSpecs(entitySpec))
            add(queryGenerator.generateFileSpec(entitySpec))
            add(readQueryGenerator.generateFileSpec(entitySpec))
            add(queryScopeGenerator.generateFileSpec(entitySpec))
            add(repoGenerator.generateFileSpec(entitySpec))
            add(readSurfaceGenerator.generateFileSpec(entitySpec))
            add(readRepoGenerator.generateFileSpec(entitySpec))
            // A schema with no eligible index gets no index-helper files.
            indexHelperGenerator.generateFileSpec(entitySpec)?.let { add(it) }
            readIndexHelperGenerator.generateFileSpec(entitySpec)?.let { add(it) }
            add(writeCandidateGenerator.generateFileSpec(entitySpec))
            add(updatePatchGenerator.generateFileSpec(entitySpec))
            add(pendingEdgeOpsGenerator.generateFileSpec(entitySpec))
            add(edgeChangesViewGenerator.generateFileSpec(entitySpec))
            add(privacyScopeGenerator.generateFileSpec(entitySpec))
            add(policyScopeGenerator.generateFileSpec(entitySpec))
            add(validationGenerator.generateFileSpec(entitySpec))
            add(updateRuleInputGenerator.generateFileSpec(entitySpec))
            add(deleteRuleInputGenerator.generateFileSpec(entitySpec))
        }
    }

    private fun generateClientFileSpecs(entitySpecs: List<EntityGenerationSpec>): List<FileSpec> {
        // EntClient hands its repositories to ReadOnlyEntClientImpl by position, so the five files that list
        // the entities in dependency order are all given this one list.
        val entitySpecsInDependencyOrder = EntityGenerationSpec.sortByDependencies(entitySpecs)

        return listOf(
            readRuntimeGenerator.generateFileSpec(entitySpecsInDependencyOrder),
            readClientGenerator.generateFileSpec(entitySpecsInDependencyOrder),
            readClientImplGenerator.generateFileSpec(entitySpecsInDependencyOrder),
            entClientHooksGenerator.generateFileSpec(entitySpecs),
            entClientPoliciesGenerator.generateFileSpec(entitySpecs),
            entClientInterceptorsGenerator.generateFileSpec(entitySpecs),
            entClientConfigGenerator.generateFileSpec(),
            entClientScopeGenerator.generateFileSpec(entitySpecsInDependencyOrder),
            hookClientScopeGenerator.generateFileSpec(),
            entTransactionClientGenerator.generateFileSpec(),
            clientGenerator.generateFileSpec(entitySpecsInDependencyOrder),
        )
    }

    private fun generateExplorerFileSpecs(entitySpecs: List<EntityGenerationSpec>): List<FileSpec> {
        if (!generateEntExplorer) {
            return emptyList()
        }
        val explorerEntityFileSpecs = entitySpecs.map { entitySpec ->
            explorerEntityGenerator.generateFileSpec(entitySpec)
        }

        return explorerEntityFileSpecs + entExplorerRegistryGenerator.generateFileSpec(entitySpecs)
    }

    /**
     * Resolve the configured `viewerType`. Code generation needs only the name: the
     * type is compiled with the generated sources, not loaded from the schema classpath.
     *
     * The simple name must not be one of [NoKotlinTypeAsSchemaClassNameRule.SHADOWABLE_KOTLIN_NAMES]. Generated files
     * import the viewer type, and that import would shadow the Kotlin declaration
     * wherever an emitter writes it as raw text.
     */
    private fun parseViewerType(viewerType: String): ClassName {
        val segments = viewerType.split('.')
        val hasPackage = segments.size >= 2
        val wellFormed = hasPackage && segments.all { segment -> isIdentifier(segment) }
        require(wellFormed) {
            "viewerType must be the fully qualified name of a top-level, non-generic class or interface, " +
                "such as \"com.example.auth.AppViewer\", but was \"$viewerType\""
        }
        val viewerPackageName = segments.dropLast(1).joinToString(".")
        val simpleName = segments.last()
        require(simpleName !in NoKotlinTypeAsSchemaClassNameRule.SHADOWABLE_KOTLIN_NAMES) {
            "viewerType \"$viewerType\" is named after the Kotlin declaration '$simpleName'. Generated " +
                "sources import the viewer type, and that import would shadow the Kotlin declaration " +
                "and make the generated code uncompilable. Rename the viewer type."
        }
        return ClassName(viewerPackageName, simpleName)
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

    /** Two files with one name would overwrite each other when they are written. */
    private fun requireUniqueFileNames(fileSpecs: List<FileSpec>) {
        val fileCollisions = fileSpecs
            .groupBy { it.packageName to it.name }
            .filterValues { it.size > 1 }
        if (fileCollisions.isNotEmpty()) {
            error(
                "Generated file collisions detected:\n" +
                    fileCollisions.keys.joinToString("\n") { (_, name) ->
                        "  - more than one artifact generates '$name.kt' — a schema name " +
                            "collides with a derived artifact name (<Schema>Descriptor/" +
                            "<Schema><Edge>EdgeDescriptor/CreateDraft/CreateCallbacks/DeleteCallbacks/UpdateDraft/" +
                            "UpdateCallbacks/Query/ReadQuery/QueryScope/Repo/ReadSurface/ReadRepo/" +
                            "WriteCandidate/UpdatePatch/PendingEdgeOps/EdgeChangesView/PrivacyScope/PolicyScope/" +
                            "Validation/UpdateRuleInput/" +
                            "DeleteRuleInput/Indexes/ReadIndexes/Hooks) or a " +
                            "generated client-support file"
                    },
            )
        }
    }

    /** A file can declare a type that is not named after it, such as `PostValidationScope` in `PostValidation.kt`. */
    private fun requireUniqueTopLevelTypeNames(fileSpecs: List<FileSpec>) {
        val topLevelTypes = fileSpecs.flatMap { fileSpec ->
            fileSpec.members.mapNotNull { member ->
                when (member) {
                    is TypeSpec -> member.name?.let { Triple(it, fileSpec.name, "type") }
                    is TypeAliasSpec -> Triple(member.name, fileSpec.name, "typealias")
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
    }
}
