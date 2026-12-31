package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.typeAlias
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `${Entity}UpdateRuleInput`, the name UPDATE privacy and validation rules use for their input: an
 * alias of the runtime `UpdateRuleInput` with the entity's own patch, candidate and edge-change types.
 */
internal class UpdateRuleInputGenerator(
  private val packageName: String,
) {
  companion object {
    private val UPDATE_RULE_INPUT = ClassName("entkt.runtime.mutation", "UpdateRuleInput")
  }

  private val classNames = GeneratedClassNames(packageName)

  fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
    val entityName = entitySpec.entityName
    val entity = classNames.entity(entityName)
    val candidate = classNames.writeCandidate(entityName)
    val patch = classNames.updatePatch(entityName)
    val edgeChanges = classNames.edgeChangesView(entityName)

    val updateRuleInputName = classNames.updateRuleInput(entityName).simpleName

    return kotlinFile(packageName, updateRuleInputName) {
      typeAlias(updateRuleInputName, UPDATE_RULE_INPUT.parameterizedBy(entity, patch, candidate, edgeChanges))
    }
  }
}
