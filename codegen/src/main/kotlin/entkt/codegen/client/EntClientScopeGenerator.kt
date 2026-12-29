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

/** Generates `EntClientScope`, the repository capability the root client and the transaction client share. */
internal class EntClientScopeGenerator(
  private val packageName: String,
) {
  private val classNames = GeneratedClassNames(packageName)

  fun generateFileSpec(entitySpecsInDependencyOrder: List<EntityGenerationSpec>): FileSpec {
    val clientScopeType = buildClientScope(classNames.entClientScope, entitySpecsInDependencyOrder)

    return kotlinFile(packageName, requireNotNull(clientScopeType.name)) {
      addAnnotation(entktInternalFileOptIn())
      addType(clientScopeType)
    }
  }

  /**
   * Repository capability shared by root and transaction-scoped clients.
   * It deliberately omits transaction entry and configuration APIs, so
   * helpers can operate on either client without
   * regaining capabilities that are invalid from nested contexts.
   * It extends `ReadOnlyEntClient`, so every client can be given to code that only reads.
   */
  private fun buildClientScope(
    clientScopeClass: ClassName,
    entitySpecs: List<EntityGenerationSpec>,
  ): TypeSpec {
    return interfaceType(clientScopeClass) {
      addSuperinterface(classNames.readOnlyEntClient)
      for (entitySpec in entitySpecs) {
        property(entitySpec.clientName, classNames.repo(entitySpec.entityName)) {
          addModifiers(KModifier.ABSTRACT, KModifier.OVERRIDE)
        }
      }
    }
  }
}
