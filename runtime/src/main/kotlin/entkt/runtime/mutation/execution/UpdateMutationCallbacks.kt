package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.mutation.BeforeSaveHookState
import entkt.runtime.mutation.BeforeUpdateHookState
import entkt.runtime.mutation.UpdateMutationDraft
import entkt.runtime.mutation.UpdateMutationRequest
import entkt.runtime.mutation.UpdatePendingEdges
import entkt.runtime.mutation.UpdateRuleInput
import entkt.runtime.privacy.ViewerContext

/** The interface between the runtime and generated code for an update: the schema-specific steps the runtime calls. */
@EntktInternal
interface UpdateMutationCallbacks<
    Viewer : Any,
    Draft : UpdateMutationDraft<Entity>,
    Entity : EntEntity<*>,
    PendingEdges : UpdatePendingEdges<Entity>,
    BeforeSaveState : BeforeSaveHookState<Entity>,
    BeforeUpdateState : BeforeUpdateHookState<Entity>,
    RuleInput : UpdateRuleInput<Entity>,
> {
    /** Report what the pending link-table writes on [draft] need: the locks to take and insert-ignore support. */
    fun relationshipRequirements(draft: Draft): UpdateRelationshipRequirements =
        UpdateRelationshipRequirements.None

    /** Copy the pending edge operations out of [draft], so later changes to the draft do not reach this update. */
    fun capturePendingEdges(draft: Draft): PendingEdges

    /** Build the state that before-save hooks receive from the mutable fields of [draft]. */
    fun toBeforeSaveState(draft: Draft): BeforeSaveState

    /** Build the state that before-update hooks receive from [beforeSaveState], [before] and [pendingEdges]. */
    fun toBeforeUpdateState(
        viewerContext: ViewerContext<Viewer>,
        before: Entity,
        pendingEdges: PendingEdges,
        beforeSaveState: BeforeSaveState,
    ): BeforeUpdateState

    /**
     * Build the input that UPDATE privacy and validation rules receive, and the column values to write, from
     * [before] with the final [hookState] applied. Edge changes are computed from [pendingEdges] and the
     * current link rows, which this reads through the driver.
     */
    fun buildRuleInput(
        request: UpdateMutationRequest<Draft>,
        before: Entity,
        pendingEdges: PendingEdges,
        hookState: BeforeUpdateState,
        scope: UpdatePreparationScope,
    ): UpdatePreparation<RuleInput>

    /** Write the link-table rows the edge changes in [state] add and remove, marking [writes] when one changed. */
    fun persistRelationships(
        request: UpdateMutationRequest<Draft>,
        state: RuleInput,
        writes: UpdateWriteTracker,
    )
}
