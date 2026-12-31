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
   * `${Entity}PendingEdgeOps`, which update hooks read: one `PendingEdgeOps` property per
   * link-table edge, empty by default. It is an empty class for an entity without such an edge, so
   * that every hook state has a `pendingEdges`.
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
