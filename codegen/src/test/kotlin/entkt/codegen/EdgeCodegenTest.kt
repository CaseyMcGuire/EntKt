package entkt.codegen

import entkt.codegen.entity.EntityGenerator
import entkt.codegen.entity.PrivacyGenerator
import entkt.codegen.metadata.columnMetadataFor
import entkt.codegen.metadata.resolveEdgeJoin
import entkt.codegen.metadata.resolveM2MEdgeJoin
import entkt.codegen.mutation.CreateGenerator
import entkt.codegen.mutation.MutationGenerator
import entkt.codegen.mutation.UpdateGenerator
import entkt.codegen.query.QueryGenerator
import entkt.codegen.query.QueryScopeGenerator
import entkt.schema.Edge
import entkt.schema.EdgeKind
import entkt.schema.EntId
import entkt.schema.EntSchema
import entkt.schema.ManyToManyThrough
import entkt.schema.OnDelete
import entkt.schema.OnUpdate
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class Owner : EntSchema("owners", clientName = "owners") {
    override val id = EntId.long()

    val name by string("name")

    val pets by hasMany<Pet>()
}

class Pet : EntSchema("pets", clientName = "pets") {
    override val id = EntId.int()
    val name by string("name")

    val owner by belongsTo<Owner>("owner_id").inverse(Owner::pets).nullable()
}

class RequiredPet : EntSchema("required_pets", clientName = "requiredPets") {
    override val id = EntId.int()
    val name by string("name")

    val owner by belongsTo<Owner>("owner_id")
}

// ---------- M2M test schemas ----------

class Team : EntSchema("teams", clientName = "teams") {
    override val id = EntId.int()
    val name by string("name")

    val members by manyToMany<Pet>().throughEntity<TeamMember>(TeamMember::team, TeamMember::member)
}

class TeamMember : EntSchema("team_members", clientName = "teamMembers") {
    override val id = EntId.int()
    val joinedAt by instant("joined_at")
    val teamId by int("team_id")
    val memberId by int("member_id")

    val team by belongsTo<Team>("team_id").field(teamId)
    val member by belongsTo<Pet>("member_id").field(memberId)
}

// ---------- Self-referential M2M test schemas ----------

class Person : EntSchema("persons", clientName = "persons") {
    override val id = EntId.int()
    val name by string("name")

    val friends by manyToMany<Person>().throughEntity<Friendship>(Friendship::person, Friendship::friend)
}

class Friendship : EntSchema("friendships", clientName = "friendships") {
    override val id = EntId.int()
    val createdAt by instant("created_at")
    val personId by int("person_id")
    val friendId by int("friend_id")

    val person by belongsTo<Person>("person_id").field(personId)
    val friend by belongsTo<Person>("friend_id").field(friendId)
}

// ---------- Ambiguous junction test schemas ----------

class Project : EntSchema("projects", clientName = "projects") {
    override val id = EntId.int()
    val name by string("name")

    val assignees by manyToMany<Pet>().throughEntity<ProjectAssignment>(ProjectAssignment::project, ProjectAssignment::assignee)
}

class ProjectAssignment : EntSchema("project_assignments", clientName = "projectAssignments") {
    override val id = EntId.int()
    val assignedAt by instant("assigned_at")
    val projectId by int("project_id")
    val assigneeId by int("assignee_id")
    val reviewerId by int("reviewer_id").nullable()

    val project by belongsTo<Project>("project_id").field(projectId)
    val assignee by belongsTo<Pet>("assignee_id").field(assigneeId)
    val reviewer by belongsTo<Pet>("reviewer_id").field(reviewerId)
}

// ---------- Test schemas for "ambiguous ref" test ----------

private class AmbigPostSchema : EntSchema("posts", clientName = "ambigPostSchemas") {
    override val id = EntId.int()
    val title by string("title")
    val author by belongsTo<AmbigUserSchema>("author_id").inverse(AmbigUserSchema::posts)
    val editor by belongsTo<AmbigUserSchema>("editor_id").inverse(AmbigUserSchema::posts)
}

private class AmbigUserSchema : EntSchema("users", clientName = "ambigUserSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val posts by hasMany<AmbigPostSchema>()
}

// ---------- Test schemas for self-ref M2M "same edge" tests ----------

private class SameEdgeJunctionSchema : EntSchema("friendships", clientName = "sameEdgeJunctionSchemas") {
    override val id = EntId.int()
    val personId by int("person_id")
    val friendId by int("friend_id")
    val person by belongsTo<SameEdgePersonSchema>("person_id").field(personId)
    val friend by belongsTo<SameEdgePersonSchema>("friend_id").field(friendId)
}

private class SameEdgePersonSchema : EntSchema("persons", clientName = "sameEdgePersonSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val friends by manyToMany<SameEdgePersonSchema>()
        .throughEntity<SameEdgeJunctionSchema>(SameEdgeJunctionSchema::person, SameEdgeJunctionSchema::person)
}

// ---------- Test schemas for onDelete / .field() tests ----------

private class FkParentSchema : EntSchema("parents", clientName = "fkParentSchemas") {
    override val id = EntId.long()
    val name by string("name")
}

private class FkChildCascadeSchema : EntSchema("children", clientName = "fkChildCascadeSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id")
    val owner by belongsTo<FkParentSchema>("owner_id").field(ownerId).onDelete(OnDelete.CASCADE)
}

private class FkChildUniqueSchema : EntSchema("children", clientName = "fkChildUniqueSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id")
    val owner by belongsTo<FkParentSchema>("owner_id").uniqueIndex().field(ownerId)
}

private class FkChildSetNullSchema : EntSchema("children", clientName = "fkChildSetNullSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id") // non-nullable
    val owner by belongsTo<FkParentSchema>("owner_id").field(ownerId).onDelete(OnDelete.SET_NULL)
}

private class FkChildOnUpdateSchema : EntSchema("children", clientName = "fkChildOnUpdateSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val owner by belongsTo<FkParentSchema>("owner_id").onDelete(OnDelete.CASCADE).onUpdate(OnUpdate.CASCADE)
}

private class FkChildFieldBackedOnUpdateSchema : EntSchema("children", clientName = "fkChildFieldBackedOnUpdateSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id")
    val owner by belongsTo<FkParentSchema>("owner_id").field(ownerId).onUpdate(OnUpdate.CASCADE)
}

private class FkChildOnUpdateSetNullSchema : EntSchema("children", clientName = "fkChildOnUpdateSetNullSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id") // non-nullable
    val owner by belongsTo<FkParentSchema>("owner_id").field(ownerId).onUpdate(OnUpdate.SET_NULL)
}

private class FkChildConstraintNameSchema : EntSchema("children", clientName = "fkChildConstraintNameSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val owner by belongsTo<FkParentSchema>("owner_id", constraintName = "fk_child_owner").onDelete(OnDelete.CASCADE)
}

private class FkChildFieldBackedConstraintNameSchema :
    EntSchema("children", clientName = "fkChildFieldBackedConstraintNameSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id")
    val owner by belongsTo<FkParentSchema>("owner_id", constraintName = "fk_child_owner").field(ownerId)
}

private class FkChildTypeMismatchParent : EntSchema("parents", clientName = "fkChildTypeMismatchParents") {
    override val id = EntId.uuid()
    val name by string("name")
}

private class FkChildTypeMismatchSchema : EntSchema("children", clientName = "fkChildTypeMismatchSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id") // Long field but target uses UUID id
    val owner by belongsTo<FkChildTypeMismatchParent>("owner_id").field(ownerId)
}

// ---------- HasMany / HasOne cardinality test schemas ----------

private class HasManyChildSchema : EntSchema("children", clientName = "hasManyChildSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val parent by belongsTo<HasManyParentSchema>("parent_id").uniqueIndex().inverse(HasManyParentSchema::children)
}

private class HasManyParentSchema : EntSchema("parents", clientName = "hasManyParentSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val children by hasMany<HasManyChildSchema>()
}

private class HasOneChildNonUniqueSchema : EntSchema("children", clientName = "hasOneChildNonUniqueSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val parent by belongsTo<HasOneParentNonUniqueSchema>("parent_id").inverse(HasOneParentNonUniqueSchema::child) // missing .uniqueIndex()
}

private class HasOneParentNonUniqueSchema : EntSchema("parents", clientName = "hasOneParentNonUniqueSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val child by hasOne<HasOneChildNonUniqueSchema>()
}

private class HasOneChildSchema : EntSchema("children", clientName = "hasOneChildSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val parent by belongsTo<HasOneParentSchema>("parent_id").uniqueIndex().inverse(HasOneParentSchema::child)
}

private class HasOneParentSchema : EntSchema("parents", clientName = "hasOneParentSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val child by hasOne<HasOneChildSchema>()
}

// ---------- HasOne eager loading test schemas ----------

private class ProfileSchema2 : EntSchema("profiles", clientName = "profileSchema2s") {
    override val id = EntId.int()
    val bio by string("bio")
    val owner by belongsTo<HasOneEdgesParentSchema>("owner_id").uniqueIndex().inverse(HasOneEdgesParentSchema::profile)
}

private class HasOneEdgesParentSchema : EntSchema("parents", clientName = "hasOneEdgesParentSchemas") {
    override val id = EntId.int()
    val name by string("name")
    val profile by hasOne<ProfileSchema2>()
}

// ---------- Schemas for field-backed FK + default ----------

private class DefaultedFkParent : EntSchema("defaulted_parents", clientName = "defaultedFkParents") {
    override val id = EntId.long()
    val name by string("name")
}

/**
 * Required field-backed FK whose backing field carries a default.
 * Unset → default fires; required-FK can never be assigned null.
 */
private class RequiredFkWithDefaultChild : EntSchema("required_default_children", clientName = "requiredFkWithDefaultChilds") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id").default(42L)
    val owner by belongsTo<DefaultedFkParent>("owner_id").field(ownerId)
}

/**
 * Nullable field-backed FK whose backing field carries a default.
 * Untouched → default fires; explicit null → suppresses
 * default (explicit-null-wins).
 */
private class NullableFkWithDefaultChild : EntSchema("nullable_default_children", clientName = "nullableFkWithDefaultChilds") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id").nullable().default(42L)
    val owner by belongsTo<DefaultedFkParent>("owner_id").field(ownerId).nullable()
}

// ---------- Schema for FK comment propagation ----------

private class CommentedFkParent : EntSchema("commented_parents", clientName = "commentedFkParents") {
    override val id = EntId.long()
}

/**
 * Backing field carries a `.comment(...)`. The generated FK property
 * KDoc on the entity / Create / Update / Mutation surfaces should
 * pick that up, matching what scalar fields with `.comment(...)` get.
 */
private class CommentedFkChild : EntSchema("commented_children", clientName = "commentedFkChilds") {
    override val id = EntId.int()
    val ownerId by long("owner_id").comment("FK to the owning user")
    val owner by belongsTo<CommentedFkParent>("owner_id").field(ownerId)
}

/**
 * Implicit FK whose edge carries a `.comment(...)`. Generated FK
 * properties should pick up the edge's comment as KDoc.
 */
private class ImplicitCommentedFkChild : EntSchema("implicit_commented_children", clientName = "implicitCommentedFkChilds") {
    override val id = EntId.int()
    val owner by belongsTo<CommentedFkParent>("owner_id").comment("Owner of this row")
}

// ---------- Schema for sensitive field-backed FK redaction ----------

private class SensitiveFkParent : EntSchema("sensitive_parents", clientName = "sensitiveFkParents") {
    override val id = EntId.long()
}

/**
 * Backing field is `.sensitive()`. The generated entity `toString()`
 * must redact the FK as `***` instead of printing the value.
 */
private class SensitiveFkChild : EntSchema("sensitive_children", clientName = "sensitiveFkChilds") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id").sensitive()
    val owner by belongsTo<SensitiveFkParent>("owner_id").field(ownerId)
}

// ---------- Schema for immutable field-backed FK tests ----------

private class ImmutableFkParent : EntSchema("immutable_parents", clientName = "immutableFkParents") {
    override val id = EntId.long()
}

/**
 * Backing field is `.immutable()`, so the relationship is also
 * immutable: writable on create, hidden from update builders and
 * hook-facing update mutation views.
 */
private class ImmutableFkChild : EntSchema("immutable_children", clientName = "immutableFkChilds") {
    override val id = EntId.int()
    val name by string("name")
    val ownerId by long("owner_id").immutable()
    val owner by belongsTo<ImmutableFkParent>("owner_id").field(ownerId)
}

// ---------- Schemas for field-backed nullability mismatch tests ----------

private class NullabilityMismatchParent : EntSchema("nullability_parents", clientName = "nullabilityMismatchParents") {
    override val id = EntId.long()
}

/**
 * Required relationship backed by a nullable field.
 * codegen should reject this — a required edge can't be backed by a
 * nullable column.
 */
private class RequiredEdgeNullableFieldChild : EntSchema("required_edge_nullable_field", clientName = "requiredEdgeNullableFieldChilds") {
    override val id = EntId.int()
    val ownerId by long("owner_id").nullable()
    val owner by belongsTo<NullabilityMismatchParent>("owner_id").field(ownerId)
}

/**
 * Nullable relationship backed by a non-null field.
 * codegen should reject this — a nullable edge can't be backed by a
 * NOT NULL column.
 */
private class NullableEdgeNonNullFieldChild : EntSchema("nullable_edge_nonnull_field", clientName = "nullableEdgeNonNullFieldChilds") {
    override val id = EntId.int()
    val ownerId by long("owner_id")
    val owner by belongsTo<NullabilityMismatchParent>("owner_id").field(ownerId).nullable()
}

private fun finalize(vararg schemas: EntSchema) {
    val registry = schemas.associateBy { it::class }
    schemas.forEach { it.finalize(registry) }
}

// ---------- Test schemas for M2M orientation / alias rules ----------

private class M2MUser : EntSchema("m2m_users", clientName = "m2MUsers") {
    override val id = EntId.long()
}
private class M2MGroup : EntSchema("m2m_groups", clientName = "m2MGroups") {
    override val id = EntId.long()
}
private class M2MMembership : EntSchema("m2m_memberships", clientName = "m2MMemberships") {
    override val id = EntId.long()
    val user by belongsTo<M2MUser>("user_id")
    val group by belongsTo<M2MGroup>("group_id")
}

// Same-orientation alias: two manyToMany declarations on the same
// schema with identical (junction, sourceEdge, targetEdge) keys.
private class M2MAliasGroup : EntSchema("alias_groups", clientName = "m2MAliasGroups") {
    override val id = EntId.long()
    val members by manyToMany<M2MAliasUser>()
        .throughEntity<M2MAliasMembership>(M2MAliasMembership::group, M2MAliasMembership::user)
    val users by manyToMany<M2MAliasUser>()
        .throughEntity<M2MAliasMembership>(M2MAliasMembership::group, M2MAliasMembership::user)
}
private class M2MAliasUser : EntSchema("alias_users", clientName = "m2MAliasUsers") {
    override val id = EntId.long()
}
private class M2MAliasMembership : EntSchema("alias_memberships", clientName = "m2MAliasMemberships") {
    override val id = EntId.long()
    val user by belongsTo<M2MAliasUser>("user_id")
    val group by belongsTo<M2MAliasGroup>("group_id")
}

// Cross-schema pair-swap with throughEntity is allowed (this is the
// canonical bidirectional traversal pattern).
private class BiUser : EntSchema("bi_users", clientName = "biUsers") {
    override val id = EntId.long()
    val groups by manyToMany<BiGroup>()
        .throughEntity<BiMembership>(BiMembership::user, BiMembership::group)
}
private class BiGroup : EntSchema("bi_groups", clientName = "biGroups") {
    override val id = EntId.long()
    val users by manyToMany<BiUser>()
        .throughEntity<BiMembership>(BiMembership::group, BiMembership::user)
}
private class BiMembership : EntSchema("bi_memberships", clientName = "biMemberships") {
    override val id = EntId.long()
    val user by belongsTo<BiUser>("user_id")
    val group by belongsTo<BiGroup>("group_id")
}

// Self-referential pair-swap on the same schema is allowed.
private class FollowUser : EntSchema("follow_users", clientName = "followUsers") {
    override val id = EntId.long()
    val following by manyToMany<FollowUser>()
        .throughEntity<Follow>(Follow::follower, Follow::followed)
    val followers by manyToMany<FollowUser>()
        .throughEntity<Follow>(Follow::followed, Follow::follower)
}
private class Follow : EntSchema("follows", clientName = "follows") {
    override val id = EntId.long()
    val follower by belongsTo<FollowUser>("follower_id")
    val followed by belongsTo<FollowUser>("followed_id")
}

// Cross-schema pair-swap with throughLink is accepted when the
// junction carries the unique pair index plus a
// leading-column index for each side's source FK.
private class LinkUser : EntSchema("link_users", clientName = "linkUsers") {
    override val id = EntId.long()
    val groups by manyToMany<LinkGroup>()
        .throughLink<LinkMembership>(LinkMembership::user, LinkMembership::group)
}
private class LinkGroup : EntSchema("link_groups", clientName = "linkGroups") {
    override val id = EntId.long()
    val users by manyToMany<LinkUser>()
        .throughLink<LinkMembership>(LinkMembership::group, LinkMembership::user)
}
private class LinkMembership : EntSchema("link_memberships", clientName = "linkMemberships") {
    override val id = EntId.long()
    val user by belongsTo<LinkUser>("user_id").onDelete(OnDelete.CASCADE)
    val group by belongsTo<LinkGroup>("group_id").onDelete(OnDelete.CASCADE)
    val byUserGroup = index("idx_link_memberships_user_group", user.fk, group.fk).unique()
    val byGroupUser = index("idx_link_memberships_group_user", group.fk, user.fk)
}

// Two same-orientation throughLink aliases over one junction are rejected
// (two declarations must be pair-swapped, not the same direction).
private class SameOrientGroup : EntSchema("same_orient_groups", clientName = "sameOrientGroups") {
    override val id = EntId.long()
}
private class SameOrientMembership : EntSchema("same_orient_memberships", clientName = "sameOrientMemberships") {
    override val id = EntId.long()
    val user by belongsTo<SameOrientUser>("user_id").onDelete(OnDelete.CASCADE)
    val group by belongsTo<SameOrientGroup>("group_id").onDelete(OnDelete.CASCADE)
    val byUserGroup = index("idx_same_orient_user_group", user.fk, group.fk).unique()
}
private class SameOrientUser : EntSchema("same_orient_users", clientName = "sameOrientUsers") {
    override val id = EntId.long()
    val groups by manyToMany<SameOrientGroup>()
        .throughLink<SameOrientMembership>(SameOrientMembership::user, SameOrientMembership::group)
    val groupsAlias by manyToMany<SameOrientGroup>()
        .throughLink<SameOrientMembership>(SameOrientMembership::user, SameOrientMembership::group)
}

// Pair-swapped throughLink whose junction is missing the OTHER side's
// leading-column index → rejected by Rule 6b. Only the unique pair index
// (leading with user_id) is present, so the group side has no group_id
// leading index.
private class NoLeadUser : EntSchema("no_lead_users", clientName = "noLeadUsers") {
    override val id = EntId.long()
    val groups by manyToMany<NoLeadGroup>()
        .throughLink<NoLeadMembership>(NoLeadMembership::user, NoLeadMembership::group)
}
private class NoLeadGroup : EntSchema("no_lead_groups", clientName = "noLeadGroups") {
    override val id = EntId.long()
    val users by manyToMany<NoLeadUser>()
        .throughLink<NoLeadMembership>(NoLeadMembership::group, NoLeadMembership::user)
}
private class NoLeadMembership : EntSchema("no_lead_memberships", clientName = "noLeadMemberships") {
    override val id = EntId.long()
    val user by belongsTo<NoLeadUser>("user_id").onDelete(OnDelete.CASCADE)
    val group by belongsTo<NoLeadGroup>("group_id").onDelete(OnDelete.CASCADE)
    val byUserGroup = index("idx_no_lead_user_group", user.fk, group.fk).unique()
}

// Mixed mode (one side throughLink, the other throughEntity) over the
// same canonical identity is rejected.
private class MixedLinkUser : EntSchema("mixed_users", clientName = "mixedLinkUsers") {
    override val id = EntId.long()
    val groups by manyToMany<MixedLinkGroup>()
        .throughLink<MixedLinkMembership>(MixedLinkMembership::user, MixedLinkMembership::group)
}
private class MixedLinkGroup : EntSchema("mixed_groups", clientName = "mixedLinkGroups") {
    override val id = EntId.long()
    val users by manyToMany<MixedLinkUser>()
        .throughEntity<MixedLinkMembership>(MixedLinkMembership::group, MixedLinkMembership::user)
}
private class MixedLinkMembership : EntSchema("mixed_memberships", clientName = "mixedLinkMemberships") {
    override val id = EntId.long()
    val user by belongsTo<MixedLinkUser>("user_id")
    val group by belongsTo<MixedLinkGroup>("group_id")
}

// Multi-relationship junction (distinct canonical identities) is
// allowed even though both share the junction class.
private class MultiRelProject : EntSchema("multi_rel_projects", clientName = "multiRelProjects") {
    override val id = EntId.long()
    val assignees by manyToMany<MultiRelPet>()
        .throughEntity<MultiRelAssignment>(MultiRelAssignment::project, MultiRelAssignment::assignee)
    val reviewers by manyToMany<MultiRelPet>()
        .throughEntity<MultiRelAssignment>(MultiRelAssignment::project, MultiRelAssignment::reviewer)
}
private class MultiRelPet : EntSchema("multi_rel_pets", clientName = "multiRelPets") {
    override val id = EntId.long()
}
private class MultiRelAssignment : EntSchema("multi_rel_assignments", clientName = "multiRelAssignments") {
    override val id = EntId.long()
    val project by belongsTo<MultiRelProject>("project_id")
    val assignee by belongsTo<MultiRelPet>("assignee_id")
    val reviewer by belongsTo<MultiRelPet>("reviewer_id")
}

// ---------- Test schemas for throughLink junction-shape rules ----------

private class LinkPost : EntSchema("link_posts", clientName = "linkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<LinkTag>()
        .throughLink<LinkPostTag>(LinkPostTag::post, LinkPostTag::tag)
}
private class LinkTag : EntSchema("link_tags", clientName = "linkTags") {
    override val id = EntId.long()
}
// Helper-eligible junction: id + 2 FK columns, both non-null, CASCADE,
// non-partial unique index on (post_id, tag_id). Used as the baseline
// for "all rules pass" tests.
private class LinkPostTag : EntSchema("link_post_tags", clientName = "linkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<LinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<LinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

// Junction with a payload column (violates rule 1).
private class PayloadLinkPost : EntSchema("payload_link_posts", clientName = "payloadLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<PayloadLinkTag>()
        .throughLink<PayloadLinkPostTag>(PayloadLinkPostTag::post, PayloadLinkPostTag::tag)
}
private class PayloadLinkTag : EntSchema("payload_link_tags", clientName = "payloadLinkTags") {
    override val id = EntId.long()
}
private class PayloadLinkPostTag : EntSchema("payload_link_post_tags", clientName = "payloadLinkPostTags") {
    override val id = EntId.long()
    val nickname by string("nickname")
    val post by belongsTo<PayloadLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<PayloadLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_payload_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

// Junction with a nullable belongsTo (violates rule 2).
private class NullableLinkPost : EntSchema("nullable_link_posts", clientName = "nullableLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<NullableLinkTag>()
        .throughLink<NullableLinkPostTag>(NullableLinkPostTag::post, NullableLinkPostTag::tag)
}
private class NullableLinkTag : EntSchema("nullable_link_tags", clientName = "nullableLinkTags") {
    override val id = EntId.long()
}
private class NullableLinkPostTag : EntSchema("nullable_link_post_tags", clientName = "nullableLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<NullableLinkPost>("post_id").onDelete(OnDelete.CASCADE).nullable()
    val tag by belongsTo<NullableLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_nullable_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

// Junction missing OnDelete.CASCADE (violates rule 4).
private class NoCascadeLinkPost : EntSchema("no_cascade_link_posts", clientName = "noCascadeLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<NoCascadeLinkTag>()
        .throughLink<NoCascadeLinkPostTag>(NoCascadeLinkPostTag::post, NoCascadeLinkPostTag::tag)
}
private class NoCascadeLinkTag : EntSchema("no_cascade_link_tags", clientName = "noCascadeLinkTags") {
    override val id = EntId.long()
}
private class NoCascadeLinkPostTag : EntSchema("no_cascade_link_post_tags", clientName = "noCascadeLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<NoCascadeLinkPost>("post_id").onDelete(OnDelete.RESTRICT)
    val tag by belongsTo<NoCascadeLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_no_cascade_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

// Junction without the required unique composite index (violates rule 6).
private class NoIndexLinkPost : EntSchema("no_index_link_posts", clientName = "noIndexLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<NoIndexLinkTag>()
        .throughLink<NoIndexLinkPostTag>(NoIndexLinkPostTag::post, NoIndexLinkPostTag::tag)
}
private class NoIndexLinkTag : EntSchema("no_index_link_tags", clientName = "noIndexLinkTags") {
    override val id = EntId.long()
}
private class NoIndexLinkPostTag : EntSchema("no_index_link_post_tags", clientName = "noIndexLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<NoIndexLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<NoIndexLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
}

// Junction with a partial unique index (violates rule 6).
private class PartialIdxLinkPost : EntSchema("partial_idx_link_posts", clientName = "partialIdxLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<PartialIdxLinkTag>()
        .throughLink<PartialIdxLinkPostTag>(PartialIdxLinkPostTag::post, PartialIdxLinkPostTag::tag)
}
private class PartialIdxLinkTag : EntSchema("partial_idx_link_tags", clientName = "partialIdxLinkTags") {
    override val id = EntId.long()
}
private class PartialIdxLinkPostTag : EntSchema("partial_idx_link_post_tags", clientName = "partialIdxLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<PartialIdxLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<PartialIdxLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_partial_link_post_tags_post_tag", post.fk, tag.fk).unique().where("post_id > 0")
}

// Junction with the unique index in the wrong order (violates rule 6).
private class ReverseOrderIdxLinkPost : EntSchema("rev_idx_link_posts", clientName = "reverseOrderIdxLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<ReverseOrderIdxLinkTag>()
        .throughLink<ReverseOrderIdxLinkPostTag>(ReverseOrderIdxLinkPostTag::post, ReverseOrderIdxLinkPostTag::tag)
}
private class ReverseOrderIdxLinkTag : EntSchema("rev_idx_link_tags", clientName = "reverseOrderIdxLinkTags") {
    override val id = EntId.long()
}
private class ReverseOrderIdxLinkPostTag : EntSchema("rev_idx_link_post_tags", clientName = "reverseOrderIdxLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<ReverseOrderIdxLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<ReverseOrderIdxLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    // (tag_id, post_id) instead of (post_id, tag_id).
    val pair = index("idx_rev_link_post_tags_tag_post", tag.fk, post.fk).unique()
}

// Junction with a third belongsTo beyond sourceEdge/targetEdge
// (violates rule 1a — adds an FK column the helpers would not populate).
// Mirrors a multi-tenant link table where the schema author tried to
// attach a `tenant` edge to the junction.
private class TenantLink : EntSchema("tenant_link_orgs", clientName = "tenantLinks") {
    override val id = EntId.long()
}
private class TenantedLinkPost : EntSchema("tenanted_link_posts", clientName = "tenantedLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<TenantedLinkTag>()
        .throughLink<TenantedLinkPostTag>(TenantedLinkPostTag::post, TenantedLinkPostTag::tag)
}
private class TenantedLinkTag : EntSchema("tenanted_link_tags", clientName = "tenantedLinkTags") {
    override val id = EntId.long()
}
private class TenantedLinkPostTag : EntSchema("tenanted_link_post_tags", clientName = "tenantedLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<TenantedLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<TenantedLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val tenant by belongsTo<TenantLink>("tenant_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_tenanted_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

// Same shape but with `.field(handle)` on the extra belongsTo, to prove
// the check catches the field-backed case where `scalarFields()`
// silently filters out the third FK's backing column.
private class FieldBackedTenantedLinkPost : EntSchema("fb_tenanted_link_posts", clientName = "fieldBackedTenantedLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<FieldBackedTenantedLinkTag>()
        .throughLink<FieldBackedTenantedLinkPostTag>(
            FieldBackedTenantedLinkPostTag::post, FieldBackedTenantedLinkPostTag::tag,
        )
}
private class FieldBackedTenantedLinkTag : EntSchema("fb_tenanted_link_tags", clientName = "fieldBackedTenantedLinkTags") {
    override val id = EntId.long()
}
private class FieldBackedTenantedLinkPostTag : EntSchema("fb_tenanted_link_post_tags", clientName = "fieldBackedTenantedLinkPostTags") {
    override val id = EntId.long()
    val postIdCol by long("post_id_col")
    val tagIdCol by long("tag_id_col")
    val tenantIdCol by long("tenant_id_col")
    val post by belongsTo<FieldBackedTenantedLinkPost>("post_id_col")
        .field(postIdCol).onDelete(OnDelete.CASCADE)
    val tag by belongsTo<FieldBackedTenantedLinkTag>("tag_id_col")
        .field(tagIdCol).onDelete(OnDelete.CASCADE)
    val tenant by belongsTo<TenantLink>("tenant_id_col")
        .field(tenantIdCol).onDelete(OnDelete.CASCADE)
    val pair = index("idx_fb_tenanted_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

// Junction whose source belongsTo declares `.uniqueIndex()` (violates rule 4a).
private class UniqueEdgeLinkPost : EntSchema("uniq_edge_link_posts", clientName = "uniqueEdgeLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<UniqueEdgeLinkTag>()
        .throughLink<UniqueEdgeLinkPostTag>(UniqueEdgeLinkPostTag::post, UniqueEdgeLinkPostTag::tag)
}
private class UniqueEdgeLinkTag : EntSchema("uniq_edge_link_tags", clientName = "uniqueEdgeLinkTags") {
    override val id = EntId.long()
}
private class UniqueEdgeLinkPostTag : EntSchema("uniq_edge_link_post_tags", clientName = "uniqueEdgeLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<UniqueEdgeLinkPost>("post_id").uniqueIndex().onDelete(OnDelete.CASCADE)
    val tag by belongsTo<UniqueEdgeLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_uniq_edge_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

// Junction with an extra unique single-column index on a junction FK
// (violates rule 6a). The required composite is also present so we
// exercise the new rule, not Rule 6's missing-composite path.
private class UniqueSingleIdxLinkPost : EntSchema("uniq_single_idx_link_posts", clientName = "uniqueSingleIdxLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<UniqueSingleIdxLinkTag>()
        .throughLink<UniqueSingleIdxLinkPostTag>(UniqueSingleIdxLinkPostTag::post, UniqueSingleIdxLinkPostTag::tag)
}
private class UniqueSingleIdxLinkTag : EntSchema("uniq_single_idx_link_tags", clientName = "uniqueSingleIdxLinkTags") {
    override val id = EntId.long()
}
private class UniqueSingleIdxLinkPostTag : EntSchema("uniq_single_idx_link_post_tags", clientName = "uniqueSingleIdxLinkPostTags") {
    override val id = EntId.long()
    val post by belongsTo<UniqueSingleIdxLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<UniqueSingleIdxLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_uniq_single_idx_link_post_tags_post_tag", post.fk, tag.fk).unique()
    val byPost = index("idx_uniq_single_idx_link_post_tags_post", post.fk).unique()
}

// Junction with EXPLICIT id strategy (violates rule 5).
private class ExplicitIdLinkPost : EntSchema("explicit_id_link_posts", clientName = "explicitIdLinkPosts") {
    override val id = EntId.long()
    val tags by manyToMany<ExplicitIdLinkTag>()
        .throughLink<ExplicitIdLinkPostTag>(ExplicitIdLinkPostTag::post, ExplicitIdLinkPostTag::tag)
}
private class ExplicitIdLinkTag : EntSchema("explicit_id_link_tags", clientName = "explicitIdLinkTags") {
    override val id = EntId.long()
}
private class ExplicitIdLinkPostTag : EntSchema("explicit_id_link_post_tags", clientName = "explicitIdLinkPostTags") {
    override val id = EntId.string() // explicit caller-provided id
    val post by belongsTo<ExplicitIdLinkPost>("post_id").onDelete(OnDelete.CASCADE)
    val tag by belongsTo<ExplicitIdLinkTag>("tag_id").onDelete(OnDelete.CASCADE)
    val pair = index("idx_explicit_id_link_post_tags_post_tag", post.fk, tag.fk).unique()
}

class EdgeCodegenTest {

    private fun createResolution(
        schemaName: String,
        schema: EntSchema,
        schemaNames: Map<EntSchema, String>,
    ): String = CreateGenerator("com.example.ent")
        .buildResolveFunction(schemaName, schema, schemaNames)
        .toString()

    private fun createRequiredInputViolations(
        schemaName: String,
        schema: EntSchema,
        schemaNames: Map<EntSchema, String>,
    ): String = CreateGenerator("com.example.ent")
        .buildRequiredInputViolationsFunction(schemaName, schema, schemaNames)
        .toString()

    private fun createAllSchemas(): Triple<
        List<EntSchema>,
        Map<EntSchema, String>,
        Map<String, EntSchema>
    > {
        val owner = Owner()
        val pet = Pet()
        val requiredPet = RequiredPet()
        val team = Team()
        val teamMember = TeamMember()
        val person = Person()
        val friendship = Friendship()
        val project = Project()
        val projectAssignment = ProjectAssignment()

        val all: List<EntSchema> = listOf(owner, pet, requiredPet, team, teamMember, person, friendship, project, projectAssignment)
        finalize(*all.toTypedArray())

        val names: Map<EntSchema, String> = mapOf(
            owner to "Owner",
            pet to "Pet",
            requiredPet to "RequiredPet",
            team to "Team",
            teamMember to "TeamMember",
            person to "Person",
            friendship to "Friendship",
            project to "Project",
            projectAssignment to "ProjectAssignment",
        )
        val byName: Map<String, EntSchema> = names.entries.associate { (k, v) -> v to k }
        return Triple(all, names, byName)
    }

    @Test
    fun `entity gets nullable FK property for optional unique edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("val ownerId: Long?")) { "Should add nullable ownerId FK\n$output" }
    }

    @Test
    fun `entity gets non-null FK property for required unique edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()

        assert(output.contains("val ownerId: Long,") || output.contains("val ownerId: Long\n")) {
            "Should add non-null ownerId FK\n$output"
        }
    }

    @Test
    fun `create draft gets FK property without entity setter for unique edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = CreateGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("var ownerId: Long?")) {
            "Should have ownerId: Long? property\n$output"
        }
        assert(!output.contains("var owner: Owner?")) {
            "Must not have owner: Owner? entity setter (removed in to-one FK behavior)\n$output"
        }
        assert(!output.contains("ownerId = value?.id")) {
            "Must not synthesize an owner-setter body that writes ownerId\n$output"
        }
    }

    @Test
    fun `create validates required edge before resolution`() {
        val (_, names, byName) = createAllSchemas()
        val output = createRequiredInputViolations("RequiredPet", byName["RequiredPet"]!!, names)

        assert(output.contains("\"ownerId is required\"")) {
            "Should validate the required edge before resolving the draft\n$output"
        }
    }

    @Test
    fun `update builder gets FK property without entity setter for unique edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("var ownerId: Long?")) {
            "Should have ownerId: Long? property\n$output"
        }
        assert(!output.contains("var owner: Owner?")) {
            "Must not have owner: Owner? entity setter (removed in to-one FK behavior)\n$output"
        }
    }

    @Test
    fun `update builder save lowers edge FK dirty tracking to FieldPatch`() {
        val (_, names, byName) = createAllSchemas()
        val output = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names).toString()

        // Optional edge FK: Set(this.ownerId) — Set(null) is an explicit clear.
        assert(
            output.contains(
                "ownerId = if (\"ownerId\" in dirtyFields) FieldPatch.Set(this.ownerId) else FieldPatch.Unset",
            ),
        ) {
            "Optional edge FK should lower to FieldPatch.Set(value) / Unset\n$output"
        }
        // Candidate folds effective patch over the loaded entity.
        assert(output.contains("ownerId = effectivePatch.ownerId.orElse(before.ownerId)")) {
            "Candidate should fold effective patch over entity for edge FKs via orElse(...)\n$output"
        }
    }

    @Test
    fun `update builder edge FK setter tracks dirty state`() {
        val (_, names, byName) = createAllSchemas()
        val output = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("dirtyFields.add(\"ownerId\")")) {
            "Setting ownerId should add to dirtyFields\n$output"
        }
    }

    @Test
    fun `create draft required FK getter throws until assigned`() {
        val (_, names, byName) = createAllSchemas()
        val output = CreateGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")

        assert(output.contains("var ownerId: Long ")) {
            "Required create-draft FKs use non-null public types\n$output"
        }
        assert(output.contains("checkNotNull(_ownerIdStaging) { \"ownerId is not set in this create\" }")) { output }
    }

    @Test
    fun `create draft nullable FK getter returns null on unassigned read`() {
        val (_, names, byName) = createAllSchemas()
        val output = CreateGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")

        // On create drafts for nullable relationships, reading
        // the FK before assignment returns `null`. No custom getter is
        // generated; default-null property behavior is correct.
        assert(!output.contains("get() = field ?: throw IllegalStateException(\"ownerId is required\")")) {
            "Nullable Create FK should not have a throw-on-unassigned getter\n$output"
        }
    }

    @Test
    fun `uncommented generated FK properties omit framework KDoc`() {
        val (_, names, byName) = createAllSchemas()

        val entityOutput = EntityGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()
        assert(!entityOutput.contains("/**")) {
            "Entity FK property should not carry framework KDoc\n$entityOutput"
        }

        val createOutput = CreateGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()
        assert(!createOutput.contains("/**")) {
            "Create builder FK property should not carry framework KDoc\n$createOutput"
        }

        val updateOutput = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()
        assert(!updateOutput.contains("/**")) {
            "Update builder FK property should not carry framework KDoc\n$updateOutput"
        }

        val mutationOutput = MutationGenerator("com.example.ent", TEST_VIEWER)
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()
        assert(!mutationOutput.contains("FK to")) {
            "Hook-state FK property should not invent framework KDoc\n$mutationOutput"
        }
    }

    @Test
    fun `field-backed FK comment propagates as KDoc on entity Create Update and Mutation`() {
        val parent = CommentedFkParent()
        val child = CommentedFkChild()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "CommentedFkParent", child to "CommentedFkChild")

        val entityOutput = EntityGenerator("com.example.ent").generate("CommentedFkChild", child, names).toString()
        assert(entityOutput.contains("FK to the owning user")) {
            "Entity FK property should pick up the backing field's comment as KDoc\n$entityOutput"
        }

        val createOutput = CreateGenerator("com.example.ent").generate("CommentedFkChild", child, names).toString()
        assert(createOutput.contains("FK to the owning user")) {
            "Create builder FK property should pick up the backing field's comment as KDoc\n$createOutput"
        }

        val updateOutput = UpdateGenerator("com.example.ent", TEST_VIEWER).generate("CommentedFkChild", child, names).toString()
        assert(updateOutput.contains("FK to the owning user")) {
            "Update builder FK property should pick up the backing field's comment as KDoc\n$updateOutput"
        }

        val mutationOutput = MutationGenerator("com.example.ent", TEST_VIEWER).generate("CommentedFkChild", child, names).toString()
        assert(mutationOutput.contains("FK to the owning user")) {
            "Mutation interface FK property should pick up the backing field's comment as KDoc\n$mutationOutput"
        }
    }

    @Test
    fun `implicit FK comment propagates from edge to KDoc`() {
        val parent = CommentedFkParent()
        val child = ImplicitCommentedFkChild()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "CommentedFkParent", child to "ImplicitCommentedFkChild")

        val entityOutput = EntityGenerator("com.example.ent")
            .generate("ImplicitCommentedFkChild", child, names).toString()
        assert(entityOutput.contains("Owner of this row")) {
            "Implicit FK should pick up the edge's .comment(...) as KDoc\n$entityOutput"
        }
    }

    @Test
    fun `entity toString redacts sensitive field-backed FK values`() {
        val parent = SensitiveFkParent()
        val child = SensitiveFkChild()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "SensitiveFkParent", child to "SensitiveFkChild")
        val output = EntityGenerator("com.example.ent")
            .generate("SensitiveFkChild", child, names).toString()

        // A custom toString must be emitted (since at least one field
        // or FK is sensitive). The FK value must be `***`, not the
        // raw `${ownerId}`.
        assert(output.contains("override fun toString()")) {
            "EntityGenerator should emit a custom toString when any field/FK is sensitive\n$output"
        }
        assert(output.contains("ownerId=***")) {
            "Sensitive field-backed FK should be redacted as `ownerId=***` in toString\n$output"
        }
        assert(!output.contains("ownerId=\${ownerId}") && !output.contains("ownerId=\$ownerId")) {
            "Sensitive FK must not leak via the unredacted interpolation\n$output"
        }
    }

    @Test
    fun `immutable field-backed FK is writable on Create but absent from Update`() {
        val parent = ImmutableFkParent()
        val child = ImmutableFkChild()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "ImmutableFkParent", child to "ImmutableFkChild")

        val createOutput = CreateGenerator("com.example.ent")
            .generate("ImmutableFkChild", child, names).toString()
        // Create still exposes the FK so callers can set it on insert.
        assert(createOutput.contains("var ownerId: Long\n")) {
            "Create should still expose the immutable FK on its draft\n$createOutput"
        }

        val updateOutput = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("ImmutableFkChild", child, names).toString()
        // Update must not expose the FK at all — no setter, no staging,
        // no patch entry, no values-map line.
        assert(!updateOutput.contains("override var ownerId")) {
            "Update must not expose an ownerId setter for an immutable FK\n$updateOutput"
        }
        assert(!updateOutput.contains("_ownerIdStaging")) {
            "Update must not declare a staging field for an immutable FK\n$updateOutput"
        }
        assert(!updateOutput.contains("dirtyFields.add(\"ownerId\")")) {
            "Update must not have a setter that marks an immutable FK dirty\n$updateOutput"
        }
        assert(!updateOutput.contains("unsetOwnerId")) {
            "UpdateMutationView adapter must not emit unsetOwnerId() for an immutable FK\n$updateOutput"
        }
        // Candidate construction still carries the FK value, sourced
        // from the loaded entity rather than the (absent) effective patch.
        assert(updateOutput.contains("ownerId = before.ownerId")) {
            "Candidate should pull immutable FK directly from the loaded entity\n$updateOutput"
        }
    }

    @Test
    fun `immutable field-backed FK appears only in create hook state`() {
        val parent = ImmutableFkParent()
        val child = ImmutableFkChild()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "ImmutableFkParent", child to "ImmutableFkChild")

        val privacyOutput = PrivacyGenerator("com.example.ent", TEST_VIEWER)
            .generate("ImmutableFkChild", child, names).toString()
        // UpdatePatch must not carry a slot for the immutable FK.
        assert(!privacyOutput.contains("ownerId: FieldPatch")) {
            "UpdatePatch must not include an FK slot for immutable FKs\n$privacyOutput"
        }

        val stateFiles = MutationGenerator("com.example.ent", TEST_VIEWER)
            .generate("ImmutableFkChild", child, names).associateBy { it.name }
        assert(stateFiles.getValue("ImmutableFkChildBeforeCreateState").toString().contains("ownerId: FieldPatch"))
        assert(!stateFiles.getValue("ImmutableFkChildBeforeSaveState").toString().contains("ownerId: FieldPatch"))
        assert(!stateFiles.getValue("ImmutableFkChildBeforeUpdateState").toString().contains("ownerId: FieldPatch"))
    }

    @Test
    fun `codegen rejects required edge backed by nullable field`() {
        val parent = NullabilityMismatchParent()
        val child = RequiredEdgeNullableFieldChild()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val err = assertFailsWith<IllegalStateException> {
            columnMetadataFor(child, names)
        }
        assertContains(err.message!!, "is required but")
        assertContains(err.message!!, "is nullable")
    }

    @Test
    fun `codegen rejects nullable edge backed by non-null field`() {
        val parent = NullabilityMismatchParent()
        val child = NullableEdgeNonNullFieldChild()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val err = assertFailsWith<IllegalStateException> {
            columnMetadataFor(child, names)
        }
        // Symmetric to the required+nullable case: a nullable edge
        // must have a nullable backing column (by contract).
        assertContains(err.message!!, "is nullable but")
        assertContains(err.message!!, "is non-null")
    }

    @Test
    fun `create operation receives generated immutable hook state converter`() {
        val (_, names, byName) = createAllSchemas()
        val output = entkt.codegen.client.RepoGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")

        val converter = entkt.codegen.mutation.CreateConverterGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")
        assert(converter.contains("internal class PetCreateConverter"))
        assert(converter.contains("CreateMutationHookStateConverter<AppViewer, PetCreateDraft, Pet, PetBeforeSaveState, PetBeforeCreateState>"))
        assert(converter.contains("CreateMutationConverter<PetCreateDraft, PetWriteCandidate, Pet, PetBeforeCreateState>"))
        assert(output.contains("converter = PetCreateConverter(driver, client.hookClientScopeForInternalUse)")) {
            "the repo should construct its schema-specific converter\n$output"
        }
        assert(!converter.contains("toPreparationDraft") && !converter.contains("PetCreateDraft()"))
        assert(!output.contains("::requiredInputViolations") && !output.contains("::resolve") && !output.contains("fun resolve("))
        assert(
            output.contains("beforeSave = configuredHooks.beforeSave.hooks,") &&
                output.contains("beforeCreate = configuredHooks.beforeCreate.hooks,"),
        )
        assert(output.contains("createOperations = buildCreateOperations(")) {
            "the runtime factory should construct the operation with its evaluators\n$output"
        }
        assert(!output.contains("MutationLifecycle"))
        assert(!output.contains("CreateMutationSpec") && !output.contains("private class CreateHookStateConverter")) {
            "CREATE should not call back into repository-owned conversion methods\n$output"
        }
        assert(!output.contains("createDenialReasons =") && !output.contains("validationViolations =") && !output.contains("loadDenials =")) {
            "the create specification should not contain already-evaluated rule callbacks\n$output"
        }
        assert(!output.contains("CreateMutationDelegate")) {
            "lifecycle execution should use the runtime specification\n$output"
        }
    }

    @Test
    fun `MutationGenerator emits separate immutable lifecycle state files`() {
        val (_, names, byName) = createAllSchemas()
        val files = MutationGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names)
        val output = files.joinToString("\n").replace("\\s+".toRegex(), " ")

        assertEquals(
            setOf("PetBeforeSaveState", "PetBeforeCreateState", "PetBeforeUpdateState"),
            files.map { it.name }.toSet(),
        )
        assert(output.contains("class PetBeforeCreateState"))
        assert(output.contains("fun setName("))
        assert(output.contains("class PetBeforeUpdateState"))
        assert(!output.contains("MutationView"))
    }

    @Test
    fun `create applies default to required field-backed FK when unset`() {
        val parent = DefaultedFkParent()
        val child = RequiredFkWithDefaultChild()
        finalize(parent, child)
        val names = mapOf(parent to "DefaultedFkParent", child to "RequiredFkWithDefaultChild")
        val output = createResolution("RequiredFkWithDefaultChild", child, names)
            .replace("\\s+".toRegex(), " ")

        // Save body reads staging directly so unset falls back to the
        // default instead of throwing via the public non-null getter.
        assert(output.contains("if (state.ownerId is entkt.runtime.mutation.FieldPatch.Set) checkNotNull(state.ownerId.value)")) {
            "Required field-backed FK should distinguish explicit assignment from omission\n$output"
        }
        assert(output.contains("else 42")) { output }
    }

    @Test
    fun `create applies explicit-null-wins for nullable field-backed FK with default`() {
        val parent = DefaultedFkParent()
        val child = NullableFkWithDefaultChild()
        finalize(parent, child)
        val names = mapOf(parent to "DefaultedFkParent", child to "NullableFkWithDefaultChild")
        val draftOutput = CreateGenerator("com.example.ent")
            .generate("NullableFkWithDefaultChild", child, names).toString()
            .replace("\\s+".toRegex(), " ")
        val output = createResolution("NullableFkWithDefaultChild", child, names)
            .replace("\\s+".toRegex(), " ")

        // The draft records assignment through the canonical column token.
        // Resolution uses that state to distinguish untouched (default fires)
        // from explicit null (default suppressed).
        assert(draftOutput.contains("assignedFields.mark(NullableFkWithDefaultChild.ownerId)")) {
            "The canonical column token should record every write, including null\n$draftOutput"
        }
        assert(output.contains("if (state.ownerId is entkt.runtime.mutation.FieldPatch.Set) state.ownerId.value else 42")) {
            "Resolution should consult assignment state, not value shape\n$output"
        }
    }

    @Test
    fun `create draft applies required-FK semantics to field-backed FKs`() {
        val (_, names, byName) = createAllSchemas()
        val output = CreateGenerator("com.example.ent")
            .generate("TeamMember", byName["TeamMember"]!!, names).toString()

        // TeamMember has `val teamId = int("team_id"); val team =
        // belongsTo<Team>("team_id").field(teamId)`. A
        assert(output.contains("var teamId: Int\n")) {
            "Required field-backed FKs should use non-null public types\n$output"
        }
        assert(output.contains("assignedFields.mark(TeamMember.teamId)")) { output }
    }

    @Test
    fun `update builder applies required-FK semantics to field-backed FKs`() {
        val (_, names, byName) = createAllSchemas()
        val output = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("TeamMember", byName["TeamMember"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")

        assert(output.contains("var teamId: Int ")) {
            "Field-backed required FK should be non-null typed on Update builder\n$output"
        }
        assert(output.contains("private var _teamIdStaging: Int?")) {
            "Field-backed required FK should have a private staging field on Update\n$output"
        }
        assert(output.contains("requireNotNull(value) { \"teamId is required\" }")) {
            "Field-backed required FK should requireNotNull at setter entry on Update\n$output"
        }
    }

    @Test
    fun `create save returns validation Failed for missing required FK`() {
        val (_, names, byName) = createAllSchemas()
        val output = createRequiredInputViolations("RequiredPet", byName["RequiredPet"]!!, names)
            .replace("\\s+".toRegex(), " ")

        // RequiredPet has `val owner = belongsTo<Owner>("owner_id")` (no
        // .field(...), no default). The repo must report the missing
        // input before resolution so the runtime executor maps it to a
        // typed mutation result.
        assert(
            output.contains(
                "if (state.ownerId.entkt.runtime.mutation.orElse(null) == null) return listOf(entkt.runtime.result.ValidationViolation(\"ownerId is required\", field = \"ownerId\"))",
            ),
        ) {
            "Required FK without default should fail required-input validation\n$output"
        }
    }

    @Test
    fun `create draft required FK property is non-null typed`() {
        val (_, names, byName) = createAllSchemas()
        val output = CreateGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()

        assert(output.contains("var ownerId: Long\n")) {
            "Required create-draft FK should reject null assignments\n$output"
        }
    }

    @Test
    fun `update builder required FK property is non-null typed`() {
        val (_, names, byName) = createAllSchemas()
        val output = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()

        assert(output.contains("var ownerId: Long\n")) {
            "Required Update FK property should be non-null typed (Long, not Long?)\n$output"
        }
        assert(output.contains("private var _ownerIdStaging: Long?")) {
            "Required Update FK should have a private nullable staging field\n$output"
        }
    }

    @Test
    fun `create draft required FK setter records assignment`() {
        val (_, names, byName) = createAllSchemas()
        val output = CreateGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")

        assert(output.contains("assignedFields.mark(RequiredPet.ownerId)")) {
            "Required FK assignment should be recorded for resolution\n$output"
        }
        assert(!output.contains("requireNotNull(value)")) { output }
    }

    @Test
    fun `update builder required FK setter rejects null at entry`() {
        val (_, names, byName) = createAllSchemas()
        val output = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")

        // Same defensive entry-time check on the update builder so
        // hooks/DSL writes go through the requireNotNull guard.
        assert(output.contains("requireNotNull(value) { \"ownerId is required\" }")) {
            "Required FK setter should requireNotNull at entry on update builder\n$output"
        }
    }

    @Test
    fun `update builder edge FK getter throws on untouched read`() {
        val (_, names, byName) = createAllSchemas()
        val output = UpdateGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names).toString()
            .replace("\\s+".toRegex(), " ")

        // Reading an untouched edge FK on the update builder must throw
        // (by contract) — a default-null getter would conflate Unset and
        // explicit Set(null) for nullable FKs. Hooks receive an immutable
        // state with a FieldPatch entry instead.
        assert(
            output.contains(
                "get() { if (\"ownerId\" !in dirtyFields) throw IllegalStateException(\"ownerId is not set in this update\") return field }",
            ),
        ) {
            "Edge FK getter must throw when the property is not in dirtyFields\n$output"
        }
    }

    @Test
    fun `entity emits nullable column ref for optional unique edge FK`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("val ownerId: NullableIntegralColumn<Pet, Long>")) {
            "Should declare ownerId as NullableIntegralColumn<Pet, Long>\n$output"
        }
        assert(output.contains("NullableIntegralColumn<Pet, Long>(\"owner_id\")")) {
            "Should emit NullableIntegralColumn<Pet, Long>(\"owner_id\") initializer\n$output"
        }
    }

    @Test
    fun `entity emits non-null column ref for required unique edge FK`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()

        assert(output.contains("val ownerId: IntegralColumn<RequiredPet, Long>")) {
            "Should declare ownerId as IntegralColumn<RequiredPet, Long>\n$output"
        }
        assert(output.contains("IntegralColumn<RequiredPet, Long>(\"owner_id\")")) {
            "Should emit IntegralColumn<RequiredPet, Long>(\"owner_id\") initializer\n$output"
        }
    }

    // ---------- Foreign key references in generated SCHEMA ----------

    @Test
    fun `generated SCHEMA includes ForeignKeyRef for edge FK columns`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("ForeignKeyRef")) {
            "Should emit ForeignKeyRef for the owner_id FK column\n$output"
        }
        assert(output.contains("targetTableName = \"owners\"")) {
            "Should reference the owners table\n$output"
        }
        assert(output.contains("targetColumnName = \"id\"")) {
            "Should reference the id column\n$output"
        }
    }

    @Test
    fun `non-FK columns do not get ForeignKeyRef`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Owner", byName["Owner"]!!, names).toString()

        assert(!output.contains("ForeignKeyRef")) {
            "Owner has no FK columns -- should not emit ForeignKeyRef\n$output"
        }
    }

    // ---------- EdgeRef emission ----------

    @Test
    fun `entity emits EdgeRef on the companion for to-many edges`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Owner", byName["Owner"]!!, names).toString().replace("\\s+".toRegex(), " ")

        assert(output.contains("import entkt.query.EdgeRef")) {
            "Should import EdgeRef\n$output"
        }
        assert(output.contains("val pets: EdgeRef<Owner, Pet, PetQueryScope> = EdgeRef(\"pets\") { PetQueryScope(NoopDriver) }")) {
            "Should emit EdgeRef<Owner, Pet, PetQueryScope> for the pets edge\n$output"
        }
    }

    @Test
    fun `entity emits EdgeRef on the companion for from-side unique edges`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString().replace("\\s+".toRegex(), " ")

        assert(output.contains("val owner: EdgeRef<Pet, Owner, OwnerQueryScope> = EdgeRef(\"owner\") { OwnerQueryScope(NoopDriver) }")) {
            "Should emit EdgeRef<Pet, Owner, OwnerQueryScope> for the owner edge\n$output"
        }
        // The FK column ref still lives next to it
        assert(output.contains("val ownerId: NullableIntegralColumn<Pet, Long>")) {
            "FK column ref should coexist with the EdgeRef\n$output"
        }
    }

    // ---------- Traversal methods ----------

    @Test
    fun `query gets traversal method for paired to-many edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = QueryGenerator("com.example.ent", TEST_VIEWER)
            .generate("Owner", byName["Owner"]!!, names).toString()

        // Traversal methods take the same defaulted receiver block as
        // repository / index `query { ... }` helpers.
        assert(output.contains("fun queryPets(block: PetQueryScope.() -> Unit = {}): PetQuery")) {
            "Should generate traversal queryPets(block: PetQueryScope.() -> Unit = {})\n$output"
        }
        assert(output.contains("traversalQuery(OwnerPetsEdgeDescriptor,")) {
            "Traversal should capture the complete immutable source query\n$output"
        }
        assert(
            output.contains(
                "traversalQuery(OwnerPetsEdgeDescriptor, \"queryPets()\")",
            ),
        ) {
            "Traversal should pass its typed edge and source tree to runtime\n$output"
        }
        assert(!output.contains("TraversalSourceShape(")) {
            "runtime preparation should lower the recursive source shape\n$output"
        }
    }

    @Test
    fun `query gets traversal method on the from-side too`() {
        val (_, names, byName) = createAllSchemas()
        val output = QueryGenerator("com.example.ent", TEST_VIEWER)
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("fun queryOwner(block: OwnerQueryScope.() -> Unit = {}): OwnerQuery")) {
            "Should generate traversal queryOwner(block: OwnerQueryScope.() -> Unit = {})\n$output"
        }
        assert(
            output.contains(
                "traversalQuery(PetOwnerEdgeDescriptor, \"queryOwner()\")",
            ),
        ) {
            "from-side traversal should pass its typed recursive source to runtime\n$output"
        }
    }

    @Test
    fun `does not emit traversal when the inverse edge cannot be resolved`() {
        val (_, names, byName) = createAllSchemas()
        val output = QueryGenerator("com.example.ent", TEST_VIEWER)
            .generate("Owner", byName["Owner"]!!, names).toString()

        assert(!output.contains("queryRequiredPets")) {
            "Should not emit traversal when there's no matching back-edge\n$output"
        }
    }

    // NOTE: The old test "bad ref value fails at codegen time" has been removed
    // because the typed builder API's .inverse() now prevents bad ref values at
    // compile time. The ref field on BelongsTo edges is set by the framework from
    // the KProperty1 reference, so a bad ref is no longer possible.

    @Test
    fun `ambiguous ref aliases on target fail at codegen time`() {
        val user = AmbigUserSchema()
        val post = AmbigPostSchema()
        finalize(user, post)
        val names = mapOf<EntSchema, String>(user to "User", post to "Post")
        val error = assertFailsWith<IllegalStateException> {
            QueryGenerator("com.example.ent", TEST_VIEWER).generate("User", user, names)
        }
        assert(error.message!!.contains("ambiguous")) {
            "Error should mention ambiguity\n${error.message}"
        }
    }

    // ---------- M2M edge codegen ----------

    @Test
    fun `entity emits EdgeRef for M2M edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Team", byName["Team"]!!, names).toString().replace("\\s+".toRegex(), " ")

        assert(output.contains("val members: EdgeRef<Team, Pet, PetQueryScope> = EdgeRef(\"members\") { PetQueryScope(NoopDriver) }")) {
            "Should emit EdgeRef<Team, Pet, PetQueryScope> for M2M members edge\n$output"
        }
    }

    @Test
    fun `M2M edge does not produce FK on source entity`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Team", byName["Team"]!!, names).toString()

        assert(!output.contains("membersId")) {
            "M2M edge should not produce an FK property on the source\n$output"
        }
    }

    @Test
    fun `generated SCHEMA includes junction metadata for M2M edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Team", byName["Team"]!!, names).toString()

        assert(output.contains("junctionTable")) {
            "Should include junction metadata in SCHEMA\n$output"
        }
        assert(output.contains("\"team_members\"")) {
            "Junction table should be the TeamMember table name\n$output"
        }
    }

    @Test
    fun `M2M target schema does not synthesize reverse edge metadata`() {
        // M2M schema modeling (post-revert): no auto-synthesized reverse-edge entries
        // on the target's SCHEMA.edgeNameToEdgeMetadata. Bidirectional traversal needs an
        // explicit declaration on the opposite schema.
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(!output.contains("\"teams_members\"")) {
            "Pet SCHEMA should not contain a synthesized reverse 'teams_members' entry\n$output"
        }
    }

    @Test
    fun `query M2M traversal lowers to HasM2MEdgeFromShape against source schema`() {
        // queryMembers() on TeamQuery walks back through the junction
        // using the source-side forward-edge metadata, via a
        // HasM2MEdgeFromShape predicate embedding the source shape
        // and naming the forward edge ("members"). No reverse-edge
        // name on Pet's SCHEMA is referenced.
        val (_, names, byName) = createAllSchemas()
        val output = QueryGenerator("com.example.ent", TEST_VIEWER)
            .generate("Team", byName["Team"]!!, names).toString()

        assert(output.contains("fun queryMembers(block: PetQueryScope.() -> Unit = {}): PetQuery")) {
            "Should generate M2M traversal queryMembers(block: PetQueryScope.() -> Unit = {})\n$output"
        }
        assert(
            output.contains(
                "traversalQuery(TeamMembersEdgeDescriptor, \"queryMembers()\")",
            ),
        ) {
            "M2M traversal should preserve its typed source relationship for runtime lowering\n$output"
        }
        assert(!output.contains("HasM2MEdgeFromShape")) {
            "generated traversal methods should not own M2M lowering\n$output"
        }
    }

    // ---------- Edges inner data class ----------

    @Test
    fun `entity Edges class has EdgeState nullable entity for to-one edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString()

        assert(output.contains("data class Edges")) {
            "Should generate inner Edges class\n$output"
        }
        assert(output.contains("val owner: EdgeState<Owner?> = EdgeState.Unloaded")) {
            "To-one edge should produce an EdgeState property over a nullable target\n$output"
        }
    }

    @Test
    fun `entity Edges class has EdgeState list for to-many edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Owner", byName["Owner"]!!, names).toString()

        assert(output.contains("val pets: EdgeState<List<Pet>> = EdgeState.Unloaded")) {
            "To-many edge should produce an EdgeState list property\n$output"
        }
    }

    @Test
    fun `entity Edges class has EdgeState list for M2M edge`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Team", byName["Team"]!!, names).toString()

        assert(output.contains("val members: EdgeState<List<Pet>> = EdgeState.Unloaded")) {
            "M2M edge should produce an EdgeState list property\n$output"
        }
    }

    @Test
    fun `entity Edges class is EdgeState of nullable target even for a required FK belongsTo`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("RequiredPet", byName["RequiredPet"]!!, names).toString()

        // A required FK guarantees the row names a target, not that the
        // eager subquery returns it — the Loaded value stays nullable.
        assert(output.contains("val owner: EdgeState<Owner?> = EdgeState.Unloaded")) {
            "Required-FK belongsTo should still produce EdgeState<Owner?>\n$output"
        }
    }


    // ---------- Configuration-only edge selection ----------

    @Test
    fun `scopes generate typed edge handles for every relationship cardinality`() {
        val (_, names, byName) = createAllSchemas()
        for ((schema, target, edge) in listOf(
            Triple("Owner", "Pet", "Pets"),
            Triple("Pet", "Owner", "Owner"),
            Triple("Team", "Pet", "Members"),
        )) {
            val output = QueryScopeGenerator("com.example.ent")
                .generate(schema, byName[schema]!!, names).toString().replace("\\s+".toRegex(), " ")
            assert(output.contains(
                "load$edge(block: ${target}QueryScope.() -> Unit = {}): EdgeLoad<${schema}QueryScope>",
            )) { output }
            assert(output.contains(
                "loadEdge(${schema}${edge}EdgeDescriptor, ${target}QueryScope(driver, client), block)",
            )) { output }
            assert(output.contains("@JvmOverloads public fun load$edge(")) { output }
            for (algorithm in listOf("eager", "if (", "try {", "return object", "fun all(", "fun firstOrNull(")) {
                assert(!output.contains(algorithm)) { output }
            }
        }
    }

    @Test
    fun `completed queries have no mutable selected-edge fields or load methods`() {
        val (_, names, byName) = createAllSchemas()
        for (schemaName in listOf("Owner", "Pet", "Team")) {
            val output = QueryGenerator("com.example.ent", TEST_VIEWER)
                .generate(schemaName, byName[schemaName]!!, names).toString()
            assert(!Regex("fun (with|load)[A-Z]").containsMatchIn(output)) { output }
            assert(!output.contains("eager")) { output }
            assert(!output.contains("private var")) { output }
        }
    }

    // ---------- Self-referential M2M ----------

    @Test
    fun `self-referential M2M resolves distinct source and target FKs`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Person", byName["Person"]!!, names).toString().replace("\\s+".toRegex(), " ")

        assert(output.contains("junctionSourceColumnName = \"person_id\"")) {
            "Source FK should be person_id\n$output"
        }
        assert(output.contains("junctionTargetColumnName = \"friend_id\"")) {
            "Target FK should be friend_id (not person_id again)\n$output"
        }
    }

    @Test
    fun `generated SCHEMA writes a foreign-key edge as Direct and a many-to-many edge as Junction`() {
        val (_, names, byName) = createAllSchemas()
        val pet = EntityGenerator("com.example.ent")
            .generate("Pet", byName["Pet"]!!, names).toString().replace("\\s+".toRegex(), " ")
        val person = EntityGenerator("com.example.ent")
            .generate("Person", byName["Person"]!!, names).toString().replace("\\s+".toRegex(), " ")

        assertContains(
            pet,
            "\"owner\" to EdgeMetadata.Direct(targetTableName = \"owners\", sourceColumnName = \"owner_id\", " +
                "targetColumnName = \"id\")",
        )
        assertContains(
            person,
            "\"friends\" to EdgeMetadata.Junction(targetTableName = \"persons\", sourceColumnName = \"id\", " +
                "targetColumnName = \"id\", junctionTableName = \"friendships\", " +
                "junctionSourceColumnName = \"person_id\", junctionTargetColumnName = \"friend_id\")",
        )
    }

    @Test
    fun `self-referential M2M with same source and target edge fails at finalize`() {
        val person = SameEdgePersonSchema()
        val junction = SameEdgeJunctionSchema()
        val error = runCatching { finalize(person, junction) }.exceptionOrNull()
        assert(error != null) { "Should fail at finalize when sourceEdge and targetEdge are the same junction property" }
        assert(error!!.message!!.contains("sourceEdge and targetEdge are the same junction property")) {
            "Error should call out same junction property: ${error.message}"
        }
    }

    // ---------- M2M orientation / alias rules ----------

    @Test
    fun `same-orientation alias throughEntity declarations on one schema are rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(M2MAliasGroup()),
                SchemaInput(M2MAliasUser()),
                SchemaInput(M2MAliasMembership()),
            ))
        }
        assertContains(err.message!!, "Same-orientation alias")
        assertContains(err.message!!, "AliasGroup.members")
        assertContains(err.message!!, "AliasGroup.users")
    }

    @Test
    fun `cross-schema pair-swapped throughEntity is allowed`() {
        // BiUser declares (user, group); BiGroup declares (group, user) — same
        // canonical identity, pair-swapped orientations. Both should be accepted.
        EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
            SchemaInput(BiUser()),
            SchemaInput(BiGroup()),
            SchemaInput(BiMembership()),
        ))
    }

    @Test
    fun `self-referential pair-swapped throughEntity is allowed`() {
        // FollowUser.following uses (follower, followed); FollowUser.followers
        // uses (followed, follower) — pair-swapped, same canonical identity.
        EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
            SchemaInput(FollowUser()),
            SchemaInput(Follow()),
        ))
    }

    @Test
    fun `cross-schema pair-swapped throughLink is accepted with indexes`() {
        // Pair-swapped throughLink declarations are the two endpoints
        // of one symmetric link table. With the unique pair index + a
        // leading-column index per side, this finalizes and generates.
        EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
            SchemaInput(LinkUser()),
            SchemaInput(LinkGroup()),
            SchemaInput(LinkMembership()),
        ))
    }

    @Test
    fun `same-orientation throughLink aliases are rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(SameOrientUser()),
                SchemaInput(SameOrientGroup()),
                SchemaInput(SameOrientMembership()),
            ))
        }
        assertContains(err.message!!, "Same-orientation alias")
    }

    @Test
    fun `pair-swapped throughLink missing the other-side leading index is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(NoLeadUser()),
                SchemaInput(NoLeadGroup()),
                SchemaInput(NoLeadMembership()),
            ))
        }
        assertContains(err.message!!, "no non-partial index leading with")
    }

    @Test
    fun `mixed throughLink and throughEntity on same canonical identity is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(MixedLinkUser()),
                SchemaInput(MixedLinkGroup()),
                SchemaInput(MixedLinkMembership()),
            ))
        }
        assertContains(err.message!!, "Mixed M2M write models")
        assertContains(err.message!!, "throughLink")
        assertContains(err.message!!, "throughEntity")
    }

    @Test
    fun `multi-relationship junction with distinct canonical identities is allowed`() {
        // MultiRelProject declares two manyToMany via MultiRelAssignment but
        // with distinct edge pairs ({project, assignee} vs {project, reviewer}).
        EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
            SchemaInput(MultiRelProject()),
            SchemaInput(MultiRelPet()),
            SchemaInput(MultiRelAssignment()),
        ))
    }

    // ---------- M2M target schema gets no reverse-edge metadata ----------

    @Test
    fun `bidirectional throughEntity emits no reverse-edge metadata on either side`() {
        // BiUser declares (user, group); BiGroup declares (group, user) — same
        // canonical identity, pair-swapped orientations. Each side carries
        // its own forward edge in SCHEMA.edgeNameToEdgeMetadata; nothing extra is synthesized
        // on the opposite side — so neither schema picks up the
        // `${otherTable}_${otherEdge}` shape that older codegen used to
        // inject as a reverse entry.
        val biUser = BiUser()
        val biGroup = BiGroup()
        val biMembership = BiMembership()
        val names = mapOf<EntSchema, String>(
            biUser to "BiUser", biGroup to "BiGroup", biMembership to "BiMembership",
        )
        finalize(biUser, biGroup, biMembership)

        val userOutput = EntityGenerator("com.example.ent")
            .generate("BiUser", biUser, names).toString()
        val groupOutput = EntityGenerator("com.example.ent")
            .generate("BiGroup", biGroup, names).toString()

        assert(!userOutput.contains("\"bi_groups_users\"")) {
            "BiUser SCHEMA should not contain a reverse 'bi_groups_users' entry\n$userOutput"
        }
        assert(!groupOutput.contains("\"bi_users_groups\"")) {
            "BiGroup SCHEMA should not contain a reverse 'bi_users_groups' entry\n$groupOutput"
        }
    }

    @Test
    fun `self-referential throughEntity emits only the declared forward edges`() {
        // FollowUser declares 'following' and 'followers' over Follow with
        // pair-swapped orientations. Both declared edges appear in
        // SCHEMA.edgeNameToEdgeMetadata; no `follow_users_*` reverse name shows up.
        val user = FollowUser()
        val follow = Follow()
        val names = mapOf<EntSchema, String>(user to "FollowUser", follow to "Follow")
        finalize(user, follow)

        val output = EntityGenerator("com.example.ent")
            .generate("FollowUser", user, names).toString()

        assert(!output.contains("\"follow_users_following\"")) {
            "FollowUser SCHEMA should not contain a 'follow_users_following' reverse entry\n$output"
        }
        assert(!output.contains("\"follow_users_followers\"")) {
            "FollowUser SCHEMA should not contain a 'follow_users_followers' reverse entry\n$output"
        }
        assert(output.contains("\"following\"")) {
            "Declared forward 'following' edge should be present\n$output"
        }
        assert(output.contains("\"followers\"")) {
            "Declared forward 'followers' edge should be present\n$output"
        }
    }



    // ---------- throughLink junction-shape rules ----------

    @Test
    fun `helper-eligible throughLink junction passes validation`() {
        EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
            SchemaInput(LinkPost()),
            SchemaInput(LinkTag()),
            SchemaInput(LinkPostTag()),
        ))
    }

    @Test
    fun `throughLink junction with payload column is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(PayloadLinkPost()),
                SchemaInput(PayloadLinkTag()),
                SchemaInput(PayloadLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "payload field")
        assertContains(err.message!!, "'nickname'")
    }

    @Test
    fun `throughLink junction with nullable belongsTo is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(NullableLinkPost()),
                SchemaInput(NullableLinkTag()),
                SchemaInput(NullableLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "is nullable")
        assertContains(err.message!!, "throughLink requires both junction belongsTo edges to be non-null")
    }

    @Test
    fun `throughLink junction without explicit OnDelete CASCADE is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(NoCascadeLinkPost()),
                SchemaInput(NoCascadeLinkTag()),
                SchemaInput(NoCascadeLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "onDelete=")
        assertContains(err.message!!, "OnDelete.CASCADE")
    }

    @Test
    fun `throughLink junction without unique composite index is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(NoIndexLinkPost()),
                SchemaInput(NoIndexLinkTag()),
                SchemaInput(NoIndexLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "missing a non-partial unique composite index")
        assertContains(err.message!!, "(post_id, tag_id)")
    }

    @Test
    fun `throughLink junction with partial unique index is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(PartialIdxLinkPost()),
                SchemaInput(PartialIdxLinkTag()),
                SchemaInput(PartialIdxLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "missing a non-partial unique composite index")
    }

    @Test
    fun `throughLink junction accepts a reverse-order unique pair index`() {
        // The unique pair index matches unordered, so (tag_id, post_id)
        // is accepted for a lone declaration just like (post_id, tag_id).
        EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
            SchemaInput(ReverseOrderIdxLinkPost()),
            SchemaInput(ReverseOrderIdxLinkTag()),
            SchemaInput(ReverseOrderIdxLinkPostTag()),
        ))
    }

    @Test
    fun `throughLink junction with extra synthesized-FK belongsTo is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(TenantLink()),
                SchemaInput(TenantedLinkPost()),
                SchemaInput(TenantedLinkTag()),
                SchemaInput(TenantedLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "extra belongsTo edge")
        assertContains(err.message!!, "'tenant'")
        assertContains(err.message!!, "tenant_id")
    }

    @Test
    fun `throughLink junction with extra field-backed belongsTo is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(TenantLink()),
                SchemaInput(FieldBackedTenantedLinkPost()),
                SchemaInput(FieldBackedTenantedLinkTag()),
                SchemaInput(FieldBackedTenantedLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "extra belongsTo edge")
        assertContains(err.message!!, "'tenant'")
        assertContains(err.message!!, "tenant_id_col")
    }

    @Test
    fun `throughLink junction with unique() belongsTo is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(UniqueEdgeLinkPost()),
                SchemaInput(UniqueEdgeLinkTag()),
                SchemaInput(UniqueEdgeLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "declares `.uniqueIndex()`")
        assertContains(err.message!!, "1:1")
        assertContains(err.message!!, "'post'")
    }

    @Test
    fun `throughLink junction with extra unique single-column FK index is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(UniqueSingleIdxLinkPost()),
                SchemaInput(UniqueSingleIdxLinkTag()),
                SchemaInput(UniqueSingleIdxLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "unique single-column index")
        assertContains(err.message!!, "post_id")
    }

    @Test
    fun `throughLink junction with EXPLICIT id strategy is rejected`() {
        val err = assertFailsWith<IllegalStateException> {
            EntGenerator("com.example.ent", TEST_VIEWER_TYPE).generate(listOf(
                SchemaInput(ExplicitIdLinkPost()),
                SchemaInput(ExplicitIdLinkTag()),
                SchemaInput(ExplicitIdLinkPostTag()),
            ))
        }
        assertContains(err.message!!, "EXPLICIT")
    }

    // ---------- Ambiguous junction disambiguation ----------

    @Test
    fun `through with sourceEdge and targetEdge picks the correct junction FKs`() {
        val (_, names, byName) = createAllSchemas()
        val output = EntityGenerator("com.example.ent")
            .generate("Project", byName["Project"]!!, names).toString()

        assert(output.contains("junctionSourceColumnName = \"project_id\"")) {
            "Source FK should be project_id\n$output"
        }
        assert(output.contains("junctionTargetColumnName = \"assignee_id\"")) {
            "Target FK should be assignee_id, not reviewer_id\n$output"
        }
    }

    @Test
    fun `wrong sourceEdge ref fails fast with clear error`() {
        val (_, names, byName) = createAllSchemas()
        val pet = byName["Pet"]!!
        val projectAssignment = byName["ProjectAssignment"]!!
        val project = byName["Project"]!!
        val edge = Edge(
            name = "assignees",
            target = pet,
            kind = EdgeKind.ManyToMany(ManyToManyThrough.ThroughEntity(
                junction = projectAssignment,
                sourceEdge = "assignee",
                targetEdge = "reviewer",
            )),
        )

        val error = assertFailsWith<IllegalStateException> {
            resolveM2MEdgeJoin(edge, project, names)
        }
        assert(error.message!!.contains("M2M sourceEdge")) {
            "Should mention M2M sourceEdge: ${error.message}"
        }
    }

    @Test
    fun `wrong targetEdge ref fails fast with clear error`() {
        val (_, names, byName) = createAllSchemas()
        val pet = byName["Pet"]!!
        val projectAssignment = byName["ProjectAssignment"]!!
        val project = byName["Project"]!!
        val edge = Edge(
            name = "assignees",
            target = pet,
            kind = EdgeKind.ManyToMany(ManyToManyThrough.ThroughEntity(
                junction = projectAssignment,
                sourceEdge = "project",
                targetEdge = "project",
            )),
        )

        val error = assertFailsWith<IllegalStateException> {
            resolveM2MEdgeJoin(edge, project, names)
        }
        assert(error.message!!.contains("M2M targetEdge")) {
            "Should mention M2M targetEdge: ${error.message}"
        }
    }

    // ---------- onDelete with explicit .field() ----------

    @Test
    fun `onDelete propagates through explicit field edges`() {
        val parent = FkParentSchema()
        val child = FkChildCascadeSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val columns = columnMetadataFor(child, names)
        val fkCol = columns.firstOrNull { it.name == "owner_id" }

        assertNotNull(fkCol, "Should find owner_id column")
        val refs = assertNotNull(fkCol.references, "Explicit-field edge should produce FK references")
        assertEquals("parents", refs.first, "Should reference parents table")
        assertEquals(OnDelete.CASCADE, fkCol.onDelete, "Should carry CASCADE from edge")
    }

    @Test
    fun `unique propagates through explicit field edges`() {
        val parent = FkParentSchema()
        val child = FkChildUniqueSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val columns = columnMetadataFor(child, names)
        val fkCol = columns.firstOrNull { it.name == "owner_id" }

        assertNotNull(fkCol, "Should find owner_id column")
        assertEquals(true, fkCol.unique, "Edge .uniqueIndex() should propagate to column")
    }

    @Test
    fun `SET_NULL rejected on non-nullable explicit field`() {
        val parent = FkParentSchema()
        val child = FkChildSetNullSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        assertFailsWith<IllegalStateException> {
            columnMetadataFor(child, names)
        }
    }

    // ---------- onUpdate ----------

    @Test
    fun `onUpdate propagates to the FK column`() {
        val parent = FkParentSchema()
        val child = FkChildOnUpdateSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val fkCol = columnMetadataFor(child, names).single { it.name == "owner_id" }

        assertEquals(OnUpdate.CASCADE, fkCol.onUpdate)
    }

    @Test
    fun `onUpdate propagates through explicit field edges`() {
        val parent = FkParentSchema()
        val child = FkChildFieldBackedOnUpdateSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val fkCol = columnMetadataFor(child, names).single { it.name == "owner_id" }

        assertEquals(OnUpdate.CASCADE, fkCol.onUpdate)
    }

    @Test
    fun `a column with no declared onUpdate carries none`() {
        val parent = FkParentSchema()
        val child = FkChildCascadeSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val fkCol = columnMetadataFor(child, names).single { it.name == "owner_id" }

        assertEquals(null, fkCol.onUpdate)
    }

    @Test
    fun `onUpdate SET_NULL rejected on non-nullable explicit field`() {
        val parent = FkParentSchema()
        val child = FkChildOnUpdateSetNullSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        assertFailsWith<IllegalStateException> {
            columnMetadataFor(child, names)
        }
    }

    /** The generated entity source for [child], with runs of whitespace collapsed so line wrapping cannot matter. */
    private fun generatedEntitySource(parent: EntSchema, child: EntSchema): String {
        finalize(parent, child)
        val names = mapOf(parent to "Parent", child to "Child")
        val source = EntityGenerator("com.example.ent").generate("Child", child, names).toString()
        return source.replace(Regex("\\s+"), " ")
    }

    @Test
    fun `generated SCHEMA carries a declared onUpdate after onDelete`() {
        val source = generatedEntitySource(FkParentSchema(), FkChildOnUpdateSchema())

        assertContains(
            source,
            "foreignKey = ForeignKeyRef(targetTableName = \"parents\", targetColumnName = \"id\", " +
                "onDelete = OnDelete.CASCADE, onUpdate = OnUpdate.CASCADE)",
        )
    }

    @Test
    fun `generated SCHEMA has no onUpdate argument when none is declared`() {
        val source = generatedEntitySource(FkParentSchema(), FkChildCascadeSchema())

        assertContains(
            source,
            "foreignKey = ForeignKeyRef(targetTableName = \"parents\", targetColumnName = \"id\", onDelete = OnDelete.CASCADE)",
        )
    }

    // ---------- constraintName ----------

    @Test
    fun `a declared constraint name propagates to the FK column`() {
        val parent = FkParentSchema()
        val child = FkChildConstraintNameSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val fkCol = columnMetadataFor(child, names).single { it.name == "owner_id" }

        assertEquals("fk_child_owner", fkCol.constraintName)
    }

    @Test
    fun `a declared constraint name propagates through explicit field edges`() {
        val parent = FkParentSchema()
        val child = FkChildFieldBackedConstraintNameSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val fkCol = columnMetadataFor(child, names).single { it.name == "owner_id" }

        assertEquals("fk_child_owner", fkCol.constraintName)
    }

    @Test
    fun `a column with no declared constraint name carries none`() {
        val parent = FkParentSchema()
        val child = FkChildCascadeSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val fkCol = columnMetadataFor(child, names).single { it.name == "owner_id" }

        assertEquals(null, fkCol.constraintName)
    }

    @Test
    fun `generated SCHEMA carries a declared constraint name`() {
        val source = generatedEntitySource(FkParentSchema(), FkChildConstraintNameSchema())

        assertContains(
            source,
            "foreignKey = ForeignKeyRef(targetTableName = \"parents\", targetColumnName = \"id\", " +
                "onDelete = OnDelete.CASCADE, constraintName = \"fk_child_owner\")",
        )
    }

    // ---------- explicit .field() validation ----------

    // NOTE: The old test "explicit field edge rejected when field does not exist"
    // has been removed because the typed builder API now prevents this at compile
    // time — .field(handle) takes a FieldHandle from the same schema, so referencing
    // a nonexistent field is a compile error.

    @Test
    fun `explicit field edge rejected when field type mismatches target id`() {
        val parent = FkChildTypeMismatchParent()
        val child = FkChildTypeMismatchSchema()
        finalize(parent, child)
        val names = mapOf<EntSchema, String>(parent to "Parent", child to "Child")
        val ex = assertFailsWith<IllegalStateException> {
            columnMetadataFor(child, names)
        }
        assert(ex.message!!.contains("type")) {
            "Error should mention type mismatch\n${ex.message}"
        }
    }

    // ---------- HasOne / HasMany cardinality validation ----------

    @Test
    fun `hasMany rejects inverse belongsTo with unique`() {
        val parent = HasManyParentSchema()
        val child = HasManyChildSchema()
        val ex = assertFailsWith<IllegalStateException> {
            finalize(parent, child)
        }
        assert(ex.message!!.contains("hasMany")) {
            "Error should mention hasMany cardinality mismatch\n${ex.message}"
        }
    }

    @Test
    fun `hasOne edge requires inverse belongsTo to have unique`() {
        val parent = HasOneParentNonUniqueSchema()
        val child = HasOneChildNonUniqueSchema()
        val ex = assertFailsWith<IllegalStateException> {
            finalize(parent, child)
        }
        assert(ex.message!!.contains("unique")) {
            "Error should mention unique requirement\n${ex.message}"
        }
    }

    @Test
    fun `hasOne edge succeeds when inverse belongsTo has unique`() {
        val parent = HasOneParentSchema()
        val child = HasOneChildSchema()
        finalize(parent, child)
        val join = resolveEdgeJoin(parent.edges().first(), parent)
        assertNotNull(join)
        assertEquals("id", join.sourceColumn)
        assertEquals("parent_id", join.targetColumn)
    }

    // ---------- HasOne eager loading ----------

    @Test
    fun `hasOne Edges property is EdgeState of nullable entity not list`() {
        val parent = HasOneEdgesParentSchema()
        val profile = ProfileSchema2()
        finalize(parent, profile)
        val names = mapOf<EntSchema, String>(parent to "Parent", profile to "Profile")
        val output = EntityGenerator("com.example.ent")
            .generate("Parent", parent, names).toString()

        assert(output.contains("val profile: EdgeState<Profile?> = EdgeState.Unloaded")) {
            "HasOne edge should produce an EdgeState property over a nullable entity, not a list\n$output"
        }
    }
}
