package entkt.codegen.entity

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import entkt.codegen.GeneratedClassNames
import entkt.codegen.kotlinpoet.kotlinFile
import entkt.codegen.kotlinpoet.property
import entkt.codegen.metadata.EntityGenerationSpec

/** Generates `GeneratedEntExplorerRegistry`, the list of every entity's Ent Explorer adapter. */
internal class EntExplorerRegistryGenerator(
    private val packageName: String,
    private val viewer: ClassName,
) {
    companion object {
        private val EXPLORER_ENTITY = ClassName("entkt.explorer", "EntExplorerEntity")
    }

    private val classNames = GeneratedClassNames(packageName)

    fun generateFileSpec(entitySpecs: List<EntityGenerationSpec>): FileSpec {
        val clientClass = classNames.entClient
        val entityList = entitySpecs.joinToString(", ") { classNames.explorerEntity(it.entityName).simpleName }
        return kotlinFile(packageName, classNames.entExplorerRegistry.simpleName) {
            property(
                    classNames.entExplorerRegistry.simpleName,
                    ClassName("kotlin.collections", "List")
                        .parameterizedBy(EXPLORER_ENTITY.parameterizedBy(viewer, clientClass)),
                ) {
                initializer("listOf(%L)", entityList)
            }
        }
    }
}
