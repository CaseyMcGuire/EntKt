package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.interfaceType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `ReadOnlyEntClient`, the read-only client that privacy and validation rules receive.
 *
 * Privacy and validation rules receive the same stable, contextless client.
 * Every nested terminal takes a `ViewerContext` explicitly: privacy rules
 * normally pass `context.viewerContext`, while validation rules normally pass
 * `context.readViewerContext`. The client type intentionally does not enforce
 * that convention because callers may explicitly choose another context.
 *
 * The interface does not extend `EntReadRuntime`; that framework-internal
 * contract stays on the implementation.
 */
internal class ReadClientGenerator(
    private val packageName: String,
) {
    companion object {
        private val ENT_RULE_CLIENT = ClassName("entkt.runtime.rule", "EntRuleClient")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpecsInDependencyOrder: List<EntityGenerationSpec>): FileSpec {
        val clientInterfaceType = buildClientInterface(entitySpecsInDependencyOrder)

        return kotlinFile(packageName, requireNotNull(clientInterfaceType.name)) {
            // Extending EntRuleClient requires the `@EntktInternal` opt-in; the file-level OptIn consumes
            // the requirement here without propagating it to rule code.
            addAnnotation(entktInternalFileOptIn())
            addType(clientInterfaceType)
        }
    }

    private fun buildClientInterface(sorted: List<EntityGenerationSpec>): TypeSpec {
        return interfaceType(classNames.readOnlyEntClient) {
            addSuperinterface(ENT_RULE_CLIENT)
            for (entitySpec in sorted) {
                property(entitySpec.clientName, classNames.readRepo(entitySpec.entityName)) {
                    addModifiers(KModifier.ABSTRACT)
                }
            }
        }
    }
}
