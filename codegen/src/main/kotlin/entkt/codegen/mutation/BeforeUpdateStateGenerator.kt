package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.codegen.GeneratedClassNames
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.viewerContextType
import entkt.codegen.mutation.HookStateFileSpecBuilder.StateProperty

/**
 * Generates `${Entity}BeforeUpdateState`, the state before-update hooks receive: the mutable fields, with
 * the client, the viewer context, the loaded entity and the pending edge operations.
 */
internal class BeforeUpdateStateGenerator(
    private val packageName: String,
    viewer: ClassName,
) {
    companion object {
        private val BEFORE_UPDATE_HOOK_STATE = ClassName("entkt.runtime.mutation", "BeforeUpdateHookState")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)
    private val fileSpecBuilder = HookStateFileSpecBuilder(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)

        return fileSpecBuilder.buildFileSpec(
            stateClass = classNames.beforeUpdateState(entityName),
            marker = BEFORE_UPDATE_HOOK_STATE.parameterizedBy(entityClass),
            context = listOf(
                StateProperty("client", classNames.entClientScope),
                StateProperty("viewerContext", viewerContext),
                StateProperty("before", entityClass),
                StateProperty("pendingEdges", classNames.pendingEdgeOps(entityName)),
            ),
            fields = entitySpec.nonForeignKeyFields.filterNot { it.immutable },
            edgeForeignKeys = entitySpec.edgeForeignKeys.filterNot { it.immutable },
        )
    }
}
