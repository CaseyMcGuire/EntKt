package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.statement

/**
 * Generates `_EntHookClientScope`, the facade handed to hook states, with the function `EntClient` builds
 * it with.
 */
internal class HookClientScopeGenerator(
    private val packageName: String,
) {
    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(): FileSpec {
        val clientClass = classNames.entClient
        val clientScopeClass = classNames.entClientScope
        val facadeClass = classNames.hookClientScope
        val facadeType = buildHookClientScopeFacade(clientClass, clientScopeClass, facadeClass)

        return kotlinFile(packageName, requireNotNull(facadeType.name)) {
            addAnnotation(entktInternalFileOptIn())
            addFunction(buildHookClientScopeFactory(clientClass, clientScopeClass, facadeClass))
            addType(facadeType)
        }
    }

    /**
     * Actual object handed to hook states. Although both public clients
     * implement [clientScopeClass], passing either concrete client would let
     * application code cast back to it and recover broader capabilities. This
     * private facade exposes only the common interface while delegating to the
     * repositories already bound to the correct driver and transaction.
     */
    private fun buildHookClientScopeFacade(
        clientClass: ClassName,
        clientScopeClass: ClassName,
        facadeClass: ClassName,
    ): TypeSpec {
        return classType(facadeClass) {
            addModifiers(KModifier.PRIVATE)
            primaryConstructor { parameter("client", clientClass) }
            addSuperinterface(clientScopeClass, "client")
        }
    }

    /** Keep the concrete hook facade file-private while allowing EntClient to construct it. */
    private fun buildHookClientScopeFactory(
        clientClass: ClassName,
        clientScopeClass: ClassName,
        facadeClass: ClassName,
    ): FunSpec = function("newEntHookClientScopeForInternalUse", clientScopeClass) {
        addAnnotation(ClassName("entkt.query", "EntktInternal"))
        addModifiers(KModifier.INTERNAL)
        parameter("client", clientClass)
        statement("return %T(client)", facadeClass)
    }
}
