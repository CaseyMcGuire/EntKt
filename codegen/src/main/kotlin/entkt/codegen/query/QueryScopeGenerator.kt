package entkt.codegen.query

import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.getter
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeGenerationSpec
import entkt.codegen.metadata.EntityGenerationSpec

/** Generates only the schema-specific configuration surface, never query execution. */
internal class QueryScopeGenerator(private val packageName: String) {
    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = ClassName(packageName, entityName)
        val entityDescriptorClass = ClassName(packageName, "${entityName}Descriptor")
        val scopeClass = ClassName(packageName, "${entityName}QueryScope")
        val driverClass = ClassName("entkt.runtime.driver", "DatabaseDriver")
        val clientClass = ClassName(packageName, "EntReadRuntime").copy(nullable = true)
        val descriptionClass = ClassName("entkt.runtime.query", "EntityQuery")
        val type = classType(scopeClass) {
            addAnnotation(ClassName("entkt.schema", "EntktDsl"))
            superclass(
                ClassName("entkt.runtime.query", "EntityQueryScope")
                    .parameterizedBy(entityClass, scopeClass),
            )
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("driver", driverClass)
                parameter("client", clientClass) { defaultValue("null") }
                parameter("query", descriptionClass.parameterizedBy(entityClass)) {
                    defaultValue("%T(%T)", descriptionClass, entityDescriptorClass)
                }
            }
            addSuperclassConstructorParameter("driver = driver")
            addSuperclassConstructorParameter("initialQuery = query")
            addSuperclassConstructorParameter("edgeOrder = %T.edgesByStorageName.values", entityDescriptorClass)
            property("client", clientClass) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            }
            property("self", scopeClass) {
                addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
                getter { statement("return this") }
            }
            for (edge in entitySpec.edges) {
                if (edge.join != null) addFunction(buildEdgeLoadMethod(edge, scopeClass))
            }
        }
        return kotlinFile(packageName, scopeClass.simpleName) {
            addAnnotation(annotation(ClassName("kotlin", "OptIn")) {
                useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                addMember("%T::class", ClassName("entkt.query", "EntktInternal"))
            })
            addType(type)
        }
    }

    /** Supply schema-specific types to the runtime's edge-selection implementation. */
    private fun buildEdgeLoadMethod(
        edge: EdgeGenerationSpec,
        scopeClass: ClassName,
    ): FunSpec {
        val targetScope = ClassName(scopeClass.packageName, "${edge.targetName}QueryScope")
        val edgeDescriptorClass = ClassName(scopeClass.packageName, edge.descriptorClassName)

        return function(
            edge.loadMethodName,
            returnType = ClassName("entkt.runtime.query", "EdgeLoad").parameterizedBy(scopeClass),
        ) {
            addAnnotation(JvmOverloads::class)
            parameter("block", LambdaTypeName.get(receiver = targetScope, returnType = UNIT)) {
                defaultValue("{}")
            }
            statement(
                "return loadEdge(%T, %T(driver, client), block)",
                edgeDescriptorClass,
                targetScope,
            )
        }
    }
}
