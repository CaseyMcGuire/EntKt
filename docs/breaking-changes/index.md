# Breaking Changes

entkt is pre-1.0 and not yet used in production, so breaking changes are
expected and intentional (see the [project principles](../../AGENTS.MD)).
This file is the single running log of every breaking change to the public
surface — the schema DSL, the generated API (entities, repos, query
builders, `indexes` helpers), the runtime, the drivers, and the Gradle
plugin. **Newest first.**

This is the source of truth for "what do I have to change when I bump
entkt." The numbered user guides describe the *current* API; this log
describes how it *changed*.

## Adding an entry

Add a bullet under `## Unreleased` (create that section if it's missing),
newest at the top, using this shape:

```text
- **<short imperative summary>** (`affected-module`)
  <what changed and why, in a sentence or two>
  _Migration:_ <the concrete change a caller must make>
```

Keep it caller-focused: what breaks and what to do about it, not the
internal rationale. When cutting a release, rename `## Unreleased`
to the version (e.g. `## 0.2.0`) and start a fresh empty `## Unreleased`
above it.

## Unreleased

- **An unnamed `.uniqueIndex()` means the default index name** (`migrations`, `postgres`)
  The name of a column's unique index is now chosen in one place,
  `ColumnUniqueIndex.resolveName`: the declared name, or
  `idx_<table>_<column>_unique`. The migration diff used to accept an
  existing unique index on the column under any name when the schema
  declared none. It now compares the name, as it does for `index(...)` and
  for foreign keys. `DatabaseIndex.name` and `MigrationOp.DropIndex.name` are
  no longer nullable.
  _Migration:_ If the database has the index under another name, declare
  that name, `.uniqueIndex("users_email_key")`. Otherwise the diff adds the
  default-named index and lists dropping the old one as a manual step.

- **A column's unique index is a `ColumnUniqueIndex`, not a boolean** (`schema`, `runtime`)
  `.uniqueIndex()` now takes an optional index name, so the unique index of
  one column is described by a small class that holds the name. `Field.unique`
  and `EdgeKind.BelongsTo.unique` are replaced by `uniqueIndex`, and
  `ColumnMetadata.hasUniqueIndex` by `ColumnMetadata.uniqueIndex`. Each is
  null when the column has no unique index of its own. Schemas that call
  `.uniqueIndex()` with no name are unaffected.
  _Migration:_ Regenerate. Replace a read of `hasUniqueIndex` or `unique`
  with `uniqueIndex != null`, and `hasUniqueIndex = true` in a hand-written
  `ColumnMetadata` with `uniqueIndex = ColumnUniqueIndex()`.

- **`${Entity}UpdateRuleInput` is an alias of a runtime class** (`runtime`, `codegen`)
  `UpdateRuleInput` was an empty interface that each generated
  `${Entity}UpdateRuleInput` data class implemented. It is now the data
  class itself, `UpdateRuleInput<Entity, Patch, Candidate, EdgeChanges>`,
  and `${Entity}UpdateRuleInput` is a typealias of it, as
  `${Entity}DeleteRuleInput` already was. The five properties are
  unchanged. `toString()` now starts with `UpdateRuleInput(`.
  _Migration:_ none for rules. Code that implemented the `UpdateRuleInput`
  interface constructs the class.

- **`EntTransactionClient` is removed** (`codegen`)
  It had the same members as `ReadWriteEntClient`. A `withTransaction` block
  now receives a `ReadWriteEntClient`, which has no `withTransaction`, so a
  nested transaction still does not compile. A helper that took an
  `EntTransactionClient` could only be called inside a transaction; one that
  takes a `ReadWriteEntClient` can also be called with the root client. A
  schema class may now be named `EntTransactionClient`.
  _Migration:_ replace `EntTransactionClient` with `ReadWriteEntClient`.

- **An entity's edges are properties of its descriptor** (`runtime`, `codegen`)
  The generated `${Entity}${Edge}EdgeDescriptor` objects are replaced by
  `${edge}Edge` properties on `${Entity}Descriptor`. `EdgeMapping`,
  `LoadableEdgeMapping`, `ToOneEdgeMapping` and `ToManyEdgeMapping` are
  classes instead of interfaces; the to-one and to-many classes take the
  function that attaches loaded targets as a constructor argument.
  _Migration:_ none for application code. Code that implemented one of the
  interfaces constructs the class.

- **Link-table edge mutators are one runtime class** (`runtime`, `codegen`)
  The class nested in each update draft for a link-table edge, such as
  `PostUpdateDraft.TagsEdgeMutator`, is replaced by
  `LinkTableEdgeMutator<ID>`. `add`, `remove` and `set` are unchanged.
  _Migration:_ code that names the nested type names
  `LinkTableEdgeMutator<TargetId>`; calls through the draft property need
  no change.

- **`DatabaseDialect.formatDefault` has no default body** (`migrations`, `postgres`)
  The top-level `formatSqlDefault`, which wrote PostgreSQL literals from the
  neutral `migrations` module, is now `PostgresDialect.formatDefault`. A
  `DatabaseDialect` has to say how its database writes a default.
  _Migration:_ call `PostgresDialect().formatDefault(fieldType, value)`; a
  custom dialect implements `formatDefault`.

- **Rename `TypeMapper` to `DatabaseDialect`** (`migrations`, `postgres`)
  The interface also shortens names, checks their length and writes default
  expressions, so it is named for what it is: one database's rules for
  turning a schema into SQL. `PostgresTypeMapper` is now `PostgresDialect`.
  Parameters named `typeMapper` are named `dialect`.
  _Migration:_ replace the two names; nothing else changes.

- **`describeOp`, `parseVersionNumber` and `MANUAL_STEPS_MARKER` are no longer top-level** (`migrations`, `flyway`)
  `describeOp(op)` is now `op.describe()` on `MigrationOp`.
  `parseVersionNumber` and `MANUAL_STEPS_MARKER` were used only by the
  Flyway workflow and are now internal to it.
  _Migration:_ replace `describeOp(op)` with `op.describe()`.

- **The identifier length limit belongs to `TypeMapper`** (`migrations`, `postgres`)
  `TypeMapper` gains `requireIdentifierFits(kind, label, identifier)`, which
  accepts every name by default; `PostgresTypeMapper` rejects one over 63
  bytes. The top-level `requireIdentifiersWithinPostgresLimit(schemas)` is
  replaced by `DatabaseSchema.requireIdentifiersFit(schemas, typeMapper)`,
  and `DatabaseSchema.fromEntitySchemas` checks through the mapper it is
  given. `DatabaseForeignKey` no longer rejects a constraint name over 63
  bytes: names built from schemas are already shortened by the mapper.
  _Migration:_ call `DatabaseSchema.requireIdentifiersFit(schemas,
  PostgresTypeMapper())`.

- **Rename the `Normalized…` migration model to `Database…`** (`migrations`)
  `NormalizedSchema`, `NormalizedTable`, `NormalizedColumn`,
  `NormalizedIndex` and `NormalizedForeignKey` are now `DatabaseSchema`,
  `DatabaseTable`, `DatabaseColumn`, `DatabaseIndex` and
  `DatabaseForeignKey`: a database's tables in SQL terms, whether a schema
  declares them or a live database reports them. `FkAction` and
  `FkMatchType` are now `ForeignKeyAction` and `ForeignKeyMatchType`.
  _Migration:_ replace the names; nothing else changes.

- **Generated `SCHEMA` constants carry declared defaults** (`codegen`)
  `ColumnMetadata.defaultValue` is now set in the generated `SCHEMA` of an
  entity whose field declares `.default(...)` or `.defaultNow()`. It was
  left null there and filled only for the migration path, so tables created
  from `EntClient.SCHEMAS` lacked the `DEFAULT` clauses a migration writes.
  Drivers still do not apply the value; generated creates do.
  _Migration:_ regenerate. A test database created from the old `SCHEMAS`
  now differs from the schema; drop and recreate it.

- **Remove `autoDdl` from `PostgresDriver`** (`postgres`, `migrations`)
  `PostgresDriver` no longer takes `autoDdl`, and registration never
  changes the database. The option was a second DDL renderer beside the
  migration path's, with its own checks of pre-existing tables.
  `PostgresTables.create(dataSource, schemas)` creates the tables of a
  schema set through the migration engine, for tests and throwaway
  databases. It fails when an existing table differs from its schema in
  any way, column defaults included.
  _Migration:_ replace `PostgresDriver(dataSource, autoDdl = true)` with
  `PostgresTables.create(dataSource, EntClient.SCHEMAS)` followed by
  `PostgresDriver(dataSource)`; drop `autoDdl = false`.

- **Remove the generated read-runtime contract** (`codegen`)
  The generated `EntReadRuntime` interface and the per-entity
  `{Entity}ReadSurface` interfaces are removed. `EntClient` implements the
  runtime's `ReadQueryExecutionHost` itself, and generated queries, query scopes
  and index helpers take that interface as their host.
  _Migration:_ regenerate. Both were `@EntktInternal` wiring; code that opted in
  to name `EntReadRuntime` names `ReadQueryExecutionHost<Viewer>` instead.

- **Rename `EntClientScope` to `ReadWriteEntClient`** (`codegen`)
  The interface shared by the root client and the transaction client, which is
  also the type of a hook state's `client`, is now `ReadWriteEntClient`. It
  sits between `ReadOnlyEntClient` (reads) and `EntClient` (adds
  `withTransaction` and configuration).
  _Migration:_ replace `EntClientScope` with `ReadWriteEntClient`.

- **Pass a repository its rule client through the constructor** (`runtime`, `codegen`)
  `EntityRepository`, `GeneratedIdRepository` and `ExplicitIdRepository` take a
  `ruleClient` constructor argument after `mutationExecutor`. The abstract
  `ruleClient` property is removed. A generated repository passes the client it
  belongs to.
  _Migration:_ regenerate. A hand-written repository subclass passes its rule
  client to the superclass constructor where it overrode `ruleClient`.

- **Give rules the client itself, typed as `ReadOnlyEntClient`** (`runtime`, `codegen`)
  `{Entity}ReadRepo` is now an interface that `{Entity}Repo` implements. It
  extends the new runtime interface `EntityReadRepository`, which has `query()`
  and `findById`. `EntClientScope` extends `ReadOnlyEntClient`, so the root
  client, a transaction client and a hook state's `client` are all read-only
  clients, and a rule's `context.client` is the client its operation runs on.
  The generated `ReadOnlyEntClientImpl` and `EntClient.readOnlyClient` are
  removed. The type still has no write methods, so a rule that writes through
  `context.client` does not compile, but a cast to `EntClient` now succeeds.
  _Migration:_ code that read `client.readOnlyClient` uses `client`. Rule code
  needs no change.

- **Use one query type and one set of index helpers per entity** (`codegen`)
  The generated `{Entity}ReadQuery` and `{Entity}ReadIndexes` classes are
  removed. The repositories of `ReadOnlyEntClient` return `{Entity}Query` and
  `{Entity}Indexes`, the types the full client's repositories return. A rule
  query therefore has `forUpdate()`; like every locking read it needs a
  transaction.
  _Migration:_ replace `{Entity}ReadQuery` with `{Entity}Query` and
  `{Entity}ReadIndexes` with `{Entity}Indexes`.

- **Hand hook states the client itself** (`codegen`)
  The generated `_EntHookClientScope` facade and
  `EntClient.hookClientScopeForInternalUse` are removed. A hook state's
  `client` is still typed `EntClientScope`, which has no `withTransaction()`;
  the object behind it is now the client the save runs on, where it was a
  wrapper that a cast could not turn back into that client.
  _Migration:_ code that passed `client.hookClientScopeForInternalUse` to a
  generated callbacks class passes `client`.

- **Rename the mutation converters to callbacks** (`runtime`, `codegen`)
  The object generated code hands the runtime for an operation is now named
  for what it is: the callbacks the runtime invokes during that operation.
  For DELETE, `DeleteMutationConverter` is `DeleteMutationCallbacks`, the
  generated `${Entity}DeleteConverter` is `${Entity}DeleteCallbacks`, and
  the `converter` parameter of `buildDeleteMutationOperation`,
  `buildDeleteManyMutationOperation`, `DeleteMutationOperation` and
  `DeleteManyMutationOperation` is `callbacks`. `toCandidate` is unchanged.
  For CREATE, `CreateMutationConverter` and
  `CreateMutationHookStateConverter` merge into
  `CreateMutationCallbacks<Viewer, Draft, Candidate, Entity, BeforeSaveState,
  BeforeCreateState>`, which declares the same five functions, with
  `resolve` renamed `buildWriteCandidate`. The generated
  `${Entity}CreateConverter` is `${Entity}CreateCallbacks`.
  `buildCreateOperations`, `buildCreateManyMutationOperation` and
  `CreateManyMutationOperation` take one `callbacks` parameter in place of
  `converter` and `hookStateConverter`, and `buildCreateOperations` loses
  its `Converter` type parameter.
  For UPDATE, `UpdateMutationAdapter` and `UpdateMutationHookStateConverter`
  merge into `UpdateMutationCallbacks<Viewer, Draft, Entity, PendingEdges,
  BeforeSaveState, BeforeUpdateState, RuleInput>`, which declares the same
  six functions, with `prepare` renamed `buildRuleInput`. The generated
  `${Entity}UpdateAdapter` is
  `${Entity}UpdateCallbacks`. `buildUpdateOperation` and
  `UpdateMutationOperation` take `callbacks` in place of `adapter`, and
  `buildUpdateOperation` loses its `Adapter` type parameter.
  `UpdateMutationHooks` takes `callbacks` in place of `converter`, and its
  `Draft` is now bounded by `UpdateMutationDraft<Entity>`.
  All of these are `@EntktInternal`.
  _Migration:_ regenerate code. Internal integrations rename the types and
  the `converter` and `adapter` arguments to `callbacks`, implement
  `CreateMutationCallbacks` or `UpdateMutationCallbacks` in place of the two
  interfaces each replaces, and rename `resolve` to `buildWriteCandidate`
  and `prepare` to `buildRuleInput`.

- **Replace `scalarFields(schema)` with `EntSchema.nonForeignKeyFields()`** (`schema`, `codegen`)
  The fields that are not the foreign key column of a `belongsTo` edge now
  come from `schema.nonForeignKeyFields()`, a method of `EntSchema`. The
  function `entkt.codegen.metadata.scalarFields(schema)` is removed. The
  fields returned are unchanged.
  _Migration:_ replace `scalarFields(schema)` with
  `schema.nonForeignKeyFields()` and delete the import.

- **Rename `EdgeFk` to `EdgeForeignKey` and replace `computeEdgeFks` with `EdgeForeignKey.allOf`** (`codegen`)
  The class that describes the foreign key of a `belongsTo` edge is
  `EdgeForeignKey`, and `EdgeForeignKey.allOf(schema)` builds one for each of
  a schema's `belongsTo` edges, where `computeEdgeFks(schema)` did. The class
  stays in `entkt.codegen.metadata`. Its properties and the values returned
  are unchanged.
  _Migration:_ replace `EdgeFk` with `EdgeForeignKey` and
  `computeEdgeFks(schema)` with `EdgeForeignKey.allOf(schema)`, and delete
  the `computeEdgeFks` import.

- **Make `findConstraintNameClashes` a member of `EntitySchema`** (`runtime`)
  `findConstraintNameClashes(normalizeIdentifier)` is a member of
  `EntitySchema` where it was an extension, so it is no longer imported.
  `requireNoSelectedEdges`, an `@EntktInternal` extension of `EntityQuery`
  that generated code did not call, is now private to `EntityQueryBuilder`.
  The clashes reported, and the traversal rejection and its message, are
  unchanged.
  _Migration:_ delete the `entkt.runtime.driver.findConstraintNameClashes`
  import.

- **Replace `MutationRuntime` with `ClientTransactionBinding`** (`runtime`, `codegen`)
  `MutationRuntime` is removed. The generated client no longer implements
  it, and loses `checkMutationExecution()`,
  `recordTransactionMutationFailure()` and its internal
  `transactionCoordinator`, `transactionExecutionGuard` and
  `transactionExecutionToken` properties. The runtime class
  `ClientTransactionBinding` holds what those three properties held:
  `ClientTransactionBinding.forRootClient(driver)` makes a root client's, and
  `runTransaction(driver, isolation, buildTransactionClient, block)` runs a
  transaction and hands its client its own. `MutationExecutor` takes the
  binding as its third constructor argument, and the generated read-only
  client takes it where it took the guard and token. `runEntTransaction`,
  and `TransactionCoordinator`'s constructor and `recordFailure`, are no
  longer public. `transactionExecutionGuardForInternalUse` is gone;
  `forRootClient` does its work. All of these were `@EntktInternal` or
  internal to generated code. `withTransaction`, its results and the
  exception a root client gets inside its own transaction are unchanged.
  `transactionBinding` can no longer be a schema's `clientName`.
  _Migration:_ regenerate code. Internal integrations build a
  `MutationExecutor` with `ClientTransactionBinding.forRootClient(driver)`,
  and run a transaction with that binding's `runTransaction(...)` where they
  called `runEntTransaction`.

- **Enforce the transaction requirement in `MutationExecutor`** (`runtime`, `codegen`)
  `MutationExecutor` takes the client's `TransactionRequirement` as its
  second constructor argument and rejects a write that needs a transaction,
  where the generated client's `checkTransactionRequirement` did. On
  `MutationRuntime` that function is replaced by `checkMutationExecution()`,
  which only rejects a mutation through a client other than the one bound to
  the open transaction. The generated client builds one `MutationExecutor`
  and its repositories share it: `EntityRepository`, `GeneratedIdRepository`
  and `ExplicitIdRepository` take `mutationExecutor` where they took
  `mutationRuntime`, and the generated client loses its internal
  `transactionRequirement` property. All of these are `@EntktInternal` or
  internal to generated code. `TransactionRequiredException`, its message and
  the writes each setting rejects are unchanged. `mutationExecutor` and
  `checkMutationExecution` can no longer be a schema's `clientName`.
  _Migration:_ regenerate code. Internal integrations pass
  `MutationExecutor(driver, transactionRequirement, mutationRuntime)` to a
  hand-written repository, and implement `checkMutationExecution()` in place
  of `checkTransactionRequirement(operation, multiWrite)`.

- **Give create and update operations their own LOAD privacy evaluator** (`runtime`, `codegen`)
  `CreateManyMutationOperation` and `UpdateMutationOperation` take a
  `loadPrivacyEvaluator` in place of `mutationRuntime`, and check the entity
  they return with it instead of asking the client. Their `privacyEvaluator`
  parameter is renamed `createPrivacyEvaluator` and `updatePrivacyEvaluator`.
  `buildCreateOperations`, `buildCreateManyMutationOperation` and
  `buildUpdateOperation` lose their `mutationRuntime` parameter and build the
  new evaluator from `privacy.loadRules`, so their `privacy` parameter
  requires the configuration's LOAD item type to be the entity.
  `MutationRuntime` no longer extends `LoadPrivacyDispatcher`, and it and
  `MutationExecutor` lose their `Viewer` type parameter. All of these are
  `@EntktInternal`. The rules that run, their decisions, denial reasons and
  exceptions are unchanged.
  _Migration:_ regenerate code. Internal integrations drop the
  `mutationRuntime` argument from the three factories, drop `evaluate` from
  a hand-written `MutationRuntime`, and write `MutationRuntime` and
  `MutationExecutor` without a type argument. Code that constructs either
  operation directly passes the new evaluator and uses the new parameter
  names.

- **Remove rule derivation from privacy and validation** (`runtime`)
  `updateDerivesFromCreate()` and `deleteDerivesFromCreate()` are gone from
  `privacy { }`, and `updateDerivesFromCreate()` is gone from
  `validation { }`. The properties of the same names on
  `EntityPrivacyConfig` and `EntityValidationConfig` are gone too. Each
  operation evaluates only the rules registered for it: a CREATE privacy
  rule never grants UPDATE or DELETE, and a CREATE validator never runs on
  UPDATE.
  _Migration:_ replace each call with rules for that operation. Deleting
  the call and adding nothing leaves the operation denied, or the update
  unvalidated. A rule that accepts any item, such as `allowAll` or a
  `ContextPrivacyRule`, is registered again: `update(allowAll)`. A rule
  typed for the write candidate is applied to the candidate that UPDATE and
  DELETE inputs carry:
  `update(PrivacyRule { context, item -> rule.run(context, item.candidate) })`
  or
  `update(ValidationRule { context, item -> rule.validate(context, item.candidate) })`.
  Register these after the operation's own rules to keep the old evaluation
  order. See
  [privacy](../06-privacy.md#sharing-rules-across-operations) and
  [validation](../07-validation.md#sharing-rules-across-operations).

- **Replace the five privacy evaluators with `PrivacyEvaluator`** (`runtime`, `codegen`)
  `LoadPrivacyEvaluator`, `CreatePrivacyEvaluator`, `UpdatePrivacyEvaluator`,
  `DeletePrivacyEvaluator` and `PrivacyBatchEvaluator` are removed.
  `PrivacyEvaluator<Viewer, Client, Input>(entityName, operation, rules)`
  evaluates one operation's rule list with
  `evaluate(viewerContext, client, inputs)`. An update no longer carries its
  candidate beside its rule input: `PreparedUpdate`, `UpdatePreparation`,
  `UpdateMutationAdapter`, `UpdateMutationOperation` and
  `buildUpdateOperation` lose their `Candidate` type parameter, and
  `PreparedUpdate` loses its `candidate` property. All of these are
  `@EntktInternal`. Decisions, denial reasons and exceptions are unchanged.
  _Migration:_ regenerate code. Internal integrations construct
  `PrivacyEvaluator(entityName, PrivacyOperation.UPDATE, rules)` where they
  built an operation's evaluator, and drop the candidate type argument and
  `candidate = ...` from a hand-written update adapter.

- **Move `collectSchemas` and `buildEntitySchemas` onto classes** (`codegen`)
  The two top-level functions are gone.
  `SchemaCollector(classpath).collectSchemas()` replaces
  `collectSchemas(classpath)`, and
  `EntitySchemaBuilder.buildEntitySchemas(schemas)` replaces
  `buildEntitySchemas(schemas)`. Results, exceptions and error text are
  unchanged.
  _Migration:_ change the calls, and import `entkt.codegen.SchemaCollector`
  and `entkt.codegen.EntitySchemaBuilder` instead of the two functions.

- **Require an opt-in to implement the interfaces that generated code implements** (`runtime`, `codegen`)
  Fourteen runtime interfaces now carry
  `@SubclassOptInRequired(EntktInternal::class)`: `EntEntity.IntId`,
  `LongId`, `UuidId` and `StringId`, `WriteCandidate`, `UpdatePendingEdges`,
  `MutationDraft`, `CreateMutationDraft`, `UpdateMutationDraft`,
  `EntRuleClient`, `BeforeSaveHookState`, `BeforeCreateHookState`,
  `BeforeUpdateHookState` and `UpdateRuleInput`. Only generated code is
  meant to implement them, and generated files declare the opt-in. Naming
  one of these types, as a parameter or a type argument, needs nothing.
  _Migration:_ code that implemented one of them by hand, such as a test
  double, adds `@OptIn(EntktInternal::class)`.

- **Report dropped results at compile time** (`schema`, `runtime`, `codegen`, `flyway`)
  EntKt's API is marked for Kotlin's unused return value checker, which is
  on by default in Kotlin 2.5. The compiler now warns about a read, save,
  delete or `withTransaction` whose result is dropped, a `create` or
  `update` that is never saved, a query call such as `query.limit(10)`
  whose new query is dropped, a predicate or ordering written without
  `where(...)` or `orderBy(...)`, a `Deny(...)` or `Invalid(...)` that a
  rule builds and does not return, and a `SchemaInspector.validate(...)`
  or `detectSchemaDrift(...)` whose result is dropped. Nothing changes at
  run time. A build that treats warnings as errors stops compiling where
  it drops one of these values.
  _Migration:_ use the value, for example with `.getOrThrow()` or, inside a
  transaction, `.orRollback()`. To drop it on purpose, write
  `val _ = ...`. See
  [Dropped Results](../operation-lifecycle.md#dropped-results).

- **Build with Kotlin 2.5.0** (all modules)
  Every published module is compiled with Kotlin 2.5.0, up from 2.3.20. A
  Kotlin compiler reads libraries built for the next language version and
  no further, so a project that uses entkt needs Kotlin 2.4.0 or newer. On
  Kotlin 2.3 the build fails with "Module was compiled with an incompatible
  version of Kotlin".
  _Migration:_ build with Kotlin 2.4.0 or newer.

- **Rename `EntGenerator.generate` to `generateFileSpecs`** (`codegen`)
  The method still validates the schemas and returns one KotlinPoet
  `FileSpec` for each generated file, which the caller writes. Only its
  name changed.
  _Migration:_ replace `generator.generate(schemas)` with
  `generator.generateFileSpecs(schemas)`.

- **Name the schema the same way in five validation reasons** (`codegen`)
  A constraint name that two constraints share, and a table or column name
  over 63 bytes, were reported as `Post: ...`. A `clientName` that is a
  member of the generated client, and a schema class named after a Kotlin
  declaration, were reported as `schema 'Post' ...`, and a schema class
  named after a reserved client type as `Schema name 'Post' ...`. All five
  now start `Schema 'Post': ...`, like the reasons around them. After it,
  the last three read `clientName = 'driver' collides with ...`,
  `the schema class is named after ...` and
  `the schema class name collides with ...`.
  _Migration:_ code that matches one of these reasons on its text matches
  the new text.

- **Seal the edge handle interfaces and `EdgeBuilderBase`** (`schema`)
  `BelongsToHandle`, `HasManyHandle`, `HasOneHandle` and `ManyToManyHandle`
  are sealed interfaces, and `EdgeBuilderBase` is a sealed class, so a
  property given to `.inverse(...)`, `throughLink(...)` or
  `throughEntity(...)` always holds an edge that entkt built. Edge
  resolution no longer has checks for a handle written by hand.
  _Migration:_ code that implemented a handle or extended `EdgeBuilderBase`
  by hand declares the edge with the DSL, for example
  `val posts by hasMany<Post>()`, and passes that property.

- **Report edges that cannot be resolved from validation** (`schema`, `codegen`)
  `EntSchema.resolveEdges(schemas)` no longer checks what it resolves. The
  new `EntSchema.findEdgeResolutionProblems(schemas)` lists every edge whose
  target or junction is not among the schemas, every `manyToMany` without
  `throughLink` or `throughEntity`, and every `.inverse(...)`, `throughLink`
  or `throughEntity` property that declares an edge when read or returns an
  edge of another schema. Validation calls it first and reports all of them,
  where it used to stop at the first. The checks on what a resolved edge
  names are validation rules: an inverse edge that targets another schema or
  disagrees with the `belongsTo` about `.uniqueIndex()`, junction edges that
  target the wrong schemas, and one junction edge named as both source and
  target. The reasons keep their wording and gain a `Schema '<name>':`
  prefix, with two exceptions: a target or junction that is missing reads
  "is not among the schemas", and one junction edge named twice reads
  "resolved to the same junction edge". `EdgeBuilderBase.resolve` takes
  only the map of class to schema.
  _Migration:_ code that called `resolveEdges` to check a set of schemas
  calls `findEdgeResolutionProblems(schemas)` and treats a non-empty list as
  a failure, or goes through `SchemaInspector.validate`. `resolveEdges`
  given a list with a schema missing fails with a `NoSuchElementException`.

- **Seal `IndexableColumn`** (`schema`)
  `IndexableColumn` is a sealed interface, so an index can only name a
  field, a foreign key column (`edge.fk`) or the schema's `id`. Validation
  no longer has a check for an index column that no schema declares.
  _Migration:_ code that implemented `IndexableColumn` by hand passes the
  declared field, `edge.fk` or `id` to `index(...)`.

- **Seal `FieldHandle`** (`schema`)
  `FieldHandle` is a sealed interface, so only entkt's own field builders
  implement it. An edge's `.field(...)` therefore always names a field its
  schema declares, and validation no longer has a check for one that does
  not.
  _Migration:_ code that implemented `FieldHandle` by hand declares the
  field with the DSL, for example `val ownerId by long("owner_id")`, and
  passes that to `.field(...)`.

- **Report invalid field, edge and index definitions from validation** (`schema`, `codegen`)
  `EntSchema.fields()`, `edges()` and `indexes()`, and each builder's
  `build()`, no longer throw for a definition entkt cannot generate from:
  an immutable field with an update default, a default that is not a finite
  number, `SET_NULL` on a required edge, an index with no columns, with only
  the id, or with a JSON column, a unique vector index, a repeated field or
  index name, or two indexes that are the same index under different names.
  Validation reports each of them, so the Gradle tasks reject the same
  schemas, and `SchemaInspector.validate` returns `SET_NULL` on a required
  edge as a reason where it used to throw. Most reasons keep their wording
  and gain a `Schema '<name>':` prefix; a repeated field name is reported as
  a column that appears more than once, and a repeated index name as a
  relation name collision. A `postgresVectorIndex(...)` without
  `.hnsw(...)` or `.ivfflat(...)` is listed by
  `EntSchema.findDeclarationProblems()`. `edges()` still throws for an edge
  that has not been resolved.
  _Migration:_ code that relied on `fields()`, `edges()`, `indexes()` or
  `build()` throwing goes through `SchemaInspector.validate`.

- **Rename the `belongsTo` parameter `column` to `columnName`** (`schema`)
  Only callers that pass the foreign key column by name need a source change.
  _Migration:_ replace `belongsTo<User>(column = "author_id")` with
  `belongsTo<User>(columnName = "author_id")`.

- **Resolve the edges of a list of schemas in one call** (`schema`)
  `EntSchema.resolveEdges(schemas)` takes the schemas and resolves every
  edge among them. The per-schema `schema.resolveEdges(registry)` is removed,
  so callers no longer build a map of class to schema. An edge read too
  early now says to call `EntSchema.resolveEdges(schemas)`.
  _Migration:_ replace the map and the loop over schemas with
  `EntSchema.resolveEdges(listOf(...))`.

- **Rename `EntSchema.finalize` to `resolveEdges`** (`schema`)
  The method no longer makes anything final. It resolves each edge's target
  against the schemas it is given, and can be called again. The error for
  an edge read too early now says the edge "has not been resolved".
  _Migration:_ replace `schema.finalize(registry)` with
  `schema.resolveEdges(registry)`.

- **Move the declaration checks out of `EntSchema.finalize`** (`schema`, `codegen`)
  `finalize` now only resolves edges. The checks it ran on a schema's own
  declarations, such as a field declared with `=` instead of `by`, are in the
  new `EntSchema.findDeclarationProblems()`, which returns the problems
  instead of throwing at the first. Validation and generation call it, so
  the Gradle tasks reject the same schemas, and now report the declaration
  problems of every schema in one run.
  _Migration:_ code that called `finalize` to check a schema's declarations
  calls `findDeclarationProblems()` and treats a non-empty list as a failure,
  or goes through `SchemaInspector.validate`.

- **Remove `EntSchema.isFinalized` and the freeze after `finalize`** (`schema`, `codegen`)
  `EntSchema.finalize` can be called more than once, and each call resolves
  the schema's edges against the registry it is given. Nothing is frozen
  afterwards: a modifier such as `.nullable()` or a new declaration no
  longer throws. Validation and generation finalize every schema on every
  call, so a schema finalized earlier alongside other instances is no longer
  rejected; its edges point at the schemas in the list it was last
  validated with.
  _Migration:_ remove reads of `isFinalized`. Code that relied on a second
  `finalize` call or a late modifier throwing no longer gets that error.

- **Remove `EntGenerator.writeTo`** (`codegen`)
  It only wrote each file that `generate` returns, and nothing but a test
  called it.
  _Migration:_ call `generator.generate(schemas).forEach { it.writeTo(outputDir) }`.

- **Replace `ValidationResult` with `SchemaValidationResult`** (`codegen`)
  `SchemaInspector.validate` now returns `SchemaValidationResult`, a sealed
  type in `entkt.codegen.validation` that is either `Valid` or
  `Invalid(reasons)`. `ValidationResult(valid, errors)` is removed.
  _Migration:_ replace `if (!result.valid)` with
  `if (result is SchemaValidationResult.Invalid)`, and read `result.reasons`
  where the code read `result.errors`.

- **Apply every validation rule in `generate` and `buildEntitySchemas`** (`codegen`)
  `EntGenerator.generate` and `buildEntitySchemas` now reject everything
  `SchemaInspector.validate` rejects, such as a table name longer than 63
  bytes. Each throws one `IllegalStateException` that starts with "Schema
  validation failed:" and lists every problem. Before, each ran only some of
  the checks and stopped at the first failure. `validate` itself now reports
  every problem in one run: it used to stop at the first duplicate table
  name, index-name collision or many-to-many rule it found. It also reports
  a schema class named `EntTransactionClient` or `EntClientScope`, which only
  `generate` rejected.
  _Migration:_ none for the Gradle tasks. Code that calls `generate` or
  `buildEntitySchemas` directly and matches on the error text matches the new
  message.

- **Rename `ReadQueryCompiler` to `ReadQueryResolver`** (`runtime`)
  The opt-in runtime API now uses `resolve` for preparing a read for storage.
  _Migration:_ Replace `ReadQueryCompiler.compile(...)` with
  `ReadQueryResolver.resolve(...)`. On `EntityQueryBuilder` and `ReadQueryExecutor`,
  replace `compileEntityQuery(...)` with `resolveEntityQuery(...)`.

- **Remove the `schemaNames` parameter of `computeEdgeFks`** (`codegen`)
  `computeEdgeFks(schema, schemaNames)` is now `computeEdgeFks(schema)`. The
  map from schema to entity name is gone: an edge's target is always named
  by its schema class.
  _Migration:_ drop the second argument.

- **Rename `ExplainedSchema.schemaName` to `entityName`** (`codegen`)
  Codegen now calls the name of a generated entity `entityName` everywhere,
  as the runtime's `EntityMapping.entityName` already did. The JSON output of
  `explainEntSchemas` writes the key `"entityName"` where it wrote
  `"schemaName"`. The text output is unchanged and still starts each block
  with `Schema: <name>`.
  _Migration:_ read `entityName` from `ExplainedSchema`, and the
  `"entityName"` key from `explainEntSchemas -Pformat=json` output.

- **Remove `SchemaInput`** (`codegen`)
  `SchemaInput` held only the schema, so the functions that took or returned
  it now use `EntSchema` directly: `collectSchemas` returns `List<EntSchema>`,
  and `SchemaInspector.validate`, `SchemaInspector.explain`,
  `EntGenerator.generate`, `EntGenerator.writeTo` and `buildEntitySchemas`
  take one. An anonymous schema class used to fail when `SchemaInput(...)`
  was built. Now `validate` reports it, and `generate` and
  `buildEntitySchemas` throw.
  _Migration:_ pass the schema itself: `SchemaInput(User())` becomes `User()`.
  Where code read `input.schema`, use the schema. Replace `input.clientName`
  with `schema.clientName` and `input.name` with
  `schema::class.simpleName`.

- **Remove `scanForSchemas`** (`codegen`)
  Nothing called it. It was `collectSchemas` followed by finalization, and
  every consumer of the result finalizes the schemas itself.
  _Migration:_ call `collectSchemas(classpath)` and pass the result to
  `SchemaInspector.validate`, `EntGenerator.generate` or `buildEntitySchemas`.

- **Make `EdgeMetadata` a sealed interface** (`runtime`, `codegen`)
  `EdgeMetadata` is now a sealed interface with two data classes.
  `EdgeMetadata.Direct` is an edge that joins the two tables on one pair of
  columns. `EdgeMetadata.Junction` is a many-to-many edge and holds
  `junctionTableName`, `junctionSourceColumnName` and
  `junctionTargetColumnName`, which are no longer nullable. Before, one class
  held all three as nullable fields and nothing required them to be set
  together.
  _Migration:_ regenerate entity code. Handwritten code builds
  `EdgeMetadata.Direct(...)`, or `EdgeMetadata.Junction(...)` where it passed
  the junction fields. Code that read `junctionTableName != null` to find a
  many-to-many edge checks `is EdgeMetadata.Junction` instead, and reads the
  junction fields from that type.

- **Rename the fields of the schema metadata types** (`runtime`, `codegen`)
  The fields of the types a driver reads now say what they hold: a table or
  column name ends in `Name`, a yes/no field starts with `is` or `has`, and a
  map is named `keyToValue`. Values and behavior are unchanged.
  - `EntitySchema`: `table` → `tableName`, `idColumn` → `idColumnName`,
    `edges` → `edgeNameToEdgeMetadata`.
  - `ColumnMetadata`: `type` → `fieldType`, `nullable` → `isNullable`,
    `primaryKey` → `isPrimaryKey`, `unique` → `hasUniqueIndex`,
    `references` → `foreignKey`, `sensitive` → `isSensitive`,
    `default` → `defaultValue`, `json` → `jsonMetadata`.
  - `JsonColumnMetadata`: `klass` → `kotlinClass`, `kType` → `kotlinType`,
    `typeName` → `kotlinTypeName`, `mapper` → `mapperId`.
  - `ForeignKeyRef`: `table` → `targetTableName`, `column` →
    `targetColumnName`. The parameters of `resolveConstraintName` and
    `defaultConstraintName` are now `tableName` and `columnName`.
  - `IndexMetadata`: `columns` → `columnNames`, `unique` → `isUnique`,
    `where` → `whereClause`, `using` → `accessMethod`, `opclasses` →
    `operatorClasses`, `with` → `storageParameterNameToValue`.
  - `EdgeMetadata`: `targetTable` → `targetTableName`, `sourceColumn` →
    `sourceColumnName`, `targetColumn` → `targetColumnName`,
    `junctionTable` → `junctionTableName`, `junctionSourceColumn` →
    `junctionSourceColumnName`, `junctionTargetColumn` →
    `junctionTargetColumnName`.
  - `RequiredOneConstraint`: `targetTable` → `targetTableName`,
    `targetColumn` → `targetColumnName`. The parameter of `constraintName`
    is now `tableName`.

  _Migration:_ regenerate entity code. Handwritten code that builds or reads
  these types, such as a custom driver, a JSON codec or a test that builds an
  `EntitySchema`, uses the new names.

## 0.1.0-alpha.8

Upgrade the plugin and all EntKt dependencies together and regenerate the client. The per-entity rule aliases such as `UserLoadPrivacyRule` are gone: write `PrivacyRule { ... }` or `ValidationRule { ... }` inside `load`, `create`, `update` or `delete`, and name the runtime type with its viewer, client and item types for a rule class or a stored rule. UUID columns can now be sorted and range-compared.

- **Make UUID columns ordered** (`schema`, `codegen`)
  A UUID field, id or foreign key column is now an `OrderedColumn<E, UUID>`
  instead of a `GroupableScalarColumn<E, UUID>`. It gains `gt`, `gte`, `lt`,
  `lte`, `asc()`, `desc()` and `order(direction)`, and an index helper for a
  UUID column gains a range block. The order is the database's, which compares
  UUIDs by bytes; `UUID.compareTo` orders about half of all pairs differently.
  `ComparableColumn` now extends `OrderedColumn`, and `IndexRangeBuilder` takes
  any `OrderedColumn`. MIN and MAX still reject a UUID column.
  _Migration:_ regenerate entity code. Code that names the type of a UUID
  column writes `OrderedColumn<E, UUID>`, or `NullableOrderedColumn<E, UUID>`
  for a nullable one.

- **Remove the generated rule aliases** (`codegen`)
  The 14 per-entity aliases `{Entity}{Op}PrivacyRule`,
  `{Entity}{Op}BatchPrivacyRule`, `{Entity}{Op}ValidationRule` and
  `{Entity}{Op}BatchValidationRule` are no longer generated. Each was another
  name for a runtime rule type with the entity's types filled in.
  _Migration:_ regenerate entity code. A rule passed straight to `load`,
  `create`, `update` or `delete` becomes `PrivacyRule { ... }` or
  `ValidationRule { ... }`; the call supplies its types. A rule class, a rule
  kept in a value and a declared type write the runtime type out:
  `PrivacyRule<AppViewer, ReadOnlyEntClient, Item>` or
  `ValidationRule<ReadOnlyEntClient, Item>`, and `BatchPrivacyRule` or
  `BatchValidationRule` for a batch rule. `Item` is `{Entity}` for LOAD,
  `{Entity}WriteCandidate` for CREATE, `{Entity}UpdateRuleInput` for UPDATE and
  `{Entity}DeleteRuleInput` for DELETE. A label such as
  `return@UserLoadPrivacyRule` becomes `return@PrivacyRule`.

- **Give policy configs and the validation scope the client and item types** (`runtime`, `codegen`)
  `EntityPrivacyConfig`, `EntityValidationConfig` and `EntityValidationScope`
  now take the type parameters `EntityPrivacyScope` already has: the viewer
  (privacy only), the rule client, and one item type per operation. They took
  one rule type per operation before. The rule lists hold the same rules as
  before.
  _Migration:_ regenerate entity code. Handwritten code that names one of
  these types passes the client and item types instead of rule types:
  `EntityPrivacyConfig<Viewer, Client, Entity, Candidate, UpdateInput,
  DeleteInput>`, `EntityValidationConfig<Client, Candidate, UpdateInput,
  DeleteInput>`, and the same four for a subclass of `EntityValidationScope`.

## 0.1.0-alpha.7

Upgrade the plugin and all EntKt dependencies together and regenerate the client. A foreign key whose name in the database differs from the schema's now reports drift: declare the name it has with `constraintName` on the `belongsTo`, or rename the key.

- **Hold every foreign key to its name** (`schema`, `codegen`, `postgres`, `migrations`)
  The schema is now the source of truth for a foreign key's name. For a
  `belongsTo` that is `fk_<table>_<column>`, or the new optional
  `constraintName` argument (`belongsTo<User>("user_id", constraintName =
  "fk_chat_user")`). For the reverse key of a required `hasOne` it is
  `required_one_<table>_<edge>`. An equivalent key under another name used to
  be accepted. Generated migrations now report it as drift and replace it, and
  `autoDdl` refuses it and prints the rename to run. Explain output gains a
  `Constraint` column and a `constraintName` JSON key.
  _Migration:_ for each `belongsTo` key whose name differs, either declare
  the name it has with `constraintName`, or rename it with `ALTER TABLE
  <table> RENAME CONSTRAINT <old> TO <new>`. The reverse key of a required
  `hasOne` has no such argument: rename it to `required_one_<table>_<edge>`.

## 0.1.0-alpha.6

Upgrade the plugin and all EntKt dependencies together, rename `.unique()` on fields and `belongsTo` to `.uniqueIndex()`, and regenerate the client. A database whose required keys were created as `ON DELETE RESTRICT` reports drift until the keys are replaced or the edges declare `.onDelete(OnDelete.RESTRICT)`.

- **Add `.onUpdate(...)` to `belongsTo`** (`schema`, `codegen`, `postgres`, `migrations`)
  A `belongsTo` can declare its foreign key's `ON UPDATE` action with the new
  `OnUpdate` enum. An edge that declares none keeps `NO ACTION` and renders
  the same SQL as before. Explain output gains an `On Update` column in the
  text table and an `onUpdate` key in JSON. `ExplainedForeignKey` gains
  `onUpdate` as its last property, and `EdgeKind.BelongsTo` gains `onUpdate`
  before `immutable`.
  _Migration:_ a tool that reads the explain text table by column position
  needs the new column. Pass `immutable` to `EdgeKind.BelongsTo` by name.

- **Default a required `belongsTo` to `ON DELETE NO ACTION`** (`schema`, `postgres`, `migrations`)
  A required `belongsTo` with no `.onDelete(...)` now renders `ON DELETE NO
  ACTION`, which is what a bare `REFERENCES` means, instead of `ON DELETE
  RESTRICT`. `OnDelete.NO_ACTION` is new, and `OnDelete.RESTRICT` stays as an
  explicit choice. The two are no longer treated as the same action:
  generated migrations and `autoDdl` compare `ON DELETE` and `ON UPDATE`
  actions exactly. Explain output shows `NO_ACTION`.
  _Migration:_ a database whose required keys were created as `RESTRICT` now
  reports drift. Either let the next generated migration replace each key
  with a `NO ACTION` one (the drop is a manual step), or declare
  `.onDelete(OnDelete.RESTRICT)` on those edges to keep them. Handle
  `OnDelete.NO_ACTION` in any exhaustive `when`.

- **Rename the `unique()` modifier to `uniqueIndex()`** (`schema`)
  The modifier on scalar and enum fields and on `belongsTo(...)` is now
  `uniqueIndex()`, because it adds a unique index and not a `UNIQUE`
  constraint. `index(...).unique()` keeps its name. The database schema,
  index names, and generated API are unchanged.
  _Migration:_ replace `.unique()` with `.uniqueIndex()` on field and
  `belongsTo` declarations. No database migration is needed.

## 0.1.0-alpha.5

Upgrade the plugin and all EntKt dependencies together, declare each schema's `id` as a property, and regenerate the client.

- **Throw `SchemaCollectionException` from `collectSchemas`** (`codegen`)
  `collectSchemas`, and `scanForSchemas` through it, now throws
  `SchemaCollectionException` for every failure. It used to throw
  `IllegalStateException` for schemas that could not be loaded and let other
  exceptions through unchanged. The message is the same, and the original
  exception is the cause.
  _Migration:_ catch `SchemaCollectionException` where you caught
  `IllegalStateException` or `Exception` around these calls.

- **Give `FlywayMigrationWorkflow` methods and results explicit names** (`flyway`)
  `validate` is now `detectSchemaDrift` and returns a `SchemaDriftResult`
  (was `DriftResult`). `generate` is now `generateNextMigrationFile` and
  returns a `MigrationGenerationResult` (was `GenerateResult`). The CLI
  commands and the Gradle tasks keep their names.
  _Migration:_ rename the calls and the result types. Arguments and the
  contents of the results are unchanged.

- **Read migration version numbers of any size** (`migrations`, `flyway`)
  `parseVersionNumber` returns `BigInteger?` instead of `Int?`. A version
  above `Int.MAX_VALUE`, such as a timestamp in
  `V20261201093000__create_users.sql`, used to be ignored, so the Flyway
  workflow numbered the next migration from the remaining files. It now
  writes the highest version plus one.
  _Migration:_ callers of `parseVersionNumber` handle a `BigInteger`. Nothing
  changes for projects whose versions fit in an `Int`.

- **Declare the schema id as a property** (`schema`)
  `EntSchema.id` is an abstract property instead of the abstract function
  `id()`, matching how fields, edges, and indexes are declared. A schema
  still has to declare exactly one id.
  _Migration:_ in every schema, replace `override fun id() = EntId.long()`
  with `override val id = EntId.long()`, and likewise for `int()`, `uuid()`,
  and `string()`. Code that reads a schema's id uses `schema.id` instead of
  `schema.id()`.

- **Pass action-hook batches without copying them** (`runtime`)
  `runActionHooks` hands every hook the list it was given instead of an
  unmodifiable copy. Batch `afterCreate`, `afterUpdate`, `beforeDelete`, and
  `afterDelete` hooks therefore receive the operation's own list.
  _Migration:_ none for hooks that only read their batch. A hook must not
  modify the list it receives or keep it to modify later.

- **Copy client configuration instead of resolving it into a second type** (`codegen`)
  The generated `ResolvedEntClientConfig` is removed. `EntClientConfig` and
  `EntClientInterceptors` have an internal `deepCopy()`, and `EntClient` is
  constructed from a copy of the `EntClientConfig` its lambda configured. A
  configuration scope kept by the application still cannot change a client
  that already exists.
  _Migration:_ regenerate entity code. Nothing changes for code that
  configures a client through `EntClient(driver) { ... }`.

- **Copy interceptor configuration instead of resolving it into a second type** (`runtime`, `codegen`)
  `ResolvedEntInterceptorsConfig` is removed. `EntInterceptorsConfig` has
  `deepCopy()` in place of `resolveForInternalUse()`, and
  `ReadQueryExecutionHost.entityInterceptors` and `ReadQueryCompiler` take an
  `EntInterceptorsConfig`. `EntInterceptorsConfig.globals()` returns the
  configuration's own list instead of a new copy on each call. A client still
  copies its interceptor configuration when it is constructed, so an
  interceptors scope kept by the application cannot change a client that
  already exists.
  _Migration:_ regenerate entity code. Handwritten internal wiring should pass
  an `EntInterceptorsConfig` where it passed a `ResolvedEntInterceptorsConfig`
  and call `deepCopy()` instead of `resolveForInternalUse()`.

- **Copy hook configuration instead of resolving it into a second type** (`runtime`, `codegen`)
  `ResolvedEntityHooks` and the generated `ResolvedEntClientHooks` are removed.
  `EntityHooks` has `deepCopy()` in place of `resolveForInternalUse()`, and
  generated repository constructors take an `EntityHooks`. The hook registries
  expose their hooks through an internal `hooks` property in place of
  `snapshotForInternalUse()`, which returned an unmodifiable copy. A client
  still copies its hook configuration when it is constructed, so a hooks scope
  kept by the application cannot change a client that already exists.
  _Migration:_ regenerate entity code. Handwritten internal wiring should pass
  an `EntityHooks` where it passed a `ResolvedEntityHooks`, call `deepCopy()`
  instead of `resolveForInternalUse()`, and read `registry.hooks` instead of
  `registry.snapshotForInternalUse()`.

- **Copy policy configuration instead of resolving it into a second type** (`runtime`, `codegen`)
  `ResolvedEntityPrivacyConfig`, `ResolvedEntityValidationConfig`, and the
  generated `ResolvedEntClientPolicies` are removed. `EntityPrivacyConfig` and
  `EntityValidationConfig` are now concrete classes with `deepCopy()` in place of
  `resolveForInternalUse()`. The per-entity `{Entity}PrivacyConfig` and
  `{Entity}ValidationConfig` classes are no longer generated; generated code
  names the runtime classes with the entity's rule types, as it already does
  for `EntityHooks`. Generated repository constructors and the mutation
  operation factories take those config types. A client still copies its policy
  configuration when it is constructed, so a policy scope kept by the
  application cannot change a client that already exists; the copy's rule lists
  are no longer unmodifiable.
  _Migration:_ regenerate entity code. Handwritten internal wiring should pass
  an `EntityPrivacyConfig` or `EntityValidationConfig` where it passed the
  resolved type, call `deepCopy()` instead of `resolveForInternalUse()`, and
  construct `EntityPrivacyConfig<...>` or `EntityValidationConfig<...>` directly
  where it used a generated `{Entity}PrivacyConfig` or `{Entity}ValidationConfig`.

## 0.1.0-alpha.4

Upgrade the plugin and all EntKt dependencies together, set `viewerType`, and regenerate the client.

- **Bind generated code to an application-defined viewer type** (`runtime`, `codegen`, `gradle-plugin`, `ent-explorer`)
  The runtime no longer defines who a viewer is. `Viewer`, `Viewer.Anonymous`,
  `Viewer.User`, and the ID helpers `userOrNull()`, `userIdOrNull()`,
  `stringIdOrNull()`, `intIdOrNull()`, `longIdOrNull()`, and `uuidIdOrNull()`
  are removed. The application declares its own viewer type and names it with
  the new, required `viewerType` option. Generated terminals, rule aliases,
  hook states, and interceptor registration are bound to that type, so they
  take `ViewerContext<AppViewer>`. `GenerateMain` takes `viewerType` as its
  third argument, ahead of `jsonMapper` and `generateEntExplorer`, and
  `EntGenerator` takes it as its second constructor parameter.
  `ent-explorer-core` is generic over the viewer: `EntExplorer<Viewer, C>`,
  `EntExplorerEntity<Viewer, C>`, and `EntExplorerConfig<Viewer>`. Its
  `viewerContext { }` provider no longer defaults to an anonymous viewer;
  constructing an `EntExplorer` without one throws `IllegalArgumentException`.
  _Migration:_ declare a public, top-level, non-generic viewer type, such as
  `data class AppViewer(val userId: UUID?)`, and set
  `entkt { viewerType.set("com.example.auth.AppViewer") }`. If you run
  `GenerateMain` directly, pass the name as the third argument and move
  `jsonMapper` and `generateEntExplorer` to the fourth and fifth. Replace
  `Viewer.User(id)` and `Viewer.Anonymous` with values of your type, replace
  `Viewer` type arguments with your type
  (`PrivacyRuleContext<AppViewer, ReadOnlyEntClient>`), and replace the ID
  helpers with properties of your type (`context.viewer.userId`). If the ID is
  nullable, resolve it before comparing it with a nullable column, because
  `null == null` is true. Give every `EntExplorer` a `viewerContext { }`
  provider, and name the viewer where you declare its type:
  `EntExplorer<AppViewer, EntClient>`.

- **Thread the viewer type through the runtime** (`runtime`, `codegen`)
  `ViewerContext` is now `ViewerContext<out Viewer : Any>`, and every runtime
  type that carries it takes `Viewer` as its first type parameter:
  `PrivacyRuleContext<Viewer, Client>`, `PrivacyRule<Viewer, Client, Item>`,
  `BatchPrivacyRule`, `ContextPrivacyRule<Viewer, Client>`,
  `QueryContext<Viewer>`, `QueryInterceptor<Viewer, E>`,
  `GlobalQueryInterceptor<Viewer>`, the repository, query-builder, and
  pending-mutation base classes, and the internal mutation and read plumbing.
  Generated code binds `Viewer` to the runtime's `Viewer`, so generated
  signatures change only by that type argument and behavior is unchanged.
  `ViewerContext.PrivacyBypass` is a `ViewerContext<Nothing>` and is accepted
  by every terminal.
  _Migration:_ add `Viewer` as the first type argument wherever application
  code names one of these types: `PrivacyRuleContext<Viewer, ReadOnlyEntClient>`
  in class-style rules, `ContextPrivacyRule<Viewer, ReadOnlyEntClient>`,
  `QueryInterceptor<Viewer, User>`,
  `PendingCreateMutation<Viewer, UserCreateDraft, User>`, and
  `ViewerContext<Viewer>` in signatures and fields. Rules and interceptors
  written as lambdas inside the generated DSL need no change. An interceptor
  that ignores the viewer can be declared as `QueryInterceptor<Any, E>`, as
  `ExcludeDeleted` now is.

- **Move privacy bypass from `Viewer` to `ViewerContext`** (`runtime`, `ent-explorer`)
  `ViewerContext` is now a sealed pair: `ViewerContext.AsViewer(viewer)` runs an
  operation as a viewer, and `ViewerContext.PrivacyBypass` skips generated
  privacy checks. `Viewer.PrivacyBypass` is removed, and a bypass can only be
  built with `ViewerContext.privacyBypass_DANGEROUS(reason)`. Privacy rules
  never run for a bypass, so `PrivacyRuleContext.viewerContext` is now a
  `ViewerContext.AsViewer` and `PrivacyRuleContext.viewer` exposes its viewer.
  `ValidationRuleContext.readViewerContext` is typed
  `ViewerContext.PrivacyBypass`. Bypass behavior is unchanged.
  _Migration:_ replace `ViewerContext(viewer)` with
  `ViewerContext.AsViewer(viewer)`, and
  `ViewerContext(Viewer.PrivacyBypass(reason))` with
  `ViewerContext.privacyBypass_DANGEROUS(reason)`. Hooks and query interceptors
  that read `viewerContext.viewer` must branch on the context's case first,
  because they also run for a bypass. Code that matched `Viewer.PrivacyBypass`
  matches `ViewerContext.PrivacyBypass` instead. Internal integrations call the
  privacy evaluators with the viewer context and rule client
  (`evaluate(viewerContext, client, ...)`); the evaluator builds the
  `PrivacyRuleContext`.

- **Rename Ent Viewer to Ent Explorer** (`ent-explorer`, `codegen`, `gradle-plugin`)
  The read-only browser tool is now called Ent Explorer, so "viewer" refers
  only to who an operation runs as. Modules, coordinates, packages, types,
  generated names, Spring bean names, and the build option are renamed. The
  tool's behavior and its default `/_ent` mount path are unchanged, and its
  page title is now "EntKt Explorer".
  _Migration:_ depend on `io.entkt:ent-explorer-core` and
  `io.entkt:ent-explorer-spring` instead of the `ent-viewer` coordinates.
  Import from `entkt.explorer` and `entkt.explorer.spring`, and replace the
  `EntViewer` prefix with `EntExplorer` on every type (`EntExplorer`,
  `EntExplorerConfig`, `EntExplorerEntity`, `EntExplorerPrincipalResolver`,
  and so on). Generated `{Entity}ViewerEntity` objects are now
  `{Entity}ExplorerEntity`, and `GeneratedEntViewerRegistry` is
  `GeneratedEntExplorerRegistry`. In the build, replace
  `entkt { viewer.set(true) }` with `entkt { generateEntExplorer.set(true) }`;
  `EntGenerator(viewer = ...)` becomes `EntGenerator(generateEntExplorer = ...)`.
  The Spring beans `entViewerRoutes` and `entViewerPrincipalResolver` are now
  `entExplorerRoutes` and `entExplorerPrincipalResolver`.

- **Evaluate validation with one runtime evaluator** (`runtime`)
  `ValidationEvaluator` runs one rule list over an operation's inputs and
  returns each input's violations. It replaces `MutationValidationEvaluator`,
  `ValidationDecisionEvaluator`, the standalone batch-evaluation and
  correlation functions, and `ValidationEvaluation`/`ValidationOutcome`.
  Validation rules and policy DSL behavior are unchanged, including UPDATE
  deriving from CREATE.
  _Migration:_ internal integrations should construct
  `ValidationEvaluator(entityName, operation, rules)` and read the violation
  list for each input. `UpdateMutationOperation` takes a second, optional
  evaluator for the CREATE rules, used when UPDATE validation derives from
  CREATE. The evaluator uses the rule list it is given without copying it.

- **Alias DELETE rule inputs to the runtime `DeleteRuleInput`** (`runtime`, `codegen`)
  `${Entity}DeleteRuleInput` is now a type alias for
  `DeleteRuleInput<${Entity}, ${Entity}WriteCandidate>` instead of a generated
  data class. Rules still read `item.entity` and `item.candidate`.
  `${Entity}UpdateRuleInput` stays a generated class and implements the new
  `UpdateRuleInput<${Entity}>` marker.
  _Migration:_ regenerate code. Kotlin rules are unchanged; Java rules and class
  literals must name `DeleteRuleInput` instead of the per-entity class.
  Handwritten internal wiring should use `DeleteRuleInput` where it used
  `DeleteRuleCandidate`, and return the UPDATE rule input from
  `UpdateMutationAdapter.prepare` as the prepared state: the adapter and
  `UpdateMutationOperation` replace their state type parameter with one bounded
  by `UpdateRuleInput<Entity>`, and `PreparedUpdateState` is removed. The
  UPDATE and DELETE operation factories no longer take a `ruleInput` conversion.

- **Use operation-specific runtime privacy evaluators** (`runtime`, `codegen`)
  `LoadPrivacyEvaluator`, `CreatePrivacyEvaluator`, `UpdatePrivacyEvaluator`, and
  `DeletePrivacyEvaluator` accept only their operation's rules and settings.
  UPDATE and DELETE decide whether CREATE rules participate.
  `MutationPrivacyEvaluator`, `PrivacyDecisionEvaluator`, and the standalone
  batch-evaluation and correlation functions are removed. Privacy rules and
  policy DSL behavior are unchanged.
  _Migration:_ internal integrations should construct the appropriate evaluator
  with the entity name and rule lists, then call `evaluate`. Pass CREATE rules
  and the derivation flag to UPDATE/DELETE instead of a fallback evaluator.
  Custom mutation-operation wiring receives the evaluator directly. The
  evaluators and `EntityRepository` use the rule lists they are given without
  copying them, so pass lists that do not change afterwards; the resolved
  configuration's lists already qualify. Regenerate code to update the bindings.

- **Match mutation inputs to schema nullability** (`codegen`)
  Create/update draft properties and before-hook setters now reject `null` at
  compile time for non-nullable fields and required relationship IDs. Hook states
  expose `FieldPatch<T>` for those fields and `FieldPatch<T?>` for nullable fields.
  Reading an unset non-nullable create property throws `IllegalStateException`.
  _Migration:_ regenerate code, supply non-null values, and use `isSet(Entity.field)`
  before reading an incomplete create draft. Leave fields unassigned to use defaults
  or preserve existing update values; hooks can use `unsetField()` to remove an
  assignment. Nullable fields still accept explicit `null`.

- **Delete individual entities by ID** (`runtime`)
  Repositories no longer expose `delete(viewerContext, entity)`.
  _Migration:_ use `deleteById(viewerContext, entity.id)`, which returns
  `MutationResult<Boolean>`: `true` when this call deletes the row and `false`
  when it is already absent. Privacy, validation, and hooks are unchanged.

- **Use immutable `Bytes` for binary fields** (`schema`, `codegen`, `postgres`)
  `bytes(...)` now exposes `entkt.types.Bytes` instead of `ByteArray` in entities,
  drafts, hooks, rule inputs, predicates, and driver row maps. Values compare by
  content and cannot be changed through a retained array.
  _Migration:_ regenerate code, wrap array inputs with `Bytes.of(array)`, and use
  `value.toByteArray()` when calling array-based APIs. Replace explicit binary
  field types with `Bytes` or `Bytes?`, and adapt any entity serialization that
  relied on built-in byte-array handling. PostgreSQL `bytea` storage is unchanged;
  no database migration is needed. JSON fields declared as `json<ByteArray>(...)`
  are unchanged.

- **Use cardinality-specific collection read results** (`runtime`, `codegen`)
  `all()` now returns `ReadCollectionResult<T>`, including traversal, read-only,
  indexed, and locking queries. Completed collections retain each root's success
  or privacy denial; whole-query failures expose no entries. Authorized roots'
  selected edges load even when another root is denied.
  _Migration:_ regenerate code and replace explicit `ReadResult<List<T>>` types
  with `ReadCollectionResult<T>`. Match `Completed` / `Failed` instead of
  `Success` / `Failed`; `Completed.entities()` returns the individual outcomes.
  Existing `.getOrThrow()` and transaction `.orRollback()` calls remain strict.
  Opt into `.deniedAsNull()` before either projection for `List<T?>` null slots.
  Singular reads and `visibleOrNull()` are unchanged.

- **Register context-only privacy rules through the shared methods** (`runtime`)
  `ContextPrivacyRule` now implements `PrivacyRule`, so context-only, scalar,
  and batch rules can be mixed in the same vararg call.
  _Migration:_ Java callers replace `loadContextRule`, `createContextRule`,
  `updateContextRule`, and `deleteContextRule` with `load`, `create`, `update`,
  and `delete`. Existing Kotlin rule instances still register directly; wrap
  inline context-only lambdas in `ContextPrivacyRule { context -> ... }`.

## 0.1.0-alpha.3

Upgrade the plugin and every EntKt dependency together, then regenerate code.

- **Use exact foreign-key column names in `belongsTo`** (`schema`, `codegen`)
  The string names the physical column; EntKt no longer appends `_id`.
  _Migration:_ replace `belongsTo<User>("author")` with
  `belongsTo<User>("author_id")` to preserve an existing `author_id` column.
  With `.field(...)`, use the explicit field's column name. This declaration
  change does not require a database migration when the column name is preserved.

- **Derive relationship names from their delegated properties** (`schema`, `codegen`)
  `hasOne`, `hasMany`, and `manyToMany` no longer accept a name string.
  Every relationship, including `belongsTo`, uses its Kotlin property name
  verbatim as its logical name, independently of storage column names.
  _Migration:_ use `val testCases by hasMany<TestCase>()` and analogous
  declarations. Regenerate code and update helper names or string-based edge
  lookups if the previous name differed from the property. Keep physical
  table, foreign-key, and junction mappings unchanged to avoid schema drift.

- **Register scalar and batch rules through one vararg method** (`codegen`)
  Each privacy and validation operation now accepts scalar and batch rule
  instances together, in registration order. Separate scalar overloads are removed.
  _Migration:_ wrap inline scalar lambdas in `PrivacyRule { context, item -> ... }`
  or `ValidationRule { context, item -> ... }` (or their generated typealiases).
  Existing rule instances can still be passed directly.

- **Preserve database conflict classification through mutations** (`runtime`)
  A classified database conflict propagated from a hook's read, returned-entity
  loading, or owned transaction commit now uses `EntMutationDatabaseConflictException`
  instead of `EntUnexpectedMutationException`. It implements `EntConflictFailure`
  and retains the enclosing mutation's write state, including committed or uncertain outcomes.
  _Migration:_ add the new subtype to exhaustive `when` expressions over
  `EntMutationException` or `EntConflictFailure`. Check write/transaction state before considering retries;
  the conflict marker alone does not establish retry safety.

- **Classify database conflicts across reads and transaction commit** (`runtime`, `postgres`)
  Recognized read and commit conflicts now use `EntDatabaseConflictException`
  instead of exposing a raw PostgreSQL exception. It and the existing mutation
  `EntConflictException` implement `EntConflictFailure`. Server-confirmed
  serialization/deadlock rejections at commit now report `NotCommitted` rather
  than `OutcomeUnknown`.
  _Migration:_ update handlers that catch raw PostgreSQL exceptions from read
  or transaction projections. Use the typed conflict's `code`/`cause` for diagnostics,
  and check transaction outcome before considering retries. Uncertain outcomes
  still throw `EntTransactionOutcomeUnknownException`; no automatic retries are added.

## Earlier changes (through 0.1.0-alpha.2)

- **Expose field uniqueness only on supported builders** (`schema`)
  `.unique()` is no longer a member of the common `FieldBuilder`. Scalar and
  enum builders retain it; JSON and pgvector fields reject it at compile time
  instead of during schema construction.
  _Migration:_ remove unsupported `.unique()` calls on JSON/vector fields.
  Helpers that configure uniqueness must accept a supported concrete builder
  instead of an arbitrary `FieldBuilder`. Index APIs and database storage are
  unchanged.

- **Preserve the JSON type in field builders** (`schema`)
  Both JSON declaration overloads now return `JsonFieldBuilder<T>` and retain
  the declared type on `FieldHandle<T>`, including nested generic types.
  _Migration:_ add the value type to explicit builder annotations, such as
  `JsonFieldBuilder<Metadata>`, or use `JsonFieldBuilder<*>` for inspection.
  Inferred declarations, generated value types, serialization, and database
  storage are unchanged.

- **Use `string()` and `instant()` for text and timestamp fields** (`schema`, `runtime`)
  The redundant `text()` builder and `FieldType.TEXT` are removed. `time()`,
  `TimeFieldBuilder`, and `FieldType.TIME` are renamed to `instant()`,
  `InstantFieldBuilder`, and `FieldType.INSTANT`, without compatibility aliases.
  _Migration:_ replace `text(...)` with `string(...)` and `time(...)` with
  `instant(...)`, including in mixins; update explicit builder and metadata
  references, then regenerate code. PostgreSQL storage remains `text` and
  `timestamptz`, and timestamp defaults retain their existing behavior. No
  database migration is required.

- **Preserve the enum type in field builders** (`schema`)
  `EnumFieldBuilder<E>` retains the declared enum type through modifiers,
  delegated properties, and mixins. Defaults from another enum now fail at
  compile time instead of schema construction.
  _Migration:_ add the enum type to explicit builder annotations, such as
  `EnumFieldBuilder<Status>`. Inferred declarations are unchanged; no database
  migration is required.

- **Move field validators from schemas to client policies** (`schema`, `runtime`, `codegen`)
  Field-builder validators and `entkt.schema.Validator` / `ValidatorSpec` /
  `Validators` are removed. Runtime helpers return ordinary validation rules;
  the client registration DSL is unchanged.
  _Migration:_ remove `.minLength(...)`, `.maxLength(...)`, `.notEmpty()`,
  `.match(...)`, `.min(...)`, `.max(...)`, and sign modifiers from schemas.
  Register replacements such as `create(minLength(UserWriteCandidate::name, 2))`
  in a policy on every relevant client. Use `matches` for the old `.match`;
  numeric bounds now use the property's numeric type. Add
  `updateDerivesFromCreate()` for shared candidate invariants, or explicit update
  rules for changed-field-only checks. Configured rules now run after privacy,
  aggregate violations, and derived update rules check unchanged fields too.
  Required-field and storage-shape checks remain automatic. Regenerate code;
  this change does not require a database migration. See
  [Field Validation Rules](../07-validation.md#field-validation-rules).

- **Bind mutation candidates to their entity** (`runtime`, `codegen`)
  Generated `${Entity}WriteCandidate` types now implement `WriteCandidate<Entity>`.
  CREATE/DELETE operations, their converters, and `DeleteRuleCandidate` require
  a candidate for the same entity; `PreparedCreate` requires a write candidate.
  _Migration:_ regenerate entity code. Handwritten candidates must implement
  `WriteCandidate<YourEntity>`, and generic wiring must propagate that bound.
  `RuleClient` remains unconstrained, and mutation behavior is unchanged.

- **Run hooks with top-level functions instead of runner objects** (`runtime`, `codegen`)
  `HookRunner` and `MutationHookRunner` are removed. Mutation operations receive
  hook lists and execute them through `runActionHooks` and `runTransformingHooks`,
  both in `HookExecution.kt`. Hook registries produce immutable snapshots once
  during configuration resolution; operations retain those lists directly.
  _Migration:_ regenerate entity code. Handwritten internal wiring should pass
  hook lists instead of runner instances. Use `EntityHooks.resolveForInternalUse()`
  to obtain resolved registrations; it no longer takes an entity name, and
  `ResolvedEntityHooks` construction is internal. Transforming-hook execution
  takes a `MutationBatch` and preserves its correspondence. Lifecycle diagnostics
  are derived from the operation's entity mapping; ordering and failures are unchanged.

- **Construct UPDATE operations in repositories** (`codegen`)
  Generated repositories now construct `UpdateMutationOperation` directly,
  injecting the schema adapter, rule evaluators, and hooks. `${Entity}UpdateAdapter`
  takes only a database driver and no longer exposes `updateOperation`.
  The existing private hook-state converter now belongs to the repository.
  _Migration:_ regenerate entity code. Handwritten internal wiring should
  construct the operation directly with `${Entity}UpdateAdapter(driver)`.
  Application update calls, hook ordering, and mutation behavior are unchanged.

- **Name hook contracts by their return behavior** (`runtime`)
  `Hook<T>` / `BatchHook<T>` are now `ActionHook<T>` / `BatchActionHook<T>`;
  they perform work without returning replacement state. `MutationHook<T>` /
  `BatchMutationHook<T>` are now `TransformingHook<T>` / `BatchTransformingHook<T>`;
  each returned state is passed to the next hook. Neither contract promises
  purity. Registry types are now `ActionHookRegistry` and
  `TransformingHookRegistry`.
  _Migration:_ update imports and explicit hook types. Replace `batchHook`
  with `batchActionHook` and `batchMutationHook` with `batchTransformingHook`.
  Lifecycle names and trailing-lambda registration syntax are unchanged,
  as are hook ordering, batch correspondence, and failure behavior.

- **Inject DELETE dependencies directly into operations** (`runtime`, `codegen`)
  `DeleteMutationSpec` is removed. Both DELETE operations receive their entity
  descriptor, converter, evaluators, and before/after hook runners directly.
  Bulk DELETE derives its ID column from the descriptor and receives a
  `ReadQueryExecutor` instead of a generated-query factory. It constructs its
  candidate query directly in runtime; scalar DELETE has no query dependency.
  _Migration:_ regenerate entity code. Handwritten internal wiring should pass
  the descriptor and hook runners to operation constructors instead of creating
  a spec, and inject a `ReadQueryExecutor` bound to the same driver and client
  into `DeleteManyMutationOperation`. Deletion, interceptor behavior, hook
  ordering, and transaction checks are unchanged.

- **Construct mutation validation evaluators directly** (`runtime`, `codegen`)
  `MutationValidationEvaluator` and `ValidationDecisionEvaluator` are concrete
  runtime classes. Their `*ForInternalUse` factories are removed. CREATE passes
  its rule list directly to the mutation evaluator constructor; UPDATE/DELETE
  inject typed decision evaluators for their input conversions. The outer
  evaluator supplies diagnostics to both primary and additional rules, and all
  validation errors retain their existing subject and rule order.
  _Migration:_ regenerate entity code. Handwritten internal wiring should use
  the constructors; pass `lifecycle` only to `MutationValidationEvaluator`, and
  bind input conversions in `ValidationDecisionEvaluator(rules, converter)`.

- **Bind rule-ready mutation inputs without identity converters** (`runtime`, `codegen`)
  CREATE privacy and validation wiring no longer supplies `freshItem` identity
  callbacks. `MutationPrivacyEvaluator<RuleClient, State>` accepts rules over
  `State` directly; conversions for compound UPDATE/DELETE inputs are bound in
  its existing primary `PrivacyDecisionEvaluator`. Validation offers a matching
  direct-input overload. Rule evaluation and input-sharing semantics are unchanged.
  _Migration:_ regenerate entity code. Handwritten privacy wiring should drop
  the evaluator's third type argument and omit identity converters; bind actual
  input conversions through `primary = PrivacyDecisionEvaluator(rules, converter)`.

- **Pass CREATE candidates directly and share mutation rule values** (`codegen`)
  `${Entity}CreateRuleInput` is no longer generated. Scalar CREATE privacy and
  validation rules receive `${Entity}WriteCandidate`; batch rules receive
  `RuleBatch<WriteCandidate>`. Derived CREATE rules receive the UPDATE/DELETE
  candidate directly. Mutation rules no longer receive per-rule defensive
  copies of entities, candidates, patches, byte arrays, typed JSON, or edge
  changes. Treat all rule inputs and nested values as read-only: mutating them
  can affect later decisions and the pending database write. Preparation still
  detaches caller-owned mutable inputs, and batch membership/order remains
  protected.
  _Migration:_ regenerate entity code, replace explicit `PostCreateRuleInput`
  types with `PostWriteCandidate`, and change CREATE-rule accesses from
  `item.candidate.foo` to `item.foo`. Make application-owned copies for mutable
  scratch data; use before-hooks for intended transformations. UPDATE/DELETE
  input wrappers and the named scalar/batch rule aliases remain.

- **Supply mutation rule clients at execution time** (`runtime`, `codegen`)
  Mutation privacy and validation evaluators no longer capture a
  `ruleClientProvider`. They receive `PrivacyRuleContext` or
  `ValidationRuleContext` per evaluation. Runtime mutation operations carry a
  `RuleClient` type parameter, and the executor receives that concrete client
  per invocation. Owned transactions use their transaction-scoped read client.
  _Migration:_ regenerate entity code; application CRUD calls are unchanged.
  Handwritten internal operation wiring must supply `ruleClient` to executor
  calls and pass the matching context to evaluator calls.

- **Construct mutation privacy evaluators directly** (`runtime`, `codegen`)
  `MutationPrivacyEvaluator` and `PrivacyDecisionEvaluator` are concrete runtime
  classes. Their `*ForInternalUse` factories are removed. The mutation evaluator
  derives diagnostics from its entity mapping and `PrivacyOperation`; CREATE-rule
  fallbacks reuse the primary evaluation's rule context.
  _Migration:_ regenerate entity code. Handwritten internal wiring should use
  the constructors and pass `entity`/`operation` instead of diagnostic strings;
  fallback wiring no longer takes a client provider or lifecycle label.

- **Pass entities directly to LOAD privacy rules** (`codegen`, `runtime`)
  `${Entity}LoadPrivacyItem` is no longer generated. Scalar LOAD rules receive
  the entity itself, and batch LOAD rules receive `RuleBatch<Entity>`.
  `LoadPrivacyEvaluator` no longer takes an item type or conversion callback.
  Mutation privacy and validation inputs are unchanged.
  _Migration:_ regenerate entity code, replace explicit `PostLoadPrivacyItem`
  types with `Post`, and change LOAD-rule field accesses from `item.entity.foo`
  to `item.foo`. Keep the generated scalar and batch LOAD rule aliases.

- **Treat LOAD privacy inputs as read-only shared values** (`codegen`)
  LOAD rules now receive the original entity without per-rule defensive copies of
  byte arrays or typed JSON. Mutating a LOAD input can affect later rules and
  returned data, including LOAD checks after mutations. Mutation preparation
  and mutation privacy/validation snapshots are unchanged.
  _Migration:_ regenerate entity code and remove mutations of LOAD-rule inputs;
  make application-owned copies when a rule needs mutable scratch data.

- **Resolve client configuration and reuse generic entity hooks** (`codegen`, `runtime`)
  Generated clients now resolve mutable hook, privacy, validation, and
  interceptor DSL values into detached immutable runtime configuration before
  constructing repositories. Generated `${Entity}Hooks` holder classes are
  replaced by `EntityHooks<Mutation, CreateHookContext, UpdateHookContext,
  Entity>`.
  _Migration:_ change helper parameters that name `${Entity}Hooks` to the
  corresponding parameterized `EntityHooks` type.

- **Separate update drafts from executable update mutations** (`codegen`, `runtime`)
  Generated `${Entity}Update` classes are replaced by state-only
  `${Entity}UpdateDraft` values. Repository `update(id) { ... }` now returns a
  generic `PendingUpdateMutation<Draft, Entity>` whose `configure { ... }`, `save()`,
  and `saveAndLoad()` methods own the operation. The mutation is single-use,
  matching `PendingCreateMutation`; its first save terminal consumes it.
  _Migration:_ replace explicit `${Entity}Update` type references with
  `${Entity}UpdateDraft`, keep configuration inside `update { ... }` or
  `.configure { ... }`, and invoke `save(viewerContext)` or
  `saveAndLoad(viewerContext)` on the returned `PendingUpdateMutation`.

- **Remove generated raw query terminals** (`codegen`)
  Generated query builders no longer expose `rawCount`, `rawExists`,
  `rawMin` / `rawMax` / `rawSum` / `rawAvg`, or their grouped `*By`
  variants. Generated reads now have one entity-materializing privacy model.
  _Migration:_ use `firstOrNull(viewerContext)` for existence and
  `all(viewerContext)` plus Kotlin collection operations for counts and
  aggregates. When the calculation intentionally includes rows hidden from
  the application viewer, pass
  `ViewerContext.privacyBypass_DANGEROUS(reason)` to that entity terminal.

- **Pass `ViewerContext` explicitly to every entity operation** (`runtime`, `codegen`, `ent-viewer`)
  Ambient `PrivacyContext` lookup and generated client-scoping APIs have been
  removed. Generated clients, transaction clients, executors, and rule-read
  clients are now long-lived and contextless; every read, create/update save,
  delete, and bulk terminal takes a context-first
  `ViewerContext`. The exact supplied instance flows through interceptors,
  privacy rules, hooks, eager loads, transactions, and returned-entity LOAD
  checks. Validation rules expose a separate privacy-bypassing
  `readViewerContext`, and Ent Viewer configuration is now `viewerContext`.
  _Migration:_ replace `PrivacyContext` with
  `entkt.runtime.privacy.ViewerContext`; remove client `privacyContext { ... }`,
  `currentPrivacyContext()`, `withPrivacyContext`, and block-scoped bypass
  calls; construct a context at the request/job boundary and pass it as the
  first argument to every executing terminal. In privacy rules and create/update
  hooks, pass `context.viewerContext` to nested operations; in validation rules,
  pass `context.readViewerContext`. Replace bypass blocks with
  `ViewerContext.privacyBypass_DANGEROUS(reason)` and pass that value directly.
  Rename Ent Viewer configuration from `privacyContext { request -> ... }` to
  `viewerContext { request -> ... }`.

- **Pass Ent Viewer entity lists directly** (`ent-viewer`, `codegen`)
  `EntViewerRegistry` has been removed, and `GeneratedEntViewerRegistry` is now
  the generated `List<EntViewerEntity<EntClient>>` itself.
  _Migration:_ pass the generated value unchanged at positional call sites; for
  custom registries, pass their `entities` list directly to `EntViewer`.

- **Use one `ReadOnlyEntClient` in all rule contexts** (`codegen`)
  `EntPrivacyReadClient`, `EntValidationReadClient`, and `EntReadClient` have
  been replaced by one stable, contextless `ReadOnlyEntClient`. The client type
  no longer implies a privacy posture; each terminal's explicit `ViewerContext`
  determines the read behavior.
  _Migration:_ change rule and helper signatures to `ReadOnlyEntClient`, pass
  `context.viewerContext` for viewer-scoped rule reads, and pass
  `context.readViewerContext` for validation bypass reads.

- **Construct generated repositories with complete client configuration** (`codegen`, `runtime`)
  Generated repository constructors are now internal and receive their client,
  hooks, privacy rules, and validation rules up front. Repositories no longer
  expose attach/apply/copy wiring methods or implement the runtime
  `CreateMutationSpec`; create execution receives a separate immutable spec.
  The public client constructor snapshots every hook, privacy, validation, and
  interceptor registry before constructing repositories, so retained DSL
  scopes cannot mutate a live client or any client derived from it.
  _Migration:_ construct repositories through `EntClient` instead of calling a
  `${Entity}Repo` constructor directly. Internal integrations that implemented
  `CreateMutationSpec` should instantiate it with the entity mapping, draft
  resolver, hook lists, and CREATE privacy and validation rule lists. Generated
  repositories now pass each draft's hook views separately; `MutationExecutor`
  owns rule evaluation, persistence, and returned-entity LOAD authorization.

- **Separate create drafts from executable create mutations** (`codegen`, `runtime`)
  Generated `${Entity}Create` builders are replaced by state-only
  `${Entity}CreateDraft` values. Repository `create { ... }` now returns a
  generic `PendingCreateMutation<Draft, Entity>` whose `configure { ... }`, `save()`,
  and `saveAndLoad()` methods own the executable operation. Draft fields are
  nullable while the draft is incomplete, reading an unspecified field returns
  `null`, and `isSet(Entity.field)` distinguishes unspecified from explicitly
  assigned `null`. A create mutation is single-use: its first save terminal
  consumes it, and later configuration or save attempts throw
  `EntMutationAlreadyConsumedException`. `createMany` blocks configure plain
  drafts and no longer expose scalar save terminals.
  _Migration:_ replace explicit `${Entity}Create` type references with
  `${Entity}CreateDraft`; move conditional changes after `create { ... }` into
  `.configure { ... }`; guard reads that must distinguish omission with
  `isSet(Entity.field)`; and move any `save()` / `saveAndLoad()` call out of a
  `create` or `createMany` configuration block and onto the returned mutation.

- **Rename eager LOAD-denial path types around selected edges** (`runtime`)
  Related-entity LOAD denials now report `LoadDenialOrigin.SelectedEdgePath`
  containing `SelectedEdgeStep` values; the names distinguish the complete path
  from each individual edge and align with the selected-graph API.
  _Migration:_ replace `LoadDenialOrigin.EagerEdge(path)` with
  `LoadDenialOrigin.SelectedEdgePath(steps)`, replace `EagerEdgeStep` with
  `SelectedEdgeStep`, and read the path through `steps` instead of `path`.

- **Rename `Driver` to `DatabaseDriver`** (`runtime`, `postgres`)
  The public storage-driver interface is now named `DatabaseDriver`; its
  behavior and responsibilities are unchanged.
  _Migration:_ replace imports and type references to
  `entkt.runtime.driver.Driver` with `entkt.runtime.driver.DatabaseDriver`, and
  update custom driver implementations and decorators to implement the renamed
  interface.

- **Remove query-explanation APIs** (`runtime`, `codegen`, `postgres`)
  Generated queries and repositories no longer expose `explainAll`,
  `explainFirstOrNull`, `explainRawCount`, `explainRawExists`, or
  `explainFindById`. The runtime `QueryPlan` / `QueryExplanation` model and
  driver `explainQuery` / `explainCount` hooks have also been removed.
  _Migration:_ remove calls to the deleted `explain*` methods. Use ordinary
  query terminals plus application-level database observability when execution
  diagnostics are required.

- **`Driver` gains two abstract members for native direct to-many windows** (`runtime`, `postgres`)
  `directToManyWindowCapability()` and `queryDirectToMany(query)` are new
  and deliberately abstract (like `registerAll` / `requireBindCapacity`),
  so hand-written drivers and decorators no longer compile until they
  choose: report `DirectToManyWindowCapability.EMULATED` with a throwing
  `queryDirectToMany` stub to keep the phase-1 behavior, or implement
  native per-parent windows. `PostgresDriver` is `NATIVE`: a direct
  to-many eager edge now executes one `ROW_NUMBER()`-windowed statement
  with the parent keys bound as a single typed array — rows outside a
  finite per-parent window are no longer fetched, parent cardinality no
  longer counts against the 65,535-bind budget, and explain reports the
  step as `EagerWindowStrategy.STORAGE_NATIVE` (a new enum value —
  exhaustive `when`s over `EagerWindowStrategy` gain a branch) with
  `windowOverfetchRisk = false`. The selected rows are identical to
  phase 1's. `FrozenQuerySpec` additionally carries
  `callerPredicateCount` / `structuralPredicateCount` attribution (new
  constructor parameters with backward-compatible defaults).
  _Migration:_ custom drivers implement the two members (`EMULATED` +
  `UnsupportedOperationException` stub is the drop-in choice); Kotlin
  `by`-delegating wrappers forward them automatically but observation
  wrappers that record `query()` calls must also record
  `queryDirectToMany` or direct to-many eager reads disappear from
  their logs; assertions pinning `IN_MEMORY_EMULATED` or overfetch risk
  on direct to-many explain output flip on native drivers.

- **Over-limit PostgreSQL statements fail fast with an actionable error** (`postgres`)
  Operations whose bind-parameter count is data-dependent (`query`,
  `count`, `exists`, `aggregate`, `updateMany`, `deleteMany`) now count
  the rendered statement's final parameters and throw
  `PostgresBindLimitException` before preparing anything over
  PostgreSQL's 65,535-parameter protocol limit — previously the JDBC
  driver failed with an opaque "out-of-range integer as a 2-byte
  value" protocol error. An oversized `IN` list is rejected at render
  time from its projected size — before it is copied or expanded at
  all — and generated read terminals additionally consult the
  driver's declared budget at entry (the new abstract
  `Driver.requireBindCapacity`; drivers with no statement limit
  implement an explicit no-op, and hand-written decorators must
  forward it — it is deliberately not defaulted, like
  `registerAll()`, so a manually-forwarding wrapper cannot silently
  disable the guard) from the lists' O(1) sizes, BEFORE the spec
  builder takes its defensive operand snapshots, so the ordinary
  `client.x.query { ... }.all()` path cannot deep-copy an enormous
  operand on the way to the error either. That entry check runs
  before the interceptor chain — a query that can never execute
  invokes no interceptors. Large eager relationship loads are the
  common trigger; their `IN (...)` lists are not yet chunked.
  `insertMany` and `deleteManyByIds` are unchanged (they already
  chunk).
  The budget is enforced as a running minimum inside the query-spec
  builder, immediately before every operand snapshot — including
  interceptor `addPredicate` contributions — and the typed DSL's
  `column in values` / `notIn` no longer copy their collection at
  construction: operands are snapshotted at terminal entry, after
  the capacity check, matching raw `Predicate.Leaf` construction.
  _Migration:_ custom `Driver` implementations must implement
  `requireBindCapacity` (an empty body for backends with no
  statement limit); none for in-range queries otherwise; code
  matching on the old PSQLException for this condition should match
  `PostgresBindLimitException` instead. Code that mutated a
  collection AFTER passing it to `column in values` and relied on
  the predicate keeping the construction-time contents must copy
  explicitly (`column in values.toList()`); mutations now become
  visible up to terminal entry, as they always were for raw `Leaf`
  construction.
- **Eager many-to-many discovery runs the junction entity's read interceptors** (`codegen`, `runtime`)
  An eager M2M step now fires the JUNCTION entity's interceptors with
  the new `ReadOperation.EAGER_JUNCTION` before its junction read, so
  predicates registered on the junction (tenant scoping,
  `ExcludeDeleted`) narrow relationship discovery exactly as they
  narrow direct junction reads — previously they were silently
  bypassed and `load{Name}()` could expose relationships contributed
  by rows those interceptors hide. `QueryContext.isEagerSubquery` is
  true for the new operation, `QueryPlan` gains a
  `junctionAnnotations` field, and the eager junction explain now
  shows post-interceptor predicates. Junction LOAD privacy still does
  not run on discovery, and the M2M `queryX()` / `has {}` lowerings
  still bypass junction interceptors (open RFC phases).
  _Migration:_ apps with interceptors registered on junction entities
  get them applied to eager loading — results can shrink and a
  rejecting junction interceptor now fails eager reads; exhaustive
  `when (context.operation)` branches need an `EAGER_JUNCTION` arm.
- **Schema names that shadow Kotlin default imports are rejected** (`codegen`)
  An entity class named `Int`, `Any`, `MutableSet`, `Regex`, … would
  shadow the Kotlin declaration wherever generated code references it
  as a bare, unimported name (a same-package declaration outranks
  default imports), making the generated sources uncompilable — in
  files that may never otherwise mention the entity.
  `SchemaInspector.validate` and `EntGenerator.generate` now reject
  such names with a clear diagnostic instead of shipping code that
  fails to compile.
  _Migration:_ rename any schema class whose simple name matches a
  Kotlin default-import declaration used by generated code.
- **Interceptor inputs are snapshotted; contexts and child queries can't be corrupted mid-flight** (`codegen`, `runtime`)
  Query specs now take a semantic snapshot of predicate and ordering
  operands at interceptor-chain entry (and at `addPredicate` time),
  and every `QueryShape` view hands out detached copies — mutating a
  retained or shape-exposed operand (an IN list, a ByteArray) no
  longer changes what executes. `QueryContext.path` is an
  unmodifiable snapshot (mutation attempts throw). An eager step's
  traversal seeding is scoped to the step: a captured `load{Name}`
  child query executed independently later behaves as the fresh root
  query it was constructed as, and eager windows and explain
  metadata read the frozen spec rather than live query state.
  _Migration:_ none for well-behaved code; anything that relied on
  mutating operands after handing them to the framework must apply
  changes through the query DSL or interceptor scope instead.
- **Nested eager loads execute set-based — one pass per edge step, not per parent group** (`codegen`, `runtime`)
  Phase 1 of the [set-based eager graph loader](../possible-features/query/set-based-eager-graph-loader.md)
  replaced grouped per-parent nested recursion: a nested eager edge under a
  hasMany / hasOne / manyToMany step now runs its `EAGER_LOAD` interceptor
  pass, driver query, LOAD-privacy batch, and deeper recursion exactly once
  for the ordered distinct union of every parent group's retained targets.
  Result values are unchanged, but callback observables are not: a grouped
  nested interceptor fires once per logical edge step (its structural `IN`
  holds the complete match set for the edge shape, not one group's), nested
  privacy rules receive one union batch instead of one batch per group, and
  item-level callback and first-denial order follow that union.
  _Migration:_ interceptors and privacy rules on nested eager paths must
  describe the eager query as a whole — any logic that relied on
  per-parent-group invocation counts, per-group batch membership, or
  per-group failure order needs to read the union batch instead.
- **Eager queries execute a deterministic effective order; shape views gain authored-order attribution** (`codegen`, `runtime`)
  Every eager target query now orders by the caller's `orderBy` terms plus
  the target primary key ascending (skipped when the caller already ordered
  by the primary key), computed before the `EAGER_LOAD` interceptor pass.
  Tied rows therefore enter finite per-parent windows deterministically, and
  an otherwise-unordered eager query gains a database sort.
  `QueryShape.orderBy` / `UntypedQueryShape.hasOrderBy` describe that
  effective order — `hasOrderBy` is now true for every eager shape — and the
  new `QueryShape.callerOrderBy` / `hasCallerOrderBy` and
  `UntypedQueryShape.hasCallerOrderBy` fields carry the caller-authored
  attribution. `QueryPlan` gains a framework-owned `eagerExecution` field
  (`EagerExecutionPlan`) reporting set-batched execution, the effective
  order, and the in-memory window-emulation strategy per eager path.
  _Migration:_ policies that require caller-authored ordering must switch
  from `hasOrderBy` to `hasCallerOrderBy`; code constructing `QueryShape` /
  `UntypedQueryShape` directly must pass the new fields; callers relying on
  driver-default row order inside eager windows now get primary-key order.
- **Select edge loads with `load{Name}` instead of `with{Name}`** (`codegen`, `runtime`)
  Generated eager-loading methods are renamed from `with{Name}` to
  `load{Name}` (`withPosts` → `loadPosts`), and the public handle they return
  is renamed from `EagerLoad<ParentQuery>` to `EdgeLoad<ParentQuery>`;
  `filterVisible()` is unchanged. The name states the operation — include the
  relationship in the materialized graph — without promising a SQL strategy.
  Configuration is also stricter, throwing the new
  `EntQueryConfigurationException` instead of silently proceeding: selecting
  one edge twice no longer last-write-wins (including re-entrant selection
  from inside the configuration block, which rolls back on failure); raw
  count / existence / aggregate terminals and their `explain*` variants no
  longer silently ignore a selected graph; `query{Name}` traversal rejects a
  source query with selected edge loads; and `load{Name}` / `filterVisible()`
  are rejected while a terminal or entity explain is executing anywhere in
  the query's selected graph — root and nested target queries alike — so a
  captured query cannot change an in-flight operation.
  Execution, `EdgeState`, and eager LOAD privacy
  semantics are unchanged.
  _Migration:_ rename `with{Name}` calls to `load{Name}` (nested blocks
  included) and `EagerLoad` type references to `EdgeLoad`; merge duplicate
  `load{Name}` calls for one edge into a single block; move `load{Name}`
  selection off queries that end in raw/aggregate terminals; select edge
  loads on the traversal target instead of the traversal source.

- **Namespace the Gradle plugin IDs under `io.entkt`** (`gradle-plugin`)
  The public plugin IDs now align with the verified Maven group and project
  domain: `entkt` is now `io.entkt`, and `entkt.flyway` is now
  `io.entkt.flyway`. Extension names, task names, dependency coordinates, and
  Kotlin packages are unchanged.
  _Migration:_ replace `id("entkt")` with `id("io.entkt")` and
  `id("entkt.flyway")` with `id("io.entkt.flyway")`.

- **Separate shared rule state from item state and correlate batch decisions explicitly** (`runtime`, `codegen`)
  Privacy and validation callbacks now receive phase-wide state separately
  from an item-only generated value. Scalar rules take `(context, item)` and
  batch rules take `(context, batch)`, so the captured read client and privacy
  viewer are no longer repeated in every item. `BatchPrivacyRule` and
  `BatchValidationRule` receive an immutable `RuleBatch<Item>` and return
  read-only, batch-bound `RuleDecisions<D>`. Rules cannot directly construct a
  free positional result, and the decision block receives each original item
  explicitly. This works for ID-less creates and duplicate inputs. Batch hooks
  remain `List`-based because they return `Unit` and their phase-specific shared
  capabilities are not uniform.
  _Migration:_ change scalar callbacks from `{ itemContext -> ... }` to
  `{ context, item -> ... }`; read `context.client` and, for privacy,
  `context.privacy`, while entity/candidate/patch fields move to `item`.
  Generated operation types are renamed from `*PrivacyContext` and
  `*ValidationContext` to `*PrivacyItem` and `*ValidationItem`. Change batch
  callbacks from `{ contexts -> ... }` to `{ context, batch -> ... }` and build
  results with `batch.decideEach { item -> decision }`. Use
  `batch.decideEachIndexed { index, item -> decision }` when equal items need
  distinct handling. `PrivacyRule`, `ValidationRule`, and their batch
  counterparts now take separate `Client` and `Item` type parameters. No
  deprecated callback or `decide` aliases are retained. `RuleBatch.from(items)`
  and the read-only list view of `RuleDecisions` support direct decision tests
  when paired with the rule's matching shared context. Decorators must use
  `result.mapDecisions { ... }` so provenance survives transformation. Do not
  cache or reuse a `RuleDecisions` wrapper across invocations; foreign-batch
  results and malformed Java/unchecked null results fail with
  `EntBatchRuleContractException`.

- **Make lifecycle callbacks batch-aware and bulk execution phase-major** (`runtime`, `codegen`, `postgres`)
  Scalar `PrivacyRule`, `ValidationRule`, and hook call sites keep their
  existing syntax and adapt over ordered batches automatically; optimized
  callbacks can use `batchPrivacyRule`, `batchValidationRule`, and `batchHook`
  under the same generated lifecycle names. Collection and eager LOAD privacy
  now evaluate rule-major batches with one privacy context per logical
  operation. `createMany()` completes every pre-write phase before one logical
  `insertMany()`, hydrates the complete result before hook-major `afterCreate`,
  and then applies returned LOAD privacy. `deleteMany()` completes batch
  privacy, validation, and `beforeDelete` before one logical ID-returning
  delete, reasserting the frozen caller-plus-interceptor predicates; only rows
  actually removed reach `afterDelete`. PostgreSQL statement counts and shapes
  therefore change.
  Custom drivers are source-broken: `Driver.registeredIdColumn(table)` is a new
  abstract method. `Driver.deleteManyByIds(...)` has a correct default that
  calls `deleteMany()` once per distinct ID; drivers may override it for a
  set-based returning delete. Drivers that advertise typed JSON must also
  override the new default `copyJsonValue(...)` lifecycle-snapshot operation;
  its non-null default fails explicitly. No generated lifecycle-aware
  `updateMany()` was added.
  _Migration:_ after applying the callback-shape migration above, audit code
  that depends on row-major cross-item callback order or on earlier
  `createMany` rows being visible to later pre-write callbacks; use scalar
  terminals in an explicit transaction when that ordering is required. Use the
  explicit batch factories for set-based callback reads. Custom drivers must
  retain registered schema metadata and implement `registeredIdColumn`; audit
  driver-call-count assertions, implement `copyJsonValue` when supporting typed
  JSON, and optionally override `deleteManyByIds` for performance.

- **Allow explicit raw storage reads in privacy rules** (`codegen`)
  `rawCount()`, `rawExists()`, and raw aggregate terminals no longer fail on
  `EntPrivacyReadClient`. Their `raw` prefix now has one consistent meaning in
  every read posture: they run read interceptors but do not materialize
  entities or evaluate LOAD privacy. Materializing reads through privacy-rule
  clients remain viewer-scoped and LOAD-checked.
  _Migration:_ audit privacy rules that call raw terminals. Keep them when a
  storage-level fact is intentional; use `findById`, `firstOrNull`, or `all`
  when the referenced entity's visibility must participate in authorization.

- **Reject captured root-client work inside its transaction** (`codegen`, `runtime`, `postgres`)
  Reads, mutations, and another `withTransaction` call through the same root
  client no longer execute on an independent connection from inside that
  root's transaction block. Reads and mutations fail before callbacks or I/O;
  nested root transaction entry throws `NestedTransactionUnsupportedException`.
  PostgreSQL also rejects direct root-driver I/O in the same synchronous
  execution.
  _Migration:_ use the `EntTransactionClient` supplied to the block for every
  operation that runs inside it. Pass `EntClientScope` or the required
  repositories into helpers instead of capturing the root client.

- **Share repository helpers safely across root, transaction, and hook clients** (`codegen`)
  Generated `EntClient` and `EntTransactionClient` now implement
  `EntClientScope`, which exposes repositories and `currentPrivacyContext()`
  but omits transaction entry, privacy re-scoping and bypass, and client
  configuration. `beforeCreate` and `beforeUpdate` hook contexts now type
  `ctx.client` as this interface and receive a narrow facade, so
  `ctx.client.withTransaction { ... }` no longer compiles.
  _Migration:_ type helpers that need repositories from either client as
  `EntClientScope`. Hook code using repository access is unchanged; move any
  transaction, privacy re-scoping, bypass, or configuration call out of the
  hook context and perform it explicitly at the application boundary.

- **Make `getOrThrow()` a member of every operation result** (`runtime`)
  `ReadResult`, `MutationResult`, and `TransactionResult` now declare
  `getOrThrow()` directly instead of relying on overloaded top-level
  extensions. Its behavior is unchanged; `visibleOrNull()` and
  transaction-scoped `orRollback()` remain extensions because their receiver
  constraints are part of their contracts.
  _Migration:_ remove `import entkt.runtime.result.getOrThrow`; ordinary
  receiver calls such as `result.getOrThrow()` are otherwise unchanged.

- **Rethrow confirmed transaction failures directly; reserve a dedicated exception for uncertain outcomes** (`runtime`)
  `TransactionResult.getOrThrow()` no longer wraps every failure in
  `EntTransactionFailedException`. A `NotCommitted` result now rethrows
  the exact stored exception, restoring ordinary typed catches for
  application, validation, and privacy failures. An `OutcomeUnknown`
  result throws `EntTransactionOutcomeUnknownException`, which exposes
  the exact stored exception through `exception` and `cause`. Read and
  mutation privacy-denial exceptions now share the sealed
  `EntPrivacyFailure` classification marker.
  _Migration:_ replace `catch (EntTransactionFailedException)` with
  ordinary typed catches plus a dedicated
  `catch (EntTransactionOutcomeUnknownException)` branch. Inspect the
  raw `TransactionResult.Failed` when both the exception and explicit
  `transactionState` are needed without throwing.

- **Canonical operation-result algebra: every generated data operation returns an exhaustive result** (`runtime`, `codegen`, `postgres`)
  The result-variants API (`*OrThrow` / `*OrNull` / `*OrError` / `visible*`
  generated terminal families, `EntResult`, the universal `EntError`
  hierarchy, and `EntException.error`) is replaced by one canonical
  result-bearing terminal per operation family plus runtime projections.
  In caller terms:
  - *Reads.* `byIdOrNull` / `byIdOrThrow` / `byIdOrError` /
    `visibleByIdOrNull` collapse to `findById(id): ReadResult<Entity?>`;
    `allOrThrow` / `allOrError` to `all(): ReadResult<List<Entity>>`;
    `firstOrNull` / `firstOrThrow` / `firstOrError` to
    `firstOrNull(): ReadResult<Entity?>`; `rawCount` / `rawExists` and the
    raw aggregates return `ReadResult<...>` and lose their `*OrError`
    twins. `Success(null)` is authoritative absence; LOAD denial is
    `Failed(EntPrivacyDeniedException(origin, denials))` with keyed,
    ordered denials (strict `all()` reports every denied root row in the
    selected window). Project with `.getOrThrow()` for throwing behavior
    and `.visibleOrNull()` for privacy-as-absence
    (`visibleByIdOrNull(id)` → `findById(id).visibleOrNull().getOrThrow()`).
  - *Privacy-scanning terminals removed.* `visibleAll`,
    `visibleAllOrError`, `firstVisibleOrNull`, `visibleCount`,
    `visibleExists`, the index-helper `visibleOrNull`, the
    `visibleOverfetchLimit` config knob, `EntError.OverfetchCapExceeded`,
    and `ReadOperation.VISIBLE_COUNT` / `VISIBLE_EXISTS` are gone with no
    canonical equivalent (privacy-skipping scans are an explicit
    non-goal). Interceptors branching on those enum entries must drop the
    branches. The debug viewer's list endpoint now reports an explicitly
    privacy-filtered empty page when any row in the window is denied; run
    it with a bypass-scoped client for full listings.
  - *Unique-index helpers.* The four stage terminals (`orNull` /
    `visibleOrNull` / `orError` / `orThrow`) collapse to
    `find(): ReadResult<Entity?>`; `query()` remains.
  - *Mutations.* Builder saves become `save(): MutationResult<Unit>` and
    `saveAndLoad(): MutationResult<Entity>` (replacing `save` /
    `saveOrNull` / `saveOrThrow` / `saveOrError`); deletes become
    `delete(entity): MutationResult<Unit>` (idempotent; success means the
    row is absent afterward) and `deleteById(id): MutationResult<Boolean>`
    (`Success(true)` only when this call deleted the row);
    `deleteMany(...): MutationResult<Int>` and
    `createMany(...): MutationResult<List<Entity>>` are atomic — EntKt
    owns one transaction when the caller does not, and `createMany` no
    longer requires a caller transaction. Every mutation failure is a
    typed `EntMutationException` carrying `MutationWriteState`
    (`NotPersisted` / `TransactionPending` / `Committed` /
    `PersistenceUnknown`); `.getOrThrow()` throws that stored exception
    directly — `getOrThrow()` is the sole throwing projection on all
    three result types, with no `orThrow()` alias. Pre-write failures (target absent, validation, mutation
    privacy, recognized constraints, conflicts) hardcode `NotPersisted`;
    a returned-entity disclosure denial from `saveAndLoad()` uses
    `EntMutationPrivacyDeniedException` with `operation = LOAD` and the
    real write state (possibly `Committed`).
  - *Assignment-free updates succeed.* `update(id) {}` no longer throws
    `NoChanges`: it verifies the target exists (absent →
    `Failed(EntTargetAbsentException)` — note this now discloses
    existence where the old order did not), runs pre-write phases, skips
    persist and post-persist callbacks, and returns `Success`.
  - *Exception capture boundary.* Ordinary exceptions raised inside a
    result-bearing terminal — including hook/rule bugs,
    `TransactionRequiredException`, and
    `UnsupportedDriverCapabilityException`, which previously propagated
    by contract — are captured as `Failed(EntUnexpectedMutationException)`
    (or stored directly for reads). `CancellationException` and JVM
    `Error`s still propagate. Builder/DSL argument validation still
    throws.
  - *Transactions.* `withTransaction` becomes
    `fun <T> withTransaction(block: TransactionScope.(EntTransactionClient) -> T): TransactionResult<T>`;
    `withTransactionOrError` and `bind()` are removed — use
    `orRollback()` on read/mutation results inside the block, and
    `.getOrThrow()` on the returned `TransactionResult`
    (confirmed rollback rethrows the stored exception directly;
    `OutcomeUnknown` throws `EntTransactionOutcomeUnknownException`). A mutation failure produced
    through the transaction client marks the scope rollback-only even if
    its result is ignored — a normally returning block then rolls back
    and reports the first recorded failure with later ones suppressed.
    The generated `EntTransactionClient` exposes repositories and
    privacy re-scoping but no `withTransaction` member, so nested client
    transactions no longer compile. Helpers that need the shared repository
    surface should accept `EntClientScope`; narrower helpers may accept the
    repositories they actually use. Nested driver transactions remain
    unsupported and throw `NestedTransactionUnsupportedException`
    before the nested block runs.
  - *Driver SPI.* `Driver.withTransaction` returns
    `DriverTransactionResult<T>` with `TransactionFailureState`
    (`Success` only after confirmed commit; commit failure is
    `OutcomeUnknown` even if a later rollback appears to succeed), and
    `Driver.classifyException` is replaced by the mutation-only
    `Driver.classifyMutationException(exception, entity, operation):
    EntMutationException?` — the returned exception's own `writeState`
    is the classification, with no parallel state field. Postgres maps
    SQLSTATE 23xxx to `EntConstraintViolationException` and
    40001/40P01 to `EntConflictException`. The top-level
    `classifyDriverError` helper is removed.
  - *Interceptor rejection payload.* `EntQueryRejectedException` exposes
    direct properties (`entityType`, `reason`, `code`, `interceptor` — no
    `operation` field, no `EntError` payload); `QueryPlan.rejection`
    stores that exception, and `requireNotRejected()` throws it.
    `explain*()` terminals keep their `QueryPlan` contract but are
    renamed to track the canonical terminals (`explainAll`,
    `explainFirstOrNull`, `explainFindById`, `explainRawCount`,
    `explainRawExists`).
  Generated output now uses Kotlin 2.3 expression-body syntax
  (`= try { ... return ... }`), so projects compiling generated code
  need a correspondingly recent Kotlin compiler.
  _Migration:_ replace each removed terminal with its canonical
  replacement plus a projection: `byIdOrThrow(id)` →
  `findById(id).getOrThrow()!!` (or handle `Success(null)` explicitly);
  `allOrThrow()` → `query { ... }.all().getOrThrow()`;
  `create { }.saveOrThrow()` → `create { }.saveAndLoad().getOrThrow()`;
  `deleteByIdOrError(id).getOrThrow()` → `deleteById(id).getOrThrow()`;
  `withTransactionOrError { bind() }` → `withTransaction { orRollback() }.getOrThrow()`.
  Structured handling moves from `EntError` pattern-matching to exhaustive
  `when` over `ReadResult` / `MutationResult` variants and typed-exception
  properties. Catch sites of `TransactionRequiredException` /
  `UnsupportedDriverCapabilityException` around saves must inspect the
  returned `Failed(EntUnexpectedMutationException)` instead.

- **Remove the M2M link-edge `.readOnly()` modifier** (`schema`, `codegen`)
  Every declared `manyToMany(...).throughLink(...)` edge now exposes the
  same read and `add` / `remove` / `set` surface. There is no
  traversal-only link-edge variant. The public
  `ManyToManyThrough.LinkTable` metadata also no longer has a `readOnly`
  property, constructor / `copy` parameter, or fourth destructuring
  component.
  _Migration:_ remove `.readOnly()`. Keep the declaration if that endpoint
  should remain traversable and accept its write helpers; otherwise omit the
  declaration and query the junction explicitly when reverse traversal is
  needed. Use `throughEntity(...)` when junction writes must go through the
  junction repository. Code that inspects `ManyToManyThrough.LinkTable`
  should remove `readOnly` branches and treat every instance as writable.

- **Nested transaction blocks are savepoint-scoped; an aborted transaction can no longer "commit"** (`postgres`)
  A nested `withTransaction` / `withTransactionOrError` previously reused
  the outer transaction with no rollback of its own: a nested block that
  failed after some SQL returned `Err` while its partial writes silently
  committed with the outer transaction, and a failed nested statement
  left the whole transaction in PostgreSQL's aborted state — where the
  JDBC driver silently turns `COMMIT` into `ROLLBACK` while reporting
  success. Nested blocks now run under a savepoint (a failed block rolls
  back exactly its own writes and the outer transaction stays usable),
  and both commit paths fail loudly with an explanatory
  `IllegalStateException` if the block swallowed a failed statement's
  error and continued.
  _Migration:_ none for code that stops at the first failure. Code that
  intentionally handles an `Err` from a failed SQL statement inside a
  transaction block and continues must scope that fallible step in a
  nested `withTransactionOrError` block (which isolates it under a
  savepoint) — previously it appeared to work while silently discarding
  the entire transaction.

- **Generated edge properties are `EdgeState` values instead of nullables** (`codegen`, `runtime`)
  Each property on a generated `Edges` class is now an explicit
  `entkt.runtime.query.EdgeState` defaulting to `EdgeState.Unloaded`:
  to-many and M2M edges are `EdgeState<List<Target>>`, and every
  to-one edge (`hasOne` and `belongsTo`, even over a required FK) is
  `EdgeState<Target?>`. Eager loading wraps every requested edge in
  `EdgeState.Loaded(...)`. The three states are distinct:
  `Unloaded` (the query never requested the edge), `Loaded(null)`
  (a to-one edge was requested but no target was returned), and
  `Loaded(emptyList())` (a to-many edge was requested and no rows
  matched). Previously one `null` covered both "not loaded" and, for
  to-one edges, "loaded with no row".
  _Migration:_ replace nullable edge access with the `EdgeState`
  helpers: `user.edges.posts!!` / `user.edges.posts.orEmpty()` →
  `user.edges.posts.requireLoaded()` (throws `EdgeNotLoadedException`
  if the edge wasn't requested) when the query always requests the
  edge; `loadedOrNull()` when you must distinguish all three states;
  `valueOrNull()` only when collapsing `Unloaded` and `Loaded(null)`
  is intentional. `edges.posts == null` checks are never true now —
  the compiler only warns, so audit them by hand.

- **Auto-DDL fails on pre-existing tables whose body differs from the schema** (`postgres`)
  Under `autoDdl = true`, registration now introspects tables that
  already exist and compares columns, types, nullability, and primary
  key against the requested schema (via the migration engine's
  normalizer/differ; column `DEFAULT`s are not compared, and
  `GENERATED AS IDENTITY` ids count as `serial`/`bigserial`).
  Previously `CREATE TABLE IF NOT EXISTS` silently accepted any
  existing table and the first query or write failed — or ran under
  different constraints than declared. A mismatch now fails
  registration loudly, naming the drift, with nothing cached.
  _Migration:_ none for compatible tables (equivalent bodies register as
  before). For drifted tables, reconcile with a migration
  (docs/09-migrations.md) or drop and re-register; auto-DDL never alters
  an existing table.

- **`RelationshipLockKey` rejects unsorted FK columns** (`runtime`)
  The public data-class constructor (and `copy()`) now `require`s
  `fkColumns` in canonical sorted order instead of silently representing
  a key that would hash to a different advisory lock and lose
  cross-orientation serialization. Generated saves already pass sorted
  columns and are unaffected.
  _Migration:_ build keys via `RelationshipLockKey.canonical(...)` (which
  sorts); direct construction must pass an already-sorted list.

- **`EntReadClient` split into an interface plus posture-specific concrete clients** (`codegen`)
  Generated `EntReadClient` is now an interface, not a concrete class.
  Validation contexts expose the new concrete `EntValidationReadClient`
  (reads bypass LOAD privacy; raw terminals work) and privacy contexts
  expose the new concrete `EntPrivacyReadClient` (reads are viewer-scoped;
  raw terminals keep throwing `IllegalStateException`) — the posture that
  was previously hidden instance state is now visible in the context
  types. Both concrete types implement `EntReadClient`, and the
  `ctx.client.<repo>` call shape is unchanged. The internal
  `asReadClientForInternalUse(context)` adapter is replaced by
  `asValidationReadClientForInternalUse()` /
  `asPrivacyReadClientForInternalUse(privacy)`.
  _Migration:_ posture-agnostic helper parameters may remain
  `EntReadClient` (such helpers must not use raw terminals); helpers that
  rely on privacy-bypassing or raw reads should retype to
  `EntValidationReadClient`, and helpers that participate in
  authorization decisions to `EntPrivacyReadClient`; unsupported code
  constructing the old concrete `EntReadClient` or calling
  `asReadClientForInternalUse` must stop — the generated evaluators are
  the only construction path.

- **Eager-load interceptors fire on empty results** (`codegen`)
  The EAGER_LOAD interceptor pass now runs on every configured
  `with{Edge}()` subquery even when the root query matched nothing —
  including the `firstOrNull` / `firstVisibleOrNull` no-match paths and
  nested eager loads with no parent groups — matching `explain()` and the
  existing relationship-empty / `limit(0)` behavior. Driver fetches are
  still skipped when nothing could match. An interceptor that `reject()`s
  on `EAGER_LOAD` now rejects such reads: `firstOrNull` throws
  `EntQueryRejectedException` instead of returning null, `firstOrError`
  returns `Err(QueryRejected)` instead of `Err(NotFound)`, and
  `allOrThrow` on an empty root throws instead of returning `[]`.
  _Migration:_ interceptors that reject on `EAGER_LOAD` must tolerate
  empty-batch passes (or callers must expect the rejection on empty
  results); observing interceptors see one additional `EAGER_LOAD` pass
  per configured edge on empty reads.

- **`queryX()` traversal follows the source query's shape; two new sealed `Predicate` bridges** (`schema`, `codegen`, `postgres`, `runtime`)
  Edge traversal no longer drops source `orderBy` / `limit` / `offset` at the
  bridge: generated `queryX()` embeds the post-interceptor source shape in the
  new sealed `Predicate` subclasses `HasEdgeFromShape` / `HasM2MEdgeFromShape`
  (carrying `entkt.query.TraversalSourceShape`), lowered as a source-id
  subquery, and interceptor limit operations now apply to
  `ReadOperation.EDGE_TRAVERSAL` instead of silently no-oping.
  _Migration:_ traversal results can narrow — drop source bounds that the old
  lowering silently ignored if the broad row set was actually intended; add
  branches for the two new subclasses to any exhaustive `when` over
  `Predicate`; custom drivers must lower the shaped bridges (silently falling
  back to predicate-only traversal is not allowed).

- **`QueryFlag` moved from `entkt.runtime.query` to `entkt.query`** (`runtime`, `schema`)
  The enum now lives in the schema module so `TraversalSourceShape` can carry
  the source step's flags without `:schema` depending on `:runtime`.
  _Migration:_ update imports to `entkt.query.QueryFlag`.

- **Privacy-rule and validator contexts expose a read-only `EntReadClient`** (`codegen`, `runtime`)
  `ctx.client` on the generated privacy rule contexts (LOAD / CREATE /
  UPDATE / DELETE) and validator contexts is now the read-only
  `EntReadClient` instead of the full `EntClient`: writes, transactions,
  and re-scoping no longer compile from rule or validator code. The two
  surfaces deliberately differ in posture: privacy-rule readers are
  **viewer-scoped** — rule reads see what the viewer being authorized can
  see, and raw terminals (`rawCount` / `rawExists` / raw aggregates,
  including the `*OrError` variants) throw `IllegalStateException` at
  runtime — while validator readers are **privacy-bypass-scoped** —
  validation reads see all rows and raw terminals keep working. Hook
  contexts keep the full `EntClient`.
  _Migration:_ retype rule/validator helper signatures from `EntClient` to
  `EntReadClient`; in privacy rules, replace privacy-bypassing loads with
  LOAD-checked reads (`byIdOrNull` throws on a denied row) or the
  `visible*` family (a denied row collapses to null/absent); move writes
  out of rules and validators into hooks or callers.

- **`io.entkt:ent-viewer` renamed to `io.entkt:ent-viewer-core`** (`ent-viewer`)
  The viewer family now lives under one `ent-viewer/` folder as
  `ent-viewer-core` (framework-neutral) and `ent-viewer-spring` (Spring Boot
  auto-configuration that mounts an application-declared `EntViewer` bean).
  Kotlin packages are unchanged (`entkt.viewer`, `entkt.viewer.spring`).
  _Migration:_ change the dependency coordinate to
  `io.entkt:ent-viewer-core`; Spring Boot apps can add
  `io.entkt:ent-viewer-spring` and delete their hand-written mount.

- **`ColumnMetadata` gains `sensitive: Boolean = false` (positional shift)** (`runtime`)
  `.sensitive()` now flows into runtime column metadata (it powers the ent
  viewer's redaction and is a framework-wide display contract). The new
  parameter sits between `comment` and `default`, so positional construction
  past `comment` shifts; named-argument construction (the norm) is
  unaffected.
  _Migration:_ use named arguments for hand-built `ColumnMetadata`.

- **Typed JSON is mapper-pluggable: `JsonColumnMetadata` reshaped, `PostgresDriver(json)` replaced** (`runtime`, `postgres`, `codegen`)
  JSON columns flow through a driver-level `JsonColumnCodec` (kotlinx
  default; Jackson via the new `io.entkt:jackson` module, selected at
  codegen time with `entkt { jsonMapper }`). `JsonColumnMetadata(klass,
  serializer, typeName)` became `JsonColumnMetadata(klass, kType, typeName,
  mapper, kotlinxSerializer?)`, and `PostgresDriver`'s `json:
  Json` constructor parameter is now `jsonCodec: JsonColumnCodec`.
  _Migration:_ regenerate code (the `SCHEMA` literal shape changed); replace
  `PostgresDriver(ds, json = Json {...})` with
  `PostgresDriver(ds, jsonCodec = KotlinxJsonCodec(Json {...}))`; hand-built
  metadata adds `kType = typeOf<T>()` and `mapper = JsonMapperIds.KOTLINX`,
  renames `serializer` to `kotlinxSerializer`, and must now supply
  `typeName` (previously optional, now required for diagnostics).

- **`Field.jsonClass` constructor parameter replaced by `Field.jsonType: KType`** (`schema`)
  JSON fields now capture the full Kotlin type (with type arguments) so
  `json<List<Rect>>("rects")` generates a `List<Rect>` property and registers
  an element-typed serializer — a `KClass` cannot carry type arguments, which
  is why generic JSON fields previously emitted a raw `List`. `Field.jsonClass`
  remains as a derived read-only property (the raw classifier), so reads keep
  compiling; only constructing/copying `Field` with a named `jsonClass`
  argument breaks. `json(name, klass)` now rejects classes with type
  parameters (use the reified overload). `FieldBuilder.setJsonClass` is now
  `setJsonType(KType)`.
  _Migration:_ pass `jsonType = typeOf<X>()` instead of `jsonClass = X::class`
  when constructing `Field` directly; schema DSL callers (`json(...)`) need no
  change.

- **`entkt.runtime` split into concern-based subpackages** (`runtime`)
  Runtime types moved from the flat `entkt.runtime` package into
  `entkt.runtime.{driver,privacy,validation,query,mutation,result}`.
  _Migration:_ update imports — e.g. `entkt.runtime.Viewer` →
  `entkt.runtime.privacy.Viewer`, `entkt.runtime.Driver` →
  `entkt.runtime.driver.Driver`, `entkt.runtime.EntResult` →
  `entkt.runtime.result.EntResult`. Generated code already targets the new
  packages; only hand-written imports need updating. See the mapping in
  [runtime/README.md](../../runtime/README.md#package-layout).
