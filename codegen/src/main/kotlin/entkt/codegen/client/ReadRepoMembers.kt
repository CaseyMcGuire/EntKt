package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.getter
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement

// ------------------------------------------------------------------
// Shared builders for the `query { }` entry and the `indexes`
// accessor. `RepoGenerator` emits them with clientRef = "client"
// (the repo's EntClient); the validation read repos emit the
// identical bodies with clientRef = "runtime" (the EntReadRuntime
// host). One builder per member keeps the two read surfaces
// byte-identical modulo that reference.
// ------------------------------------------------------------------

/** `query(block)` entry point using the caller's query family and the entity's shared scope. */
internal fun buildQueryEntry(entityClass: ClassName, queryClass: ClassName, clientRef: String): FunSpec {
    val scopeClass = ClassName(entityClass.packageName, "${entityClass.simpleName}QueryScope")
    val queryLambda = LambdaTypeName.get(receiver = scopeClass, returnType = UNIT)
    return function("query", returnType = queryClass) {
        parameter("block", queryLambda) {
            defaultValue("{}")
        }
        statement("return %T(driver, %L).configure(block)", queryClass, clientRef)
    }
}

/**
 * The `indexes` namespace accessor. A computed getter so a lateinit
 * [clientRef] is read at access time, not construction; the namespace
 * itself is stateless (driver + read runtime only).
 */
internal fun buildIndexesProperty(indexesClass: ClassName, clientRef: String): PropertySpec =
    property("indexes", indexesClass) {
        getter {
            statement("return %T(driver, %L)", indexesClass, clientRef)
        }
    }
