package entkt.runtime.entity

import entkt.query.EntktInternal
import java.util.UUID

/**
 * Common identity contract implemented by every generated EntKt entity.
 *
 * The nested interfaces mirror the four ID types accepted by `EntSchema`. Keeping the base
 * sealed prevents other ID specializations while allowing generated entities to implement the
 * appropriate nested interface from an application module.
 * Implementing a nested interface needs the [EntktInternal] opt-in, which generated code declares.
 */
sealed interface EntEntity<out Id : Any> {
    /** Stable primary-key value for this entity. */
    val id: Id

    /** Entity whose primary key is an [Int]. */
    @SubclassOptInRequired(EntktInternal::class)
    interface IntId : EntEntity<Int>

    /** Entity whose primary key is a [Long]. */
    @SubclassOptInRequired(EntktInternal::class)
    interface LongId : EntEntity<Long>

    /** Entity whose primary key is a [UUID]. */
    @SubclassOptInRequired(EntktInternal::class)
    interface UuidId : EntEntity<UUID>

    /** Entity whose primary key is a [String]. */
    @SubclassOptInRequired(EntktInternal::class)
    interface StringId : EntEntity<String>
}
