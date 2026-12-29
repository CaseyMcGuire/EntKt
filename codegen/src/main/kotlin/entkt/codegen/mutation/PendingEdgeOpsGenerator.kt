package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.LinkTableEdge

/** Generates `${Entity}PendingEdgeOps`, the pending link-table edge changes that update hooks can read. */
internal class PendingEdgeOpsGenerator(
    private val packageName: String,
) {
    companion object {
        private val PENDING_EDGE_OPS = ClassName("entkt.runtime.mutation", "PendingEdgeOps")
        private val UPDATE_PENDING_EDGES = ClassName("entkt.runtime.mutation", "UpdatePendingEdges")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)
        val pendingEdgeOpsClass = classNames.pendingEdgeOps(entityName)
        val pendingEdgeOpsType = buildPendingEdgeOpsAggregator(
            pendingEdgeOpsClass,
            entityClass,
            entitySpec.linkTableEdges,
        )

        return kotlinFile(packageName, requireNotNull(pendingEdgeOpsType.name)) {
            // The pending edge class implements an interface that requires the opt-in.
            addAnnotation(entktInternalFileOptIn())
            addType(pendingEdgeOpsType)
        }
    }

    /**
     * Per-entity aggregator of pending link-table M2M edge ops surfaced
     * read-only to update hooks. One typed
     * `PendingEdgeOps<TargetIdType>` field per link-table edge,
     * defaulting to an empty instance so callers can construct the
     * aggregator with no overrides.
     *
     * For schemas with zero link-table M2M edges, the aggregator
     * is an empty class (`class ${Schema}PendingEdgeOps`) — `data class`
     * doesn't allow zero parameters, but the type still exists so the
     * before-update hook state can carry a non-null `pendingEdges` field
     * with a uniform shape across entities.
     */
    private fun buildPendingEdgeOpsAggregator(
        aggregatorClass: ClassName,
        entityClass: ClassName,
        linkTableEdges: List<LinkTableEdge>,
    ): TypeSpec {
        if (linkTableEdges.isEmpty()) {
            return classType(aggregatorClass) {
                addSuperinterface(UPDATE_PENDING_EDGES.parameterizedBy(entityClass))
                primaryConstructor {}
            }
        }
        return classType(aggregatorClass) {
            addModifiers(KModifier.DATA)
            addSuperinterface(UPDATE_PENDING_EDGES.parameterizedBy(entityClass))
            primaryConstructor {
                for (edge in linkTableEdges) {
                    parameter(
                        edge.mutatorPropertyName,
                        PENDING_EDGE_OPS.parameterizedBy(edge.targetIdTypeName),
                    ) { defaultValue("%T()", PENDING_EDGE_OPS) }
                }
            }
            for (edge in linkTableEdges) {
                property(
                    edge.mutatorPropertyName,
                    PENDING_EDGE_OPS.parameterizedBy(edge.targetIdTypeName),
                ) { initializer(edge.mutatorPropertyName) }
            }
        }
    }
}
