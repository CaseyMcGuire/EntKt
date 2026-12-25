package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.codegen.GeneratedClassNames
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `${Entity}BeforeSaveState`, the state before-save hooks receive: the mutable fields, with
 * nothing else.
 */
internal class BeforeSaveStateGenerator(
    private val packageName: String,
) {
    companion object {
        private val BEFORE_SAVE_HOOK_STATE = ClassName("entkt.runtime.mutation", "BeforeSaveHookState")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val fileSpecBuilder = HookStateFileSpecBuilder(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)

        return fileSpecBuilder.buildFileSpec(
            stateClass = classNames.beforeSaveState(entityName),
            marker = BEFORE_SAVE_HOOK_STATE.parameterizedBy(entityClass),
            context = emptyList(),
            fields = entitySpec.nonForeignKeyFields.filterNot { it.immutable },
            edgeForeignKeys = entitySpec.edgeForeignKeys.filterNot { it.immutable },
        )
    }
}
