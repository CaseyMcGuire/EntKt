package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.codegen.GeneratedClassNames
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.viewerContextType
import entkt.codegen.mutation.HookStateFileSpecBuilder.StateProperty

/**
 * Generates `${Entity}BeforeCreateState`, the state before-create hooks receive: every field, with the
 * client and the viewer context.
 */
internal class BeforeCreateStateGenerator(
    private val packageName: String,
    viewer: ClassName,
) {
    companion object {
        private val BEFORE_CREATE_HOOK_STATE = ClassName("entkt.runtime.mutation", "BeforeCreateHookState")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)
    private val fileSpecBuilder = HookStateFileSpecBuilder(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)

        return fileSpecBuilder.buildFileSpec(
            stateClass = classNames.beforeCreateState(entityName),
            marker = BEFORE_CREATE_HOOK_STATE.parameterizedBy(entityClass),
            context = listOf(
                StateProperty("client", classNames.entClientScope),
                StateProperty("viewerContext", viewerContext),
            ),
            fields = entitySpec.nonForeignKeyFields,
            edgeForeignKeys = entitySpec.edgeForeignKeys,
        )
    }
}
