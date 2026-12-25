package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.entktInternalFileOptIn
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec

internal const val RULE_INPUT_KDOC =
    "Rule inputs share their values without per-rule defensive copies.\n" +
        "Treat all properties and nested values as read-only.\n"

/**
 * Generates `${Entity}UpdateRuleInput`, the class UPDATE privacy and validation rules receive. UPDATE needs
 * a class because its patch and edge-change types are per-entity; CREATE privacy and validation rules receive
 * the write candidate directly.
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

        return ruleInputFile(
            classNames.updateRuleInput(entityName),
            UPDATE_RULE_INPUT.parameterizedBy(entity),
            "before" to entity,
            "requestedPatch" to patch,
            "effectivePatch" to patch,
            "candidate" to candidate,
            "edgeChanges" to edgeChanges,
        )
    }

    private fun ruleInputFile(
        inputClass: ClassName,
        marker: TypeName,
        vararg members: Pair<String, TypeName>,
    ): FileSpec = kotlinFile(packageName, inputClass.simpleName) {
        // The rule input class implements a marker that requires the opt-in.
        addAnnotation(entktInternalFileOptIn())
        addType(
            classType(inputClass) {
                addModifiers(KModifier.DATA)
                addSuperinterface(marker)
                addKdoc(RULE_INPUT_KDOC)
                primaryConstructor {
                    members.forEach { (name, type) -> parameter(name, type) }
                }
                members.forEach { (name, type) ->
                    property(name, type) { initializer(name) }
                }
            },
        )
    }
}
