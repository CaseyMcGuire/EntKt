package entkt.codegen.query

import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.constructor
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EdgeGenerationSpec
import entkt.codegen.metadata.EntityGenerationSpec

/** Wires typed immutable queries into the shared runtime configuration and execution paths. */
internal class QueryGenerator(
    private val packageName: String,
    private val viewer: ClassName,
    private val surface: QuerySurface = QuerySurface.Full,
) {
    companion object {
        private val DRIVER = ClassName("entkt.runtime.driver", "DatabaseDriver")
        private val ENTITY_QUERY_BUILDER = ClassName("entkt.runtime.query", "EntityQueryBuilder")
        private val ENTITY_QUERY = ClassName("entkt.runtime.query", "EntityQuery")
        private val FOR_UPDATE_QUERY = ClassName("entkt.runtime.query", "ForUpdateQuery")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entityClass = classNames.entity(entityName)
        val entityDescriptorClass = classNames.descriptor(entityName)
        val queryClass = classNames.query(entityName, surface)
        val scopeClass = classNames.queryScope(entityName)
        val clientClass = classNames.entReadRuntime.copy(nullable = true)
        val descriptionType = ENTITY_QUERY.parameterizedBy(entityClass)
        val type = classType(queryClass) {
            addAnnotation(ClassName("entkt.schema", "EntktDsl"))
            addAnnotation(MUST_USE_RETURN_VALUES)
            superclass(ENTITY_QUERY_BUILDER.parameterizedBy(viewer, entityClass, queryClass))
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("driver", DRIVER)
                parameter("client", clientClass)
                parameter("query", descriptionType)
            }
            addSuperclassConstructorParameter("driver = driver")
            addSuperclassConstructorParameter("executionHost = client")
            addSuperclassConstructorParameter("entityQuery = query")
            addFunction(constructor {
                parameter("driver", DRIVER)
                parameter("client", clientClass) { defaultValue("null") }
                callThisConstructor(
                    CodeBlock.of("driver"),
                    CodeBlock.of("client"),
                    CodeBlock.of("%T(%T)", ENTITY_QUERY, entityDescriptorClass),
                )
            })
            property("client", clientClass) {
                addModifiers(KModifier.PRIVATE)
                initializer("client")
            }
            function("newQuery", queryClass) {
                addModifiers(KModifier.PROTECTED, KModifier.OVERRIDE)
                parameter("query", descriptionType)
                statement("return %T(driver, client, query)", queryClass)
            }
            function("configure", queryClass) {
                parameter("block", LambdaTypeName.get(receiver = scopeClass, returnType = UNIT))
                statement("return configureQuery(%T(driver, client, entityQuery), block)", scopeClass)
            }
            if (surface == QuerySurface.Full) {
                function("forUpdate", FOR_UPDATE_QUERY.parameterizedBy(viewer, entityClass)) {
                    statement("return %T(entityQuery, readQueryExecutor)", FOR_UPDATE_QUERY)
                }
            }
            for (edge in entitySpec.edges) {
                val traversal = if (edge.isManyToMany) {
                    buildM2MTraversal(edge)
                } else {
                    buildTraversal(edge)
                }
                if (traversal != null) addFunction(traversal)
            }
        }
        return kotlinFile(packageName, queryClass.simpleName) {
            addAnnotation(annotation(ClassName("kotlin", "OptIn")) {
                useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                addMember("%T::class", ClassName("entkt.query", "EntktInternal"))
            })
            addType(type)
        }
    }

    /**
     * Generate a many-to-many traversal by capturing the immutable source query and
     * assigning it as the target query's relational origin.
     */
    private fun buildM2MTraversal(edge: EdgeGenerationSpec): FunSpec = buildTraversalMethod(edge)

    /**
     * Generate a direct traversal by capturing the immutable source query and
     * assigning it as the target query's relational origin.
     */
    private fun buildTraversal(edge: EdgeGenerationSpec): FunSpec? {
        if (edge.inverse == null || edge.join == null) {
            return null
        }
        return buildTraversalMethod(edge)
    }

    private fun buildTraversalMethod(edge: EdgeGenerationSpec): FunSpec {
        val targetQueryClass = classNames.query(edge.targetName, surface)
        val edgeDescriptorClass = classNames.edgeDescriptor(edge)
        val block = LambdaTypeName.get(
            receiver = classNames.queryScope(edge.targetName),
            returnType = UNIT,
        )

        return function(edge.queryMethodName, returnType = targetQueryClass) {
            parameter("block", block) {
                defaultValue("{}")
            }
            statement(
                "return %T(driver, client, traversalQuery(%T, %S)).configure(block)",
                targetQueryClass,
                edgeDescriptorClass,
                "${edge.queryMethodName}()",
            )
        }
    }
}
