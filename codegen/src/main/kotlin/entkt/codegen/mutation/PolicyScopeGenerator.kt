package entkt.codegen.mutation

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.UNIT
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.classType
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.kotlinpoet.primaryConstructor
import entkt.codegen.kotlinpoet.property
import entkt.codegen.kotlinpoet.statement
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.entityPrivacyConfigType
import entkt.codegen.metadata.entityValidationConfigType

/** Generates `${Entity}PolicyScope`, the outer scope passed to `EntityPolicy.configure`. */
internal class PolicyScopeGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val entityName = entitySpec.entityName
        val configType = entityPrivacyConfigType(classNames, entityName, viewer)
        val privacyScopeClass = classNames.privacyScope(entityName)
        val policyScopeClass = classNames.policyScope(entityName)
        val policyScopeType = buildPolicyScope(entityName, policyScopeClass, privacyScopeClass, configType)

        return kotlinFile(packageName, requireNotNull(policyScopeType.name)) {
            addType(policyScopeType)
        }
    }

    private fun buildPolicyScope(
        entityName: String,
        policyScopeClass: ClassName,
        privacyScopeClass: ClassName,
        configType: TypeName,
    ): TypeSpec {
        val validationConfigType = entityValidationConfigType(classNames, entityName)
        val validationScopeClass = classNames.validationScope(entityName)
        val privacyBlockLambda = LambdaTypeName.get(
            receiver = privacyScopeClass,
            returnType = UNIT,
        )
        val validationBlockLambda = LambdaTypeName.get(
            receiver = validationScopeClass,
            returnType = UNIT,
        )
        return classType(policyScopeClass) {
            primaryConstructor {
                addModifiers(KModifier.INTERNAL)
                parameter("privacyConfig", configType)
                parameter("validationConfig", validationConfigType)
            }
            property("privacyConfig", configType) {
                addModifiers(KModifier.PRIVATE)
                initializer("privacyConfig")
            }
            property("validationConfig", validationConfigType) {
                addModifiers(KModifier.PRIVATE)
                initializer("validationConfig")
            }
            function("privacy") {
                parameter("block", privacyBlockLambda)
                statement("%T(privacyConfig).apply(block)", privacyScopeClass)
            }
            function("validation") {
                parameter("block", validationBlockLambda)
                statement("%T(validationConfig).apply(block)", validationScopeClass)
            }
        }
    }
}
