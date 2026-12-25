package entkt.codegen

import com.squareup.kotlinpoet.ClassName
import entkt.codegen.metadata.EdgeGenerationSpec
import entkt.codegen.query.QuerySurface

/**
 * The names of the classes generated into one package. A generator asks here for a class's name,
 * whether it produces that class or only refers to it, so each name is spelled once.
 */
internal class GeneratedClassNames(private val packageName: String) {
    val entClient: ClassName = ClassName(packageName, "EntClient")
    val entClientConfig: ClassName = ClassName(packageName, "EntClientConfig")
    val entClientHooks: ClassName = ClassName(packageName, "EntClientHooks")
    val entClientInterceptors: ClassName = ClassName(packageName, "EntClientInterceptors")
    val entClientPolicies: ClassName = ClassName(packageName, "EntClientPolicies")
    val entClientScope: ClassName = ClassName(packageName, "EntClientScope")
    val hookClientScope: ClassName = ClassName(packageName, "_EntHookClientScope")
    val entTransactionClient: ClassName = ClassName(packageName, "EntTransactionClient")
    val readOnlyEntClient: ClassName = ClassName(packageName, "ReadOnlyEntClient")
    val readOnlyEntClientImpl: ClassName = ClassName(packageName, "ReadOnlyEntClientImpl")
    val entReadRuntime: ClassName = ClassName(packageName, "EntReadRuntime")
    val entExplorerRegistry: ClassName = ClassName(packageName, "GeneratedEntExplorerRegistry")

    fun entity(entityName: String): ClassName = ClassName(packageName, entityName)

    fun descriptor(entityName: String): ClassName = buildEntityClassName(entityName, "Descriptor")

    fun edgeDescriptor(edge: EdgeGenerationSpec): ClassName = ClassName(packageName, edge.descriptorClassName)

    fun query(entityName: String, surface: QuerySurface): ClassName = surface.queryClass(packageName, entityName)

    fun queryScope(entityName: String): ClassName = buildEntityClassName(entityName, "QueryScope")

    fun indexes(entityName: String, surface: QuerySurface): ClassName = surface.indexesClass(packageName, entityName)

    fun repo(entityName: String): ClassName = buildEntityClassName(entityName, "Repo")

    fun readRepo(entityName: String): ClassName = buildEntityClassName(entityName, "ReadRepo")

    fun readSurface(entityName: String): ClassName = buildEntityClassName(entityName, "ReadSurface")

    fun createDraft(entityName: String): ClassName = buildEntityClassName(entityName, "CreateDraft")

    fun createCallbacks(entityName: String): ClassName = buildEntityClassName(entityName, "CreateCallbacks")

    fun updateDraft(entityName: String): ClassName = buildEntityClassName(entityName, "UpdateDraft")

    fun updateCallbacks(entityName: String): ClassName = buildEntityClassName(entityName, "UpdateCallbacks")

    fun updatePatch(entityName: String): ClassName = buildEntityClassName(entityName, "UpdatePatch")

    fun deleteCallbacks(entityName: String): ClassName = buildEntityClassName(entityName, "DeleteCallbacks")

    fun writeCandidate(entityName: String): ClassName = buildEntityClassName(entityName, "WriteCandidate")

    fun beforeSaveState(entityName: String): ClassName = buildEntityClassName(entityName, "BeforeSaveState")

    fun beforeCreateState(entityName: String): ClassName = buildEntityClassName(entityName, "BeforeCreateState")

    fun beforeUpdateState(entityName: String): ClassName = buildEntityClassName(entityName, "BeforeUpdateState")

    fun pendingEdgeOps(entityName: String): ClassName = buildEntityClassName(entityName, "PendingEdgeOps")

    fun edgeChangesView(entityName: String): ClassName = buildEntityClassName(entityName, "EdgeChangesView")

    fun updateRuleInput(entityName: String): ClassName = buildEntityClassName(entityName, "UpdateRuleInput")

    fun deleteRuleInput(entityName: String): ClassName = buildEntityClassName(entityName, "DeleteRuleInput")

    fun privacyScope(entityName: String): ClassName = buildEntityClassName(entityName, "PrivacyScope")

    fun policyScope(entityName: String): ClassName = buildEntityClassName(entityName, "PolicyScope")

    fun validationScope(entityName: String): ClassName = buildEntityClassName(entityName, "ValidationScope")

    fun explorerEntity(entityName: String): ClassName = buildEntityClassName(entityName, "ExplorerEntity")

    private fun buildEntityClassName(entityName: String, suffix: String): ClassName =
        ClassName(packageName, entityName + suffix)
}
