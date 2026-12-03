package entkt.integrationtest.schema

import entkt.schema.EntId
import entkt.schema.EntSchema

/**
 * hasOne fixture: the only one-to-one relationship in the
 * integration schema. [User.profile] is the hasOne side; this
 * entity holds the unique FK, as every hasOne inverse must
 * (codegen rejects an inverse without `.uniqueIndex()`). Exercises the
 * eager executor's has-one path — grouped like hasMany, attached
 * as a single nullable value like belongsTo, and with the
 * window quirk that any positive offset steps past the at-most-one
 * candidate.
 */
class Profile : EntSchema("profiles", clientName = "profiles") {
    override val id = EntId.long()

    val owner by belongsTo<User>("owner_id").uniqueIndex().inverse(User::profile)

    val bio by string("bio")
}
