# :schema

Declarative schema DSL — `EntSchema`, field/edge/index builders, `FieldType`.

## Field types

`STRING`, `BOOL`, `INT`, `LONG`, `FLOAT`, `DOUBLE`,
`INSTANT` (`Instant`), `DATE` (`java.time.LocalDate`), `UUID`, `BYTES`,
`ENUM` (Kotlin enum classes via `enum<E>()`).

**Enums:** `enum<MyStatus>("status")` binds the field to a Kotlin enum
class — entity properties, builders, query predicates, and defaults are all
fully typed. Defaults must be constants from the correct enum class.
Stored as strings in the database.

**Calendar dates:** `date("birth_date")` represents a date without a time of
day or timezone, stored as PostgreSQL `date`. Use `instant()` for a particular
moment instead. Date fields support comparisons, ordering, indexes, nullability,
and mixins, with `.default(LocalDate.of(2026, 1, 1))` for a fixed default.
There is no automatic "today" default. See
[Calendar Dates](../docs/02-schema.md#calendar-dates) for examples and default semantics.

## Field modifiers

All fields expose `.nullable()`, `.immutable()`, `.sensitive()`, and `.comment(...)`.
Scalar and enum fields also expose `.uniqueIndex()`; JSON and pgvector fields do not.
String, boolean, numeric, date, and enum fields support typed `.default(value)`.
Instant fields also support `.defaultNow()` and `.updateDefaultNow()` (emit `Instant.now()`).

Field invariants are runtime validation rules, not schema modifiers. Register
helpers such as `minLength(UserWriteCandidate::name, 2)` in an `EntityPolicy`
on the client. See [Field Validation Rules](../docs/07-validation.md#field-validation-rules).

## Id strategies

`EntId.int()` / `.long()` / `.uuid()` / `.string()`:
`AUTO_INT`, `AUTO_LONG`, `CLIENT_UUID`, `EXPLICIT`.

## Edges

`belongsTo<Target>(columnName)` (FK-owning side; an optional `constraintName` names its
foreign key), `hasMany<Target>()` (one-to-many),
`hasOne<Target>()` (zero-or-one; `.required()` requires one at transaction commit),
`manyToMany<Target>()` (via junction).
Relationship names come from the delegated `val`; only `belongsTo` needs a
column name, which is used verbatim without adding a suffix.
Modifiers: `.inverse(Target::edge)`, `.nullable()` (`belongsTo` is required by
default), `.uniqueIndex()`, `.field(handle)`,
`throughLink<Junction>(Junction::src, Junction::tgt)` / `throughEntity<Junction>(...)`,
`.onDelete(OnDelete.CASCADE | SET_NULL | RESTRICT | NO_ACTION)`,
`.onUpdate(OnUpdate.CASCADE | SET_NULL | RESTRICT | NO_ACTION)`.

## Reusable mixins

Reusable local field/index bundles can be modeled as `EntMixin`s and included
into a schema with `include(...)`. Relationship edges stay on the host schema.

```kotlin
class Timestamps(scope: EntMixin.Scope) : EntMixin(scope) {
    val createdAt by instant("created_at").immutable()
    val updatedAt by instant("updated_at")
}

class Post : EntSchema("posts", clientName = "posts") {
    override val id = EntId.long()

    val timestamps = include(::Timestamps)
    val title by string("title")
}
```

Declarations created inside a mixin register on the including schema in the
same order that `include(...)` appears.

## Indexes

`index("name", field1, field2)` + `.unique()` + `.where(predicate)` (partial indexes).
A column is a field, an edge's `.fk`, or the schema's `id`.
