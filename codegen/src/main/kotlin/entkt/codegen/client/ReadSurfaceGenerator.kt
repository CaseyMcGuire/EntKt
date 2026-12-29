package entkt.codegen.client

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.ENTKT_INTERNAL
import entkt.codegen.kotlinpoet.function
import entkt.codegen.kotlinpoet.interfaceType
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.parameter
import entkt.codegen.metadata.EntityGenerationSpec
import entkt.codegen.metadata.viewerContextType

/**
 * Generates `${Entity}ReadSurface`, the one repository member generated queries call, `evaluateLoadPrivacy`.
 * The entity's repo and read repo implement it, and `EntReadRuntime` has an accessor of this type.
 */
internal class ReadSurfaceGenerator(
    private val packageName: String,
    viewer: ClassName,
) {
    companion object {
        private val PRIVACY_EVALUATION = ClassName("entkt.runtime.privacy", "PrivacyEvaluation")
        private val LIST = ClassName("kotlin.collections", "List")
    }

    private val classNames = GeneratedClassNames(packageName)
    private val viewerContext = viewerContextType(viewer)

    fun generateFileSpec(entitySpec: EntityGenerationSpec): FileSpec {
        val readSurfaceType = buildReadSurface(entitySpec)

        return kotlinFile(packageName, requireNotNull(readSurfaceType.name)) {
            addType(readSurfaceType)
        }
    }

    private fun buildReadSurface(entitySpec: EntityGenerationSpec): TypeSpec {
        val entityClass = classNames.entity(entitySpec.entityName)
        return interfaceType(classNames.readSurface(entitySpec.entityName)) {
            addAnnotation(ENTKT_INTERNAL)
            function(
                "evaluateLoadPrivacy",
                returnType = PRIVACY_EVALUATION.parameterizedBy(entityClass),
            ) {
                addModifiers(KModifier.ABSTRACT)
                parameter("viewerContext", viewerContext)
                parameter("entities", LIST.parameterizedBy(entityClass))
            }
        }
    }
}
