package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.MUST_USE_RETURN_VALUES
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.interfaceType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.toTypeName

/**
 * Generates `${Entity}ReadRepo`, the read-only interface of `${Entity}Repo` that privacy and validation
 * rules are given.
 *
 * It adds the entity's `query { }` block and index helpers to the runtime's `EntityReadRepository`, which
 * has `query()` and `findById`. The write methods are not on it, so rule code that calls one does not
 * compile.
 */
internal class ReadRepoGenerator(
  private val packageName: String,
  private val viewer: ClassName,
) {
  companion object {
    private val ENTITY_READ_REPOSITORY = ClassName("entkt.runtime.repository", "EntityReadRepository")
  }

  private val classNames = GeneratedClassNames(packageName)

  fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
    val readRepoType = buildReadRepo(entitySpec)

    return kotlinFile(packageName, requireNotNull(readRepoType.name)) {
      addType(readRepoType)
    }
  }

  private fun buildReadRepo(entitySpec: EntityGenerationSpec): TypeSpec {
    val entityName = entitySpec.entityName
    val queryClass = classNames.query(entityName)
    val idType = entitySpec.schema.id.type.toTypeName()
    val runtimeReadRepository = ENTITY_READ_REPOSITORY.parameterizedBy(
      viewer,
      classNames.entity(entityName),
      idType,
      queryClass,
    )
    val queryBlock = LambdaTypeName.get(receiver = classNames.queryScope(entityName), returnType = UNIT)

    return interfaceType(classNames.readRepo(entityName)) {
      addAnnotation(MUST_USE_RETURN_VALUES)
      addSuperinterface(runtimeReadRepository)
      if (entitySpec.indexHelperTree != null) {
        property("indexes", classNames.indexes(entityName)) {
          addModifiers(KModifier.ABSTRACT)
        }
      }
      function("query", returnType = queryClass) {
        addModifiers(KModifier.ABSTRACT)
        parameter("block", queryBlock) {
          defaultValue("{}")
        }
      }
    }
  }
}
