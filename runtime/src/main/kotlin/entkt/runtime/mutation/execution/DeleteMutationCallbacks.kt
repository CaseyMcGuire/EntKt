package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.mutation.WriteCandidate

/** The interface between the runtime and generated code for a delete: the schema-specific step the runtime calls. */
@EntktInternal
interface DeleteMutationCallbacks<Entity : EntEntity<*>, Candidate : WriteCandidate<Entity>> {
    /** Convert a loaded entity into the schema-specific candidate used by DELETE privacy and validation rules. */
    fun toCandidate(entity: Entity): Candidate
}
