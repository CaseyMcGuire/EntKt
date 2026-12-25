package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.codegen.metadata.viewerContextType

/** Generates the immutable, schema-typed states transformed by before hooks. */
internal class MutationGenerator(
    private val packageName: String,
    viewer: ClassName,
) {
    companion object {
        private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
        private val BEFORE_SAVE_HOOK_STATE =
            ClassName("entkt.runtime.mutation", "BeforeSaveHookState")
        private val BEFORE_CREATE_HOOK_STATE =
            ClassName("entkt.runtime.mutation", "BeforeCreateHookState")
        private val BEFORE_UPDATE_HOOK_STATE =
            ClassName("entkt.runtime.mutation", "BeforeUpdateHookState")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)
    fun generateFileSpecs(entitySpec: EntityGenerationSpec): List<FileSpec> {
        val entityName = entitySpec.entityName
        val fields = entitySpec.nonForeignKeyFields
        val edgeForeignKeys = entitySpec.edgeForeignKeys
        val mutableAssignments = buildList {
            fields.filterNot { it.immutable }.forEach { field ->
                add(
                    Assignment(
                        name = field.apiName,
                        valueType = field.resolvedTypeName().copy(nullable = field.nullable),
                        comment = field.comment,
                    ),
                )
            }
            edgeForeignKeys.filterNot { it.immutable }.forEach { foreignKey ->
                add(
                    Assignment(
                        name = foreignKey.propertyName,
                        valueType = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required),
                        comment = foreignKey.comment,
                    ),
                )
            }
        }
        val createAssignments = buildList {
            fields.forEach { field ->
                add(
                    Assignment(
                        name = field.apiName,
                        valueType = field.resolvedTypeName().copy(nullable = field.nullable),
                        comment = field.comment,
                    ),
                )
            }
            edgeForeignKeys.forEach { foreignKey ->
                add(
                    Assignment(
                        name = foreignKey.propertyName,
                        valueType = foreignKey.idType.toTypeName().copy(nullable = !foreignKey.required),
                        comment = foreignKey.comment,
                    ),
                )
            }
        }

        val beforeSaveClass = classNames.beforeSaveState(entityName)
        val beforeCreateClass = classNames.beforeCreateState(entityName)
        val beforeUpdateClass = classNames.beforeUpdateState(entityName)
        val entityClass = classNames.entity(entityName)

        return listOf(
            stateFile(
                stateClass = beforeSaveClass,
                marker = BEFORE_SAVE_HOOK_STATE.parameterizedBy(entityClass),
                context = emptyList(),
                assignments = mutableAssignments,
            ),
            stateFile(
                stateClass = beforeCreateClass,
                marker = BEFORE_CREATE_HOOK_STATE.parameterizedBy(entityClass),
                context = listOf(
                    StateProperty("client", classNames.entClientScope),
                    StateProperty("viewerContext", viewerContext),
                ),
                assignments = createAssignments,
            ),
            stateFile(
                stateClass = beforeUpdateClass,
                marker = BEFORE_UPDATE_HOOK_STATE.parameterizedBy(entityClass),
                context = listOf(
                    StateProperty("client", classNames.entClientScope),
                    StateProperty("viewerContext", viewerContext),
                    StateProperty("before", entityClass),
                    StateProperty(
                        "pendingEdges",
                        classNames.pendingEdgeOps(entityName),
                    ),
                ),
                assignments = mutableAssignments,
            ),
        )
    }

    private fun stateFile(
        stateClass: ClassName,
        marker: TypeName,
        context: List<StateProperty>,
        assignments: List<Assignment>,
    ): FileSpec {
        val stateType = classType(stateClass.simpleName) {
            addSuperinterface(marker)
            primaryConstructor {
                addAnnotation(ENTKT_INTERNAL)
                context.forEach { parameter(it.name, it.type) }
                assignments.forEach { assignment ->
                    parameter(assignment.name, assignment.patchType)
                }
            }
            context.forEach { member ->
                property(member.name, member.type) { initializer(member.name) }
            }
            assignments.forEach { assignment ->
                property(assignment.name, assignment.patchType) {
                    initializer(assignment.name)
                    assignment.comment?.let { addKdoc("%L", it) }
                }
                addFunction(replacementFunction(stateClass, assignment, set = true))
                addFunction(replacementFunction(stateClass, assignment, set = false))
            }
            if (assignments.isNotEmpty()) {
                addFunction(copyFunction(stateClass, context, assignments))
            }
        }
        return kotlinFile(packageName, stateClass.simpleName) {
            addAnnotation(entktInternalFileOptIn())
            addType(stateType)
        }
    }

    private fun replacementFunction(
        stateClass: ClassName,
        target: Assignment,
        set: Boolean,
    ) = function(
        (if (set) "set" else "unset") + target.name.replaceFirstChar { it.uppercaseChar() },
        stateClass,
    ) {
        if (set) {
            parameter("value", target.valueType)
            addStatement("return copy(%N = %T.Set(value))", target.name, FIELD_PATCH)
        } else {
            addStatement("return copy(%N = %T.Unset)", target.name, FIELD_PATCH)
        }
    }

    private fun copyFunction(
        stateClass: ClassName,
        context: List<StateProperty>,
        assignments: List<Assignment>,
    ) = function("copy", stateClass) {
        addModifiers(KModifier.PRIVATE)
        assignments.forEach { assignment ->
            parameter(assignment.name, assignment.patchType) {
                defaultValue("this.%N", assignment.name)
            }
        }
        addCode(codeBlock {
            add("return %T(\n", stateClass)
            indent()
            context.forEach { member -> add("%N = this.%N,\n", member.name, member.name) }
            assignments.forEach { assignment ->
                add("%N = %N,\n", assignment.name, assignment.name)
            }
            unindent()
            add(")\n")
        })
    }

    private data class StateProperty(
        val name: String,
        val type: TypeName,
    )

    private data class Assignment(
        val name: String,
        val valueType: TypeName,
        val comment: String?,
    ) {
        val patchType: TypeName = FIELD_PATCH.parameterizedBy(valueType)
    }
}
