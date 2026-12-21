package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import entkt.codegen.GeneratedClassNames

internal val ENTITY_HOOKS = ClassName("entkt.runtime.hook", "EntityHooks")

/** The runtime hook registrations with one entity's hook state types bound. */
internal fun entityHooksType(classNames: GeneratedClassNames, entityName: String): TypeName =
    ENTITY_HOOKS.parameterizedBy(
        classNames.beforeSaveState(entityName),
        classNames.beforeCreateState(entityName),
        classNames.beforeUpdateState(entityName),
        classNames.entity(entityName),
    )
