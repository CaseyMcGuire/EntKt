package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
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
import entkt.codegen.metadata.EdgeForeignKey
import entkt.codegen.metadata.resolvedTypeName
import entkt.codegen.metadata.toTypeName
import entkt.schema.Field

/**
 * Builds the file of one before-hook state: an immutable class with a `FieldPatch` for each field, and a
 * `setX` and `unsetX` function for each that return a changed copy.
 */
internal class HookStateFileSpecBuilder(
    private val packageName: String,
) {
    companion object {
        private val FIELD_PATCH = ClassName("entkt.runtime.mutation", "FieldPatch")
    }

    fun buildFileSpec(
        stateClass: ClassName,
        marker: TypeName,
        context: List<StateProperty>,
        fields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
    ): FileSpec {
        val assignments = buildAssignments(fields, edgeForeignKeys)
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

    private fun buildAssignments(
        fields: List<Field>,
        edgeForeignKeys: List<EdgeForeignKey>,
    ): List<Assignment> = buildList {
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

    /** A value the state carries besides its fields, such as the viewer context. */
    data class StateProperty(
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
