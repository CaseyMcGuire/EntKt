package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.mutation.BeforeCreateHookState
import entkt.runtime.mutation.BeforeSaveHookState
import entkt.runtime.mutation.CreateMutationDraft
import entkt.runtime.mutation.PreparedCreate
import entkt.runtime.mutation.WriteCandidate
import entkt.runtime.privacy.ViewerContext
import entkt.runtime.result.ValidationViolation

/** The interface between the runtime and generated code for a create: the schema-specific steps the runtime calls. */
@EntktInternal
interface CreateMutationCallbacks<
    Viewer : Any,
    Draft : CreateMutationDraft<Entity>,
    Candidate : WriteCandidate<Entity>,
    Entity : EntEntity<*>,
    BeforeSaveState : BeforeSaveHookState<Entity>,
    BeforeCreateState : BeforeCreateHookState<Entity>,
> {
    /** Build the state that before-save hooks receive from the mutable fields of [draft]. */
    fun toBeforeSaveState(draft: Draft): BeforeSaveState

    /** Build the state that before-create hooks receive from [beforeSaveState] and the immutable fields of [draft]. */
    fun toBeforeCreateState(
        viewerContext: ViewerContext<Viewer>,
        draft: Draft,
        beforeSaveState: BeforeSaveState,
    ): BeforeCreateState

    /** Return a violation when a required field has no value after the hooks have run. */
    fun requiredInputViolations(state: BeforeCreateState): List<ValidationViolation>

    /**
     * Build the candidate used by CREATE privacy and validation rules, and the row to insert, from the final
     * hook [state]: an unset field takes its default. [originalDraft] supplies only the explicit ID, when
     * configured.
     */
    fun buildWriteCandidate(originalDraft: Draft, state: BeforeCreateState): PreparedCreate<Candidate>

    /** Structural storage checks, such as vector dimensions; configured field rules run separately. */
    fun fieldViolations(candidate: Candidate): List<ValidationViolation>
}
