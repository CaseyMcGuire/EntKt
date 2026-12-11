# Edges

Edges define relationships between entities. This page explains how each
edge type maps to database tables and columns and which generated APIs it
adds.

For the schema DSL reference (modifiers, syntax), see [Schema](02-schema.md#edges).

## Edge types at a glance

| Relationship | Schema DSL | FK lives on | Table created |
|---|---|---|---|
| One-to-many | `hasMany<Post>()` | Target table | None |
| Many-to-one | `belongsTo<User>("author_id").inverse(User::posts)` | This table | None |
| One-to-one | `hasOne<Profile>()` / `belongsTo<User>("user_id").uniqueIndex()` | BelongsTo side | None |
| Many-to-many | `manyToMany<Group>().throughEntity<UserGroup>(...)` *or* `.throughLink<UserGroup>(...)` | Junction table | Declared separately by the junction schema |

## One-to-many / many-to-one

A one-to-many relationship is always declared from both sides:

```kotlin
class User : EntSchema("users", clientName = "users") {
    override val id = EntId.long()
    val posts by hasMany<Post>()     // "one" side — no column added to users table
}

class Post : EntSchema("posts", clientName = "posts") {
    override val id = EntId.long()
    val author by belongsTo<User>("author_id")  // "many" side — adds author_id column to posts table
        .inverse(User::posts)               // links this edge to User.posts
                                            // required-by-default — author_id is NOT NULL
}
```

### What this produces

**`posts` table:**

| Column | Type | Constraints |
|--------|------|-------------|
| `id` | (per ID strategy) | PRIMARY KEY |
| `author_id` | (matches User's ID type) | NOT NULL, REFERENCES users(id) |
| ... | | |

The `belongsTo` argument is the exact FK column name: `belongsTo<User>("author_id")`
creates `author_id`, without adding or removing a suffix. Use `.field()` to
reuse a scalar declaration with the same column name:

```kotlin
class Post : EntSchema("posts", clientName = "posts") {
    override val id = EntId.long()
    val writerId by long("writer_id")
    val author by belongsTo<User>("writer_id").inverse(User::posts).field(writerId)
}
```

When you use `.field(handle)`, the FK column reuses the declared field
handle rather than synthesizing a new column.

### Generated code

The `belongsTo(...)` edge synthesizes a typed FK property on the entity
and its mutation inputs:

```kotlin
// Generated Post entity
data class Post(
    val id: Long,
    val title: String,
    val authorId: Long,      // ← synthesized from the edge; matches User's ID type
    // ...
)

// Create draft — FK assignment is the only public to-one write path.
client.posts.create {
    title = "Hello"
    authorId = alice.id
}.save(viewerContext).getOrThrow()
```

The `hasMany(...)` side generates a query traversal method and an
edge-loading method on the query builder — both named from the
delegated declaration (`posts` → `queryPosts` / `loadPosts`):

```kotlin
// Query traversal: "find all posts for this user" — changes the
// result root to posts
val posts = client.users.query { where(User.id eq alice.id) }
    .queryPosts()
    .all(viewerContext)
    .getOrThrow()

// Edge loading: keep the users as the result and batch-load each
// user's posts edge
val users = client.users.query {
    loadPosts { orderBy(Post.createdAt.desc()) }
}.all(viewerContext).getOrThrow()
users[0].edges.posts.requireLoaded()  // → List<Post>
```

## Required one-to-one relationships

`hasOne<T>()` is optional by default. Add `.required()` when every owner must
have exactly one related row at transaction commit:

```kotlin
class User : EntSchema("users", clientName = "users") {
    override val id = EntId.long()
    val profile by hasOne<Profile>().required()
}

class Profile : EntSchema("profiles", clientName = "profiles") {
    override val id = EntId.long()
    val user by belongsTo<User>("user_id").uniqueIndex().inverse(User::profile)
}
```

The unique `profiles.user_id` permits at most one profile per user. PostgreSQL
also enforces a reverse foreign key from `users.id` to `profiles.user_id`, using
`ON DELETE NO ACTION DEFERRABLE INITIALLY DEFERRED`. This requires at least one
profile per surviving user, without adding a column. Generated metadata and
the migration workflow describe the same constraint.

Create both rows inside one explicit transaction:

```kotlin
val user = client.withTransaction { tx ->
    val user = tx.users.create {}.saveAndLoad(viewerContext).getOrThrow()
    tx.profiles.create { userId = user.id }.save(viewerContext).getOrThrow()
    user
}.getOrThrow()
```

- A temporary gap is allowed inside the transaction. Committing without the
  profile fails with `TransactionFailureState.NotCommitted`.
- Deleting or reassigning the only profile fails at commit if its user remains
  without one. Replacing it in the same transaction is allowed.
- Deleting both rows is allowed, respecting the existing FK's `onDelete`
  action and deletion order. `.required()` does not introduce cascading writes.
- Creating a user by itself in autocommit fails; EntKt does not create a profile
  automatically. Check the outer transaction result, not only each inner save.
- Existing users must have matching profiles before a migration can add this
  constraint. Adding `.required()` does not backfill missing rows.

Requiredness is a database existence guarantee, not read permission. Edge
privacy, filters, and selected-edge result types remain unchanged. Drivers
without required-to-one constraint support reject repositories using this feature.

## Many-to-many

M2M relationships use a junction table — a separate `EntSchema` with
`belongsTo()` edges pointing at both sides. The schema author picks
the write model with one of two markers (see
[Schema → Many-to-Many](02-schema.md#many-to-many) for the full
comparison):

- `.throughEntity<Junction>(sourceEdge, targetEdge)` — junction is a
  domain entity, mutated through its generated repo
  (e.g. `client.userGroups.create { ... }.save(viewerContext)`).
- `.throughLink<Junction>(sourceEdge, targetEdge)` — junction is pure
  relationship storage. The generated update draft gets direct
  id-only mutators on the M2M edge (see
  [Link-table M2M mutators](#link-table-m2m-mutators) below).

```kotlin
class User : EntSchema("users", clientName = "users") {
    override val id = EntId.long()
    val groups by manyToMany<Group>()
        .throughEntity<UserGroup>(UserGroup::user, UserGroup::group)
}

class Group : EntSchema("groups", clientName = "groups") {
    override val id = EntId.long()
    val name by string("name")
}

class UserGroup : EntSchema("user_groups", clientName = "userGroups") {
    override val id = EntId.long()
    val user by belongsTo<User>("user_id")
    val group by belongsTo<Group>("group_id")
}
```

The two refs name the junction's `belongsTo` edges in source-first
order: `sourceEdge` (here `UserGroup::user`) targets the schema
declaring the `manyToMany` (`User`); `targetEdge` (here
`UserGroup::group`) targets the M2M target type (`Group`). Schema
validation rejects the wrong orientation.

### What this produces

**`user_groups` table:**

| Column | Type | Constraints |
|--------|------|-------------|
| `id` | (per ID strategy) | PRIMARY KEY |
| `user_id` | (matches User's ID type) | NOT NULL, REFERENCES users(id) |
| `group_id` | (matches Group's ID type) | NOT NULL, REFERENCES groups(id) |

The junction table is a normal entity — you can add fields to it (e.g.
`role`, `joined_at`) and query it directly if needed.

**No auto-synthesized reverse edge.** The target side (`Group`) does
*not* automatically get a reverse traversal edge. Bidirectional
traversal requires `Group` to declare its own `manyToMany<User>`
explicitly, with the orientation key pair-swapped (one side passes
`(user, group)`, the other passes `(group, user)`).
Adding a `manyToMany` on schema `X` never silently introduces methods
on schema `Y` — see
[Schema → M2M Bidirectional](02-schema.md#m2m-bidirectional). Forward
query traversal works from the side that declares the edge; traversing
back requires an explicit declaration on the other side.

### Link-table M2M mutators

`throughLink` edges expose direct id-only mutators on the generated
update draft. `throughEntity` edges do not — their writes go through
the junction repo.

```kotlin
client.withTransaction { tx ->
    tx.posts.update(post.id) {
        tags.add(tagA.id)        // stage a single new link
        tags.remove(oldTag.id)   // stage a delete
    }.save(viewerContext).orRollback()
}.getOrThrow()
```

The full API on each helper-eligible edge:

| Method | Effect | Notes |
|---|---|---|
| `tags.add(id)` | Stage a new link from this owner to the target id | id is typed as the target's id scalar (e.g. `Long`, `UUID`); no entity-arg overload |
| `tags.remove(id)` | Stage a delete of the (owner, target) link | No-op at the database layer if no such link exists; intent surface still records the call |
| `tags.set(ids)` | Replace the entire link set with the given ids | Mutually exclusive with `add` / `remove` in the same mutation |

**Same-mutation rules.**
- `set(...)` and `add(...)` / `remove(...)` are mutually exclusive
  for a given edge in one save. Mixing them throws
  `IllegalStateException` fail-fast at the offending call site
  (the error message names the edge).
- Same-id mixed-direction is also rejected at the call site —
  `add(x); remove(x)` (or `remove(x); add(x)`) throws
  `IllegalStateException` at the second call. The two delta sets
  are disjoint by construction; no cancellation logic runs
  downstream.
- Duplicate ids in `add` / `remove` / `set` dedupe internally.

**Transaction and capability requirements.** A link-table M2M update
requires a transaction-scoped client and a driver that can safely serialize
changes made through the same owner edge. `PostgresDriver` supports this.
A missing transaction or an unsupported driver fails the save with
`MutationResult.Failed(EntUnexpectedMutationException)` (write state
`NotPersisted`) whose cause is `TransactionRequiredException` /
`UnsupportedDriverCapabilityException`. These checks run at save-start,
before hooks or changes. DatabaseDriver authors can see
[Drivers — Locking](10-drivers.md#locking-rfc-4) for the capability surface.

**Writes from both endpoints.** The default
`RelationshipLocking.OwnerOnly` mode does not coordinate pair-swapped writes
made concurrently from opposite endpoints. Those writes can deadlock. When an
application may update the same relationship from both sides concurrently, all
participating writers should opt into the canonical relationship lock:

```kotlin
tx.posts.update(
    post.id,
    relationshipLocking = RelationshipLocking.Canonical,
) {
    tags.add(tag.id)
}.save(viewerContext).orRollback()
```

`Canonical` makes both orientations contend on the same relationship lock. It
is cooperative: a competing writer that remains `OwnerOnly` is not protected.
It serializes opposite-side operations but does not change their meaning, so
overlapping `set(...)` calls remain last-writer-wins. Applications can set
`client.defaultRelationshipLocking = RelationshipLocking.Canonical` when this
should be the default for every generated repository; the extra lock is taken
only by updates with pending link-table M2M writes.

**Edge-only updates** (`update(id) { tags.add(x) }` with no scalar
fields touched) are still owner update operations — `beforeSave`,
`beforeUpdate`, privacy, validation, and `afterUpdate` all run. Update
defaults such as `updatedAt = updateDefaultNow()` also apply.

**Returned entity state.** `save()` returns `MutationResult<Unit>` —
an acknowledgement only. `saveAndLoad()` returns the owner entity with
scalar / FK fields reflecting the saved owner row. The M2M edge
itself is returned in the normal unloaded state — to inspect the
new link set, requery with eager loading (`load{Edge}`).

**Hook visibility.** `beforeUpdate` hooks see the captured pending edge
ops via `state.pendingEdges.tags` (a read-only `PendingEdgeOps<ID>`).
Privacy and validation rules see the full intent + computed
database delta via `item.edgeChanges.tags` (an `EdgeChanges<ID>`
with `added` / `removed` deltas). See
[Hooks → Before-Update State](05-hooks.md#before-update-state).

### Self-referential M2M

When both sides of an M2M point to the same entity (e.g. friendships),
the junction has two edges to the same schema. Use `sourceEdge` and
`targetEdge` to tell entkt which junction edge corresponds to which side:

```kotlin
class Person : EntSchema("people", clientName = "persons") {
    override val id = EntId.long()
    val friends by manyToMany<Person>()
        .throughEntity<Friendship>(Friendship::user, Friendship::friend)
}

class Friendship : EntSchema("friendships", clientName = "friendships") {
    override val id = EntId.long()
    val user by belongsTo<Person>("user_id")
    val friend by belongsTo<Person>("friend_id")
}
```

The typed property references (`Friendship::user`, `Friendship::friend`)
tell entkt which junction FK is the source and which is the target.

### Ambiguous junctions

`sourceEdge`/`targetEdge` also disambiguate when a junction has multiple
edges to the same target type for different purposes:

```kotlin
class Project : EntSchema("projects", clientName = "projects") {
    override val id = EntId.long()
    val assignees by manyToMany<Pet>()
        .throughEntity<ProjectAssignment>(ProjectAssignment::project, ProjectAssignment::assignee)
}

class ProjectAssignment : EntSchema("project_assignments", clientName = "projectAssignments") {
    override val id = EntId.long()
    val project by belongsTo<Project>("project_id")
    val assignee by belongsTo<Pet>("assignee_id")
    val reviewer by belongsTo<Pet>("reviewer_id").nullable()   // different role, same target type
}
```

## ON DELETE actions

FK columns carry a referential action that controls what happens when the
referenced row is deleted. See [Schema — ON DELETE Actions](02-schema.md#on-delete-actions)
for the DSL reference. The table mapping:

| Edge declaration | FK constraint |
|---|---|
| `belongsTo<User>("author_id")` | `REFERENCES users(id) ON DELETE NO ACTION` |
| `belongsTo<User>("author_id").nullable()` | `REFERENCES users(id) ON DELETE SET NULL` |
| `belongsTo<User>("owner_id").onDelete(CASCADE)` | `REFERENCES users(id) ON DELETE CASCADE` |

`belongsTo(...)` is required by default; add `.nullable()` to declare an
nullable relationship. When no explicit `.onDelete()` is set, the default
is inferred from nullability: `SET NULL` for nullable FKs, `NO ACTION` for
required FKs.

`PostgresDriver` enforces these actions with foreign-key constraints.

## ON UPDATE actions

A FK column can also carry an action for when the id of the referenced row
changes. None is declared by default, which is `ON UPDATE NO ACTION`. See
[Schema — ON UPDATE Actions](02-schema.md#on-update-actions) for the DSL
reference. The table mapping:

| Edge declaration | FK constraint |
|---|---|
| `belongsTo<User>("author_id")` | `REFERENCES users(id) ON DELETE NO ACTION` |
| `belongsTo<User>("author_id").onUpdate(CASCADE)` | `REFERENCES users(id) ON DELETE NO ACTION ON UPDATE CASCADE` |

## Foreign key names

A `belongsTo` names its constraint `fk_<table>_<column>`, or whatever
`constraintName` it is given. The database's key must carry that name. See
[Schema — Foreign Key Names](02-schema.md#foreign-key-names).

| Edge declaration | Constraint name |
|---|---|
| `belongsTo<User>("author_id")` on `posts` | `fk_posts_author_id` |
| `belongsTo<User>("author_id", constraintName = "fk_post_author")` | `fk_post_author` |
