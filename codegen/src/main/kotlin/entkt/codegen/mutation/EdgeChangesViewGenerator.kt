package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.LinkTableEdge

/** Generates `${Entity}EdgeChangesView`, the link-table edge changes of an update that its rules see. */
internal class EdgeChangesViewGenerator(
    private val packageName: String,
) {
    companion object {
        private val EDGE_CHANGES = ClassName("entkt.runtime.mutation", "EdgeChanges")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val edgeChangesViewClass = classNames.edgeChangesView(entitySpec.entityName)
        val edgeChangesViewType = buildEdgeChangesViewAggregator(edgeChangesViewClass, entitySpec.linkTableEdges)

        return kotlinFile(packageName, requireNotNull(edgeChangesViewType.name)) {
            addType(edgeChangesViewType)
        }
    }

    /**
     * Per-entity aggregator of computed `EdgeChanges<TargetIdType>`
     * surfaced on update privacy and validation items. Mirrors
     * `${Entity}PendingEdgeOps`'s shape but
     * carries the full `EdgeChanges` (caller intent + computed
     * `added`/`removed` deltas) per edge. Empty class for schemas with
     * zero link-table M2M edges so the item shape is uniform.
     */
    private fun buildEdgeChangesViewAggregator(
        aggregatorClass: ClassName,
        linkTableEdges: List<LinkTableEdge>,
    ): TypeSpec {
        if (linkTableEdges.isEmpty()) {
            return classType(aggregatorClass) { primaryConstructor {} }
        }
        return classType(aggregatorClass) {
            addModifiers(KModifier.DATA)
            primaryConstructor {
                for (edge in linkTableEdges) {
                    parameter(
                        edge.mutatorPropertyName,
                        EDGE_CHANGES.parameterizedBy(edge.targetIdTypeName),
                    ) { defaultValue("%T()", EDGE_CHANGES) }
                }
            }
            for (edge in linkTableEdges) {
                property(
                    edge.mutatorPropertyName,
                    EDGE_CHANGES.parameterizedBy(edge.targetIdTypeName),
                ) { initializer(edge.mutatorPropertyName) }
            }
        }
    }
}
