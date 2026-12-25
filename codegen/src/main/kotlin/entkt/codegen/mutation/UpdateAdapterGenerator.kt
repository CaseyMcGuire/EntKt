package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.asClassName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.LinkTableEdge
import entkt.codegen.metadata.viewerContextType
import entkt.schema.Field

/**
 * Generates `${Entity}UpdateAdapter`, the schema-specific operations the runtime calls during an
 * update: converting the draft into hook states, preparing the write, and writing relationship changes.
 */
internal class UpdateAdapterGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val COMPUTE_EDGE_CHANGES = MemberName("entkt.runtime.mutation", "computeEdgeChanges")
        private val PREDICATE = ClassName("entkt.query", "Predicate")
        private val OP_CLASS = ClassName("entkt.query", "Op")
        private val UPDATE_MUTATION_ADAPTER =
            ClassName("entkt.runtime.mutation.execution", "UpdateMutationAdapter")
        private val UPDATE_MUTATION_HOOK_STATE_CONVERTER =
            ClassName("entkt.runtime.mutation.execution", "UpdateMutationHookStateConverter")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val draftClass = classNames.updateDraft(entityName)
        val allFields = entitySpec.nonForeignKeyFields
        val mutableFields = allFields.filter { !it.immutable }
        // Immutable FKs are create-only — the hook-facing view and the patch
        // must not expose a write path for them. `allEdgeForeignKeys` is used
        // only for candidate construction (which carries the unchanged value
        // from the loaded entity).
        val allEdgeForeignKeys = entitySpec.edgeForeignKeys
        val edgeForeignKeys = allEdgeForeignKeys.filter { !it.immutable }

        val entityClass = classNames.entity(entityName)
        val adapterClass = classNames.updateAdapter(entityName)
        val beforeSaveStateClass = classNames.beforeSaveState(entityName)
        val beforeUpdateStateClass = classNames.beforeUpdateState(entityName)
        val ruleInputClass = classNames.updateRuleInput(entityName)
        val clientScopeClass = classNames.entClientScope

        val linkTableEdges = entitySpec.linkTableEdges
        val saveFunctions = UpdateSaveEmitter(
            packageName = packageName,
            entityName = entityName,
            allFields = allFields,
            edgeForeignKeys = edgeForeignKeys,
            allEdgeForeignKeys = allEdgeForeignKeys,
            linkTableEdges = linkTableEdges,
        ).build()

        val pendingEdgeOpsClass = classNames.pendingEdgeOps(entityName)
        val adapterType = classType(adapterClass.simpleName) {
            addModifiers(KModifier.INTERNAL)
            addSuperinterface(
                UPDATE_MUTATION_ADAPTER.parameterizedBy(
                    draftClass,
                    entityClass,
                    pendingEdgeOpsClass,
                    beforeUpdateStateClass,
                    ruleInputClass,
                ),
            )
            primaryConstructor {
                parameter("driver", DRIVER)
                parameter("client", clientScopeClass)
            }
            property("driver", DRIVER) {
                addModifiers(KModifier.PRIVATE)
                initializer("driver")
            }
            property("client", clientScopeClass) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            }
            addSuperinterface(
                UPDATE_MUTATION_HOOK_STATE_CONVERTER.parameterizedBy(
                    viewer,
                    draftClass,
                    entityClass,
                    pendingEdgeOpsClass,
                    beforeSaveStateClass,
                    beforeUpdateStateClass,
                ),
            )
            function("toBeforeSaveState", beforeSaveStateClass) {
                addModifiers(KModifier.OVERRIDE)
                parameter("draft", draftClass)
                statement("return draft._buildBeforeSaveState()")
            }
            addFunction(buildToBeforeUpdateStateFunction(entityName, mutableFields, edgeForeignKeys))
            addFunction(buildBuildEdgeChangesFunction(entityName, linkTableEdges))
            saveFunctions.forEach(::addFunction)
        }

        return kotlinFile(packageName, adapterClass.simpleName) {
            addAnnotation(entktInternalFileOptIn())
            addType(adapterType)
        }
    }

    private fun buildToBeforeUpdateStateFunction(
        entityName: String,
        mutableFields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
    ): FunSpec {
        val beforeUpdateStateClass = classNames.beforeUpdateState(entityName)
        return function("toBeforeUpdateState", beforeUpdateStateClass) {
            addModifiers(KModifier.OVERRIDE)
            parameter("viewerContext", viewerContext)
            parameter("before", classNames.entity(entityName))
            parameter("pendingEdges", classNames.pendingEdgeOps(entityName))
            parameter("beforeSaveState", classNames.beforeSaveState(entityName))
            addCode(codeBlock {
                add("return %T(\n", beforeUpdateStateClass)
                indent()
                add("client = client,\n")
                add("viewerContext = viewerContext,\n")
                add("before = before,\n")
                add("pendingEdges = pendingEdges,\n")
                mutableFields.forEach { field ->
                    add("%L = beforeSaveState.%L,\n", field.apiName, field.apiName)
                }
                edgeForeignKeys.forEach { foreignKey ->
                    add("%L = beforeSaveState.%L,\n", foreignKey.propertyName, foreignKey.propertyName)
                }
                unindent()
                add(")\n")
            })
        }
    }

    /**
     * Build `_buildEdgeChanges()`, the private method
     * that reads current junction rows for each link-table edge
     * with pending ops and computes the per-entity `${Schema}EdgeChangesView`
     * sidecar surfaced through update privacy and validation items.
     *
     * Per-edge logic:
     *  - When the edge has no pending ops, skip the junction read and
     *    emit an empty `EdgeChanges()` so the database round-trip is
     *    only paid for edges the caller actually touched.
     *  - When the edge has pending ops, read the junction table for
     *    rows whose source FK matches the owner id, deduplicate the
     *    target ids into a set, and delegate to
     *    [entkt.runtime.mutation.computeEdgeChanges] for the actual added /
     *    removed delta.
     *
     * For schemas with zero link-table M2M edges the function just
     * returns `${Schema}EdgeChangesView()` (no junction work).
     */
    private fun buildBuildEdgeChangesFunction(
        entityName: String,
        linkTableEdges: List<LinkTableEdge>,
    ): FunSpec {
        val edgeChangesViewClass = classNames.edgeChangesView(entityName)
        val pendingEdgeOpsClass = classNames.pendingEdgeOps(entityName)
        if (linkTableEdges.isEmpty()) {
            return function("_buildEdgeChanges", edgeChangesViewClass) {
                addModifiers(KModifier.PRIVATE)
                parameter("id", Any::class.asClassName())
                parameter("pendingEdges", pendingEdgeOpsClass)
                statement("return %T()", edgeChangesViewClass)
            }
        }

        val body = codeBlock {
            for (edge in linkTableEdges) {
                val prop = edge.mutatorPropertyName
                val currentVar = "_current_${prop}"
                val targetIdType = edge.targetIdTypeName
                // Read current junction state only when the edge has pending ops.
                // Junction-table query: predicate has no entity scope.
                // Predicate.Leaf<Any> renders the same structural data
                // (field/op/value) and erases at the driver boundary.
                add(
                    "val %L: Set<%T> = if (pendingEdges.%L.hasChanges) {\n" +
                        "  driver.query(%S, listOf(%T.Leaf<%T>(%S, %T.EQ, id)), emptyList(), null, null)\n" +
                        "    .map { it[%S] as %T }\n" +
                        "    .toSet()\n" +
                        "} else emptySet()\n",
                    currentVar, targetIdType, prop,
                    edge.junctionTable, PREDICATE, Any::class.asClassName(), edge.junctionSourceColumn, OP_CLASS,
                    edge.junctionTargetColumn, targetIdType,
                )
            }
            add("return %T(\n", edgeChangesViewClass)
            for (edge in linkTableEdges) {
                val prop = edge.mutatorPropertyName
                val currentVar = "_current_${prop}"
                add(
                    "  %L = %M(pendingEdges.%L, %L),\n",
                    prop, COMPUTE_EDGE_CHANGES, prop, currentVar,
                )
            }
            add(")\n")
        }
        return function("_buildEdgeChanges", edgeChangesViewClass) {
            addModifiers(KModifier.PRIVATE)
            parameter("id", Any::class.asClassName())
            parameter("pendingEdges", pendingEdgeOpsClass)
            addCode(body)
        }
    }
}
