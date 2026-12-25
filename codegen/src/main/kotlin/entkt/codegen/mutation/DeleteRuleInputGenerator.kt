package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.typeAlias
import entkt.codegen.metadata.EntityGenerationSpec

/**
 * Generates `${Entity}DeleteRuleInput`, the name DELETE privacy and validation rules use for their input.
 * DELETE's entity and candidate fit the runtime `DeleteRuleInput`, which the runtime also reads, so it only
 * needs a per-entity alias.
 */
internal class DeleteRuleInputGenerator(
    private val packageName: String,
) {
    companion object {
        private val DELETE_RULE_INPUT = ClassName("entkt.runtime.mutation", "DeleteRuleInput")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val entity = classNames.entity(entityName)
        val candidate = classNames.writeCandidate(entityName)
        val deleteRuleInputName = classNames.deleteRuleInput(entityName).simpleName

        return kotlinFile(packageName, deleteRuleInputName) {
            typeAlias(deleteRuleInputName, DELETE_RULE_INPUT.parameterizedBy(entity, candidate)) {
                addKdoc(RULE_INPUT_KDOC)
            }
        }
    }
}
