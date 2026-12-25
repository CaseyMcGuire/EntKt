package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.codegen.GeneratedClassNames
import entkt.codegen.apiName
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.objectType
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `${Entity}DeleteCallbacks`, the schema-specific step the runtime calls during a delete:
 * converting a loaded entity into the candidate that DELETE privacy and validation rules receive.
 */
internal class DeleteCallbacksGenerator(private val packageName: String) {
    companion object {
        private val DELETE_MUTATION_CALLBACKS =
            ClassName("entkt.runtime.mutation.execution", "DeleteMutationCallbacks")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val className = classNames.deleteCallbacks(entityName).simpleName
        val entityClass = classNames.entity(entityName)
        val candidateClass = classNames.writeCandidate(entityName)
        val typeSpec = objectType(className) {
            addModifiers(KModifier.INTERNAL)
            addAnnotation(ENTKT_INTERNAL)
            addSuperinterface(DELETE_MUTATION_CALLBACKS.parameterizedBy(entityClass, candidateClass))
            function("toCandidate", candidateClass) {
                addModifiers(KModifier.OVERRIDE)
                parameter("entity", entityClass)
                addCode(codeBlock {
                    add("return %T(\n", candidateClass)
                    indent()
                    for (field in entitySpec.nonForeignKeyFields) {
                        add("%L = entity.%L,\n", field.apiName, field.apiName)
                    }
                    for (foreignKey in entitySpec.edgeForeignKeys) {
                        add("%L = entity.%L,\n", foreignKey.propertyName, foreignKey.propertyName)
                    }
                    unindent()
                    add(")\n")
                })
            }
        }
        return kotlinFile(packageName, className) {
            addAnnotation(entktInternalFileOptIn())
            addType(typeSpec)
        }
    }
}
