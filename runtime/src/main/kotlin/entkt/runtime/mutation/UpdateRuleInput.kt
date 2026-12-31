package entkt.runtime.mutation

import entkt.query.EntktInternal
import entkt.runtime.entity.EntEntity

/**
 * Implemented by the generated class that an entity's UPDATE rules receive. Each entity has its
 * own class, because its patch and edge-change types are its own. The runtime passes it along
 * without reading it.
 */
@SubclassOptInRequired(EntktInternal::class)
interface UpdateRuleInput<Entity : EntEntity<*>>
