package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `EntClientHooks`, the receiver of the client configuration's `hooks { }` block: one hooks
 * scope per entity.
 */
internal class EntClientHooksGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpecs: List<EntityGenerationSpec>): FileSpec {
        val hooksType = buildHooksClass(classNames.entClientHooks, entitySpecs)

        return kotlinFile(packageName, requireNotNull(hooksType.name)) {
            addAnnotation(entktInternalFileOptIn())
            addType(hooksType)
        }
    }

    private fun buildHooksClass(
        hooksClass: ClassName,
        entitySpecs: List<EntityGenerationSpec>,
    ): TypeSpec {
        // Every hooks property is assigned by one of two constructors: the public one
        // starts empty, and the private one copies another instance for deepCopy().
        val emptyHooks = CodeBlock.builder()
        val copiedHooks = CodeBlock.builder()
        return classType(hooksClass) {
            addAnnotation(annotation(ENTKT_DSL))
            for (entitySpec in entitySpecs) {
                val entityHooks = entityHooksType(classNames, entitySpec.entityName)
                val propName = entitySpec.clientName
                property(propName, entityHooks) {
                    addModifiers(KModifier.INTERNAL)
                }
                emptyHooks.addStatement("%L = %T()", propName, ENTITY_HOOKS)
                copiedHooks.addStatement("%L = source.%L.deepCopy()", propName, propName)

                function(propName) {
                    parameter(
                        "block",
                        LambdaTypeName.get(receiver = entityHooks, returnType = UNIT),
                    )
                    statement("%L.apply(block)", propName)
                }
            }
            addFunction(constructor { addCode(emptyHooks.build()) })
            addFunction(
                constructor {
                    addModifiers(KModifier.PRIVATE)
                    parameter("source", hooksClass)
                    addCode(copiedHooks.build())
                },
            )
            // Copies every entity's hooks, so later registrations on this instance
            // do not reach the copy.
            function("deepCopy", hooksClass) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                statement("return %T(this)", hooksClass)
            }
        }
    }
}
