package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.NameAllocator
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.TypeVariableName
import com.squareup.kotlinpoet.STAR
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.annotation
import entkt.codegen.kotlinpoet.codeBlock
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.interfaceType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.viewerContextType

/**
 * Emits the generated read-runtime contract: `EntReadRuntime` plus one
 * `${Entity}ReadSurface` interface per schema.
 *
 * `EntReadRuntime` names exactly what generated queries need from their
 * host — the read-execution guard, the `@EntktInternal` interceptor
 * registry, and one accessor per entity typed to that entity's read surface
 * (`evaluateLoadPrivacy(...)`, the only repo member query terminals call).
 * Both `EntClient` and `ReadOnlyEntClientImpl` implement it, so generated query and
 * index-stage constructors can accept the contract instead of the full client.
 *
 * Everything here is `public` + `@EntktInternal`, not Kotlin-`internal`:
 * the public query constructors cannot expose an internal parameter
 * type, the public `EntClient` cannot
 * expose an internal supertype, and `internal` would be no guard anyway
 * — generated code compiles into the consuming application's module,
 * where `internal` stays visible to exactly the application code the
 * contract is meant to keep out. The opt-in marker is the gate;
 * generated files consume it with `@file:OptIn`, which does not
 * propagate to application call sites.
 */
internal class ReadRuntimeGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val PRIVACY_EVALUATION = ClassName("entkt.runtime.privacy", "PrivacyEvaluation")
        private val LIST = ClassName("kotlin.collections", "List")
        private val ENTKT_INTERNAL = ClassName("entkt.query", "EntktInternal")
        private val ENT_ENTITY = ClassName("entkt.runtime.entity", "EntEntity")
        private val ENTITY_MAPPING = ClassName("entkt.runtime.entity", "EntityMapping")
        private val READ_QUERY_EXECUTION_HOST =
            ClassName("entkt.runtime.query.execution", "ReadQueryExecutionHost")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)

    /**
     * The read surfaces are declared in the order of [entitySpecs]. The runtime's accessors follow
     * [entitySpecsInDependencyOrder], the order of `EntClient`'s repository properties.
     */
    fun generateFileSpec(
        entitySpecs: List<EntityGenerationSpec>,
        entitySpecsInDependencyOrder: List<EntityGenerationSpec>,
    ): FileSpec {
        return kotlinFile(packageName, classNames.entReadRuntime.simpleName) {
            // The declarations below reference each other and are all
            // `@EntktInternal`-marked; the file-level OptIn covers the
            // marked-type usages without re-marking every member.
            addAnnotation(entktInternalFileOptIn())
            for (entitySpec in entitySpecs) {
                addType(buildReadSurface(entitySpec))
            }
            addType(buildReadRuntime(entitySpecsInDependencyOrder))
        }
    }

    private fun buildReadSurface(entitySpec: EntityGenerationSpec): TypeSpec {
        val entityClass = classNames.entity(entitySpec.entityName)
        return interfaceType(classNames.readSurface(entitySpec.entityName)) {
            addAnnotation(ENTKT_INTERNAL)
            function(
                "evaluateLoadPrivacy",
                returnType = PRIVACY_EVALUATION.parameterizedBy(entityClass),
            ) {
                addModifiers(KModifier.ABSTRACT)
                parameter("viewerContext", viewerContext)
                parameter("entities", LIST.parameterizedBy(entityClass))
            }
        }
    }

    private fun buildReadRuntime(sorted: List<EntityGenerationSpec>): TypeSpec {
        return interfaceType(classNames.entReadRuntime) {
            addAnnotation(ENTKT_INTERNAL)
            addSuperinterface(READ_QUERY_EXECUTION_HOST.parameterizedBy(viewer))
            addFunction(buildEvaluateLoadPrivacy(sorted))

            for (entitySpec in sorted) {
                property(entitySpec.clientName, classNames.readSurface(entitySpec.entityName)) {
                    addModifiers(KModifier.ABSTRACT)
                }
            }
        }
    }

    private fun buildEvaluateLoadPrivacy(sorted: List<EntityGenerationSpec>): FunSpec {
        // A type parameter shadows an imported class of the same name, so it must not
        // take the simple name of the viewer type or of an entity this function names.
        val names = NameAllocator()
        names.newName(viewer.simpleName)
        for (entitySpec in sorted) {
            names.newName(entitySpec.entityName)
        }
        val entityType = TypeVariableName(names.newName("Entity"), ENT_ENTITY.parameterizedBy(STAR))
        val body = codeBlock {
            add("return when (entity) {\n")
            for (entitySpec in sorted) {
                add(
                    "  %T -> this.%N.evaluateLoadPrivacy(\n" +
                        "    viewerContext,\n" +
                        "    entities as %T<%T>,\n" +
                        "  ) as %T<%L>\n",
                    classNames.descriptor(entitySpec.entityName),
                    entitySpec.clientName,
                    LIST,
                    classNames.entity(entitySpec.entityName),
                    PRIVACY_EVALUATION,
                    entityType,
                )
            }
            add(
                "  else -> error(%P)\n",
                "No LOAD-privacy evaluator is registered for entity '${'$'}{entity.entityName}'",
            )
            add("}\n")
        }
        return function(
            "evaluate",
            returnType = PRIVACY_EVALUATION.parameterizedBy(entityType),
        ) {
            addAnnotation(
                annotation(ClassName("kotlin", "Suppress")) {
                    addMember("%S", "UNCHECKED_CAST")
                },
            )
            addModifiers(KModifier.OVERRIDE)
            addTypeVariable(entityType)
            parameter("entity", ENTITY_MAPPING.parameterizedBy(entityType))
            parameter("viewerContext", viewerContext)
            parameter("entities", LIST.parameterizedBy(entityType))
            addCode(body)
        }
    }
}
