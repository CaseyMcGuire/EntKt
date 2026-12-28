package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor

/** Generates `EntTransactionClient`, the client that code inside a transaction receives. */
internal class EntTransactionClientGenerator(
    private val packageName: String,
) {
    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(): FileSpec {
        val transactionClientType = buildTransactionClient(
            clientClass = classNames.entClient,
            clientScopeClass = classNames.entClientScope,
            transactionClientClass = classNames.entTransactionClient,
        )

        return kotlinFile(packageName, requireNotNull(transactionClientType.name)) {
            addAnnotation(entktInternalFileOptIn())
            addType(transactionClientType)
        }
    }

    /**
     * Public transaction-scoped client capability. It delegates every
     * repository operation to the hidden transaction-bound [EntClient]
     * while deliberately omitting `withTransaction`, so nested client
     * transactions fail at compile time rather than at execution.
     */
    private fun buildTransactionClient(
        clientClass: ClassName,
        clientScopeClass: ClassName,
        transactionClientClass: ClassName,
    ): TypeSpec {
        return classType(transactionClientClass) {
            primaryConstructor {
                addAnnotation(ClassName("entkt.query", "EntktInternal"))
                addModifiers(KModifier.INTERNAL)
                parameter("client", clientClass)
            }
            addSuperinterface(clientScopeClass, "client")
        }
    }
}
