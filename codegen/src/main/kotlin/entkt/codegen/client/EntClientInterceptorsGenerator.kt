package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.asClassName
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
 * Generates `EntClientInterceptors`, the receiver of the client configuration's `interceptors { }` block:
 * one registration function per entity, and `global`.
 */
internal class EntClientInterceptorsGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val ENTKT_DSL = ClassName("entkt.schema", "EntktDsl")
        private val ENT_INTERCEPTORS_CONFIG = ClassName("entkt.runtime.query", "EntInterceptorsConfig")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpecs: List<EntityGenerationSpec>): FileSpec {
        val interceptorsType = buildInterceptorsClass(classNames.entClientInterceptors, entitySpecs)

        return kotlinFile(packageName, requireNotNull(interceptorsType.name)) {
            addAnnotation(entktInternalFileOptIn())
            addType(interceptorsType)
        }
    }

    /**
     * `EntClientInterceptors` is the receiver of the
     * `interceptors { ... }` config block. Holds an
     * [EntInterceptorsConfig] internally and exposes one DSL
     * method per entity (e.g. `posts(name = ..., interceptor)`)
     * plus `global(name, interceptor)`.
     *
     * Generated DSL surface:
     *
     *     EntClient(driver) {
     *         interceptors {
     *             posts(TenantReadInterceptor(...), name = "tenant-scope")
     *             global(EnforceMaxLimit(...), name = "global-max-limit")
     *         }
     *     }
     *
     * Name validation (mandatory, framework: prefix reserved,
     * unique within scope) lives in EntInterceptorsConfig at the
     * runtime layer; the generated DSL methods just forward.
     */
    private fun buildInterceptorsClass(
        interceptorsClass: ClassName,
        entitySpecs: List<EntityGenerationSpec>,
    ): TypeSpec {
        val interceptorsConfigType = ENT_INTERCEPTORS_CONFIG.parameterizedBy(viewer)
        val QUERY_INTERCEPTOR = ClassName("entkt.runtime.query", "QueryInterceptor")
        val GLOBAL_QUERY_INTERCEPTOR =
            ClassName("entkt.runtime.query", "GlobalQueryInterceptor").parameterizedBy(viewer)

        return classType(interceptorsClass) {
            addAnnotation(annotation(ENTKT_DSL))
            // `config` is the raw `EntInterceptorsConfig` that holds
            // the per-entity and global interceptor lists. Marked
            // `@EntktInternal internal` so application code in the
            // `interceptors { ... }` block can't reach it as
            // `config.addEntity("posts", ..., QueryInterceptor<Viewer, User> { ... })`
            // and bypass the typed DSL — `addEntity` itself is also
            // `@EntktInternal` (defense in depth). The typed helper
            // methods below (`posts(...)`, `users(...)`, `global(...)`)
            // live in a generated client-support file which carries
            // `@file:OptIn(EntktInternal::class)`, so the call sites
            // here compile cleanly.
            //
            // It is assigned by one of two constructors: the public one starts
            // empty, and the private one copies another instance for deepCopy().
            property("config", interceptorsConfigType) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
            }
            addFunction(constructor { statement("config = %T()", interceptorsConfigType) })
            addFunction(
                constructor {
                    addModifiers(KModifier.PRIVATE)
                    parameter("source", interceptorsClass)
                    statement("config = source.config.deepCopy()")
                },
            )

        // Per-entity DSL methods: `posts(interceptor, name = "...")`.
        for (entitySpec in entitySpecs) {
            val entityClass = classNames.entity(entitySpec.entityName)
            val propName = entitySpec.clientName
            val interceptorType = QUERY_INTERCEPTOR.parameterizedBy(viewer, entityClass)
            function(propName) {
                parameter("interceptor", interceptorType)
                parameter("name", String::class.asClassName())
                statement(
                        "config.addEntity(%S, name, interceptor)",
                        propName,
                    )
            }
        }

        // Global: `global(interceptor, name = "...")`.
            function("global") {
                parameter("interceptor", GLOBAL_QUERY_INTERCEPTOR)
                parameter("name", String::class.asClassName())
                statement("config.addGlobal(name, interceptor)")
            }
            // Copies the registrations, so later registrations on this instance
            // do not reach the copy.
            function("deepCopy", interceptorsClass) {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                statement("return %T(this)", interceptorsClass)
            }
        }
    }
}
