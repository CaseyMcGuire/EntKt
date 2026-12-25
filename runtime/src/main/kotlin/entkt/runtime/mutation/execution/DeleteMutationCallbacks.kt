package entkt.runtime.mutation.execution

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity
import entkt.runtime.mutation.WriteCandidate

/** The schema-specific step of a delete, which generated code implements and the runtime calls. */
@EntktInternal
interface DeleteMutationCallbacks<Entity : EntEntity<*>, Candidate : WriteCandidate<Entity>> {
    /** Convert a loaded entity into the schema-specific candidate used by DELETE rules. */
    fun toCandidate(entity: Entity): Candidate
}
