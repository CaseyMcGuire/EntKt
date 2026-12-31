package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.KVariance
import kotlin.reflect.KVisibility
import kotlin.reflect.full.createType
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberProperties
import kotlin.reflect.jvm.javaField
import kotlin.reflect.typeOf

/**
 * The base class of a schema. A schema describes one table and declares its fields, edges and
 * indexes as properties:
 *
 * ```kotlin
 * class User : EntSchema("users", clientName = "users") {
 *     override val id = EntId.long()
 *     val name by string("name")
 *     val posts by hasMany<Post>()
 * }
 * ```
 *
 * @param tableName the SQL table name
 * @param clientName the name of the entity's property on the generated client, as in
 *   `client.users`. It is used as written and is never derived from the table or class name.
 * @param comment documentation for the schema, kept in runtime metadata. It has no effect on the
 *   database.
 */
abstract class EntSchema(
  val tableName: String,
  val clientName: String,
  val comment: String? = null,
) {

  companion object {
    private val VALID_NAME = Regex("^[a-z][a-z0-9]*(_[a-z0-9]+)*$")

    // Generated Kotlin API identifiers: client names, and field and
    // edge declaration names bound through `by`.
    // Deliberately a separate vocabulary from VALID_NAME: that one
    // governs *storage* strings, which are snake_case. A generated
    // API name is a lower-camel Kotlin identifier, so `user_accounts`
    // is a valid table name and an invalid client name, while
    // `userAccounts` is the reverse.
    private val VALID_API_NAME = Regex("^[a-z][A-Za-z0-9]*$")

    // Names that Kotlin cannot use as an identifier. They are rejected as generated API names only; a
    // storage name such as `string("class")` is fine.
    private val KOTLIN_HARD_KEYWORDS: Set<String> = setOf(
      "as", "break", "class", "continue", "do", "else", "false",
      "for", "fun", "if", "in", "interface", "is", "null",
      "object", "package", "return", "super", "this", "throw",
      "true", "try", "typealias", "typeof", "val", "var", "when",
      "while",
    )

    internal fun validateName(name: String, kind: String) {
      require(VALID_NAME.matches(name)) {
        "$kind name '$name' is not valid — names must be lowercase snake_case " +
          "(letters, digits, single underscores; no leading/trailing/consecutive underscores)"
      }
    }

    internal fun validateConstraintName(name: String) {
      require(name.isNotEmpty()) { "Foreign key name must not be empty" }
      require('\u0000' !in name) { "Foreign key name must not contain a NUL character" }
    }

    /**
     * Rejects a name that cannot be a generated Kotlin identifier. Generated code uses the name as
     * written, so a bad one would otherwise fail in the generated source.
     */
    internal fun validateApiName(name: String, kind: String) {
      require(VALID_API_NAME.matches(name)) {
        "$kind '$name' is not a valid generated API name — it must be a lower-camel " +
          "Kotlin identifier (a lowercase letter followed by letters and digits; no " +
          "underscores, leading uppercase, or other punctuation). entkt emits this " +
          "name verbatim and never transforms it."
      }
      require(name !in KOTLIN_HARD_KEYWORDS) {
        "$kind '$name' is a Kotlin reserved keyword — codegen emits this identifier " +
          "without backtick-escaping, so the generated code would fail to compile. " +
          "Choose a different $kind."
      }
    }

    /** One line for each reason [resolveEdges] could not resolve an edge of [schemas] among them. */
    fun findEdgeResolutionProblems(schemas: List<EntSchema>): List<String> {
      val classToSchema = schemas.associateBy { it::class }
      val problems = mutableListOf<String>()

      for (schema in schemas) {
        val schemaName = schema::class.simpleName ?: "<anonymous>"
        // A property that declares an edge when read would grow the list while this walks it.
        val edges = schema.edgeBuilders.toList()
        for (edge in edges) {
          problems.addAll(edge.findResolutionProblems(schemaName, classToSchema))
        }
      }

      return problems
    }

    /**
     * Resolves every edge of [schemas] to its target among them, along with the inverse and
     * junction edges it names. It must run before [edges] is read, and running it again
     * resolves against the list given then. It expects [findEdgeResolutionProblems] to find
     * nothing for [schemas].
     */
    fun resolveEdges(schemas: List<EntSchema>) {
      val classToSchema = schemas.associateBy { it::class }

      for (schema in schemas) {
        for (edge in schema.edgeBuilders) {
          edge.resolve(classToSchema)
        }
      }
    }
  }

  init {
    validateName(tableName, "Table")
    validateApiName(clientName, "Client name")
  }

  private val fieldBuilders: MutableList<FieldBuilder<*, *>> = mutableListOf()
  private val edgeBuilders: MutableList<EdgeBuilderBase> = mutableListOf()
  private val indexBuilders: MutableList<IndexBuilder> = mutableListOf()

  internal val declarationCount: Int get() = fieldBuilders.size + edgeBuilders.size + indexBuilders.size

  /** The primary key */
  abstract val id: EntId

  // ── Field builder methods ──────────────────────────────────────

  private fun <T : FieldBuilder<*, *>> registerField(builder: T): T =
    builder.also { validateName(it.fieldName, "Field"); it.declarationOwner = this; fieldBuilders.add(it) }

  protected fun string(name: String): StringFieldBuilder = registerField(StringFieldBuilder(name))
  protected fun bool(name: String): BoolFieldBuilder = registerField(BoolFieldBuilder(name))
  protected fun int(name: String): IntFieldBuilder = registerField(IntFieldBuilder(name))
  protected fun long(name: String): LongFieldBuilder = registerField(LongFieldBuilder(name))
  protected fun float(name: String): FloatFieldBuilder = registerField(FloatFieldBuilder(name))
  protected fun double(name: String): DoubleFieldBuilder = registerField(DoubleFieldBuilder(name))
  protected fun instant(name: String): InstantFieldBuilder = registerField(InstantFieldBuilder(name))
  protected fun date(name: String): DateFieldBuilder = registerField(DateFieldBuilder(name))
  protected fun uuid(name: String): UuidFieldBuilder = registerField(UuidFieldBuilder(name))
  protected fun bytes(name: String): BytesFieldBuilder = registerField(BytesFieldBuilder(name))

  /**
   * Declares a field of the enum class [E]. The value is stored as the constant's name in a `text`
   * column.
   *
   * Renaming a constant changes what is stored: existing rows keep the old name and fail to load.
   * Add the new constant, update the rows in a hand-written migration, then remove the old one.
   * Renaming the enum class is safe.
   */
  protected inline fun <reified E : Enum<E>> enum(name: String): EnumFieldBuilder<E> =
    enum(name, E::class)

  @PublishedApi
  internal fun <E : Enum<E>> enum(name: String, enumClass: KClass<E>): EnumFieldBuilder<E> =
    EnumFieldBuilder<E>(name).also {
      validateName(name, "Field")
      it.setEnumClass(enumClass)
      it.declarationOwner = this
      fieldBuilders.add(it)
    }

  /**
   * Declares a typed JSON column of the class [klass], stored as `jsonb`. With the default kotlinx
   * mapper the class must be `@Serializable`. [klass] cannot have type parameters; use the reified
   * overload for a type such as `List<HighlightRect>`.
   *
   * A JSON field cannot be unique, have a default, be a primary key or be indexed, and its column
   * offers null checks only.
   */
  protected fun <T : Any> json(name: String, klass: KClass<T>): JsonFieldBuilder<T> {
    require(klass.typeParameters.isEmpty()) {
      "json(\"$name\", ${klass.simpleName}::class): ${klass.simpleName} has type parameters, " +
        "which a KClass cannot carry — declare the full type with the reified overload, " +
        "e.g. json<${klass.simpleName}<Element>>(\"$name\")"
    }
    return registerJson(name, klass.createType())
  }

  /**
   * Declares a typed JSON column of the type [T], as in `json<List<HighlightRect>>("rects")`. Unlike
   * the `KClass` overload it keeps type arguments. With the default kotlinx mapper every class in the
   * type needs a serializer.
   */
  protected inline fun <reified T : Any> json(name: String): JsonFieldBuilder<T> =
    registerJson(name, typeOf<T>())

  @PublishedApi
  internal fun <T : Any> registerJson(name: String, type: KType): JsonFieldBuilder<T> =
    JsonFieldBuilder<T>(name).also {
      validateName(name, "Field")
      validateJsonType(name, type)
      it.setJsonType(type)
      it.declarationOwner = this
      fieldBuilders.add(it)
    }

  /**
   * Rejects a JSON type that generated code could not serialize: a type parameter, a star or `out`
   * projection, or a nullable top-level type, which `.nullable()` expresses.
   */
  private fun validateJsonType(name: String, type: KType) {
    require(!type.isMarkedNullable) {
      "json(\"$name\") type '$type' is nullable — declare nullability with .nullable() instead"
    }
    fun walk(t: KType) {
      require(t.classifier is KClass<*>) {
        "json(\"$name\") type '$type' contains '$t', which is not a concrete class — " +
          "type parameters cannot be serialized; declare a fully concrete type"
      }
      for (arg in t.arguments) {
        val argType = arg.type
          ?: throw IllegalArgumentException(
            "json(\"$name\") type '$type' contains a star projection — " +
              "declare a concrete type argument",
          )
        require(arg.variance == KVariance.INVARIANT) {
          "json(\"$name\") type '$type' uses an 'in'/'out' projection on '$argType' — " +
            "declare invariant type arguments"
        }
        walk(argType)
      }
    }
    walk(type)
  }

  /** Registers a `pgvector` field. The public `postgresVector` extension calls it. */
  @PublishedApi
  internal fun registerPostgresVector(name: String, dimensions: Int): PgVectorFieldBuilder {
    // pgvector's `vector` type allows up to 16000 dimensions. (HNSW/IVFFlat
    // indexes are further limited to 2000, enforced where the index is
    // declared, not on the column.)
    require(dimensions in 1..16000) {
      "postgresVector('$name') dimensions must be 1..16000, got $dimensions"
    }
    return PgVectorFieldBuilder(name).also {
      validateName(name, "Field")
      it.setNativeStorage(
        ColumnStorage.Native(
          dialect = "postgres",
          typeName = "vector",
          sqlType = "vector($dimensions)",
          codec = "postgres.vector",
          requiredExtension = "vector",
          dimensions = dimensions,
        ),
      )
      it.declarationOwner = this
      fieldBuilders.add(it)
    }
  }

  internal fun stringForMixin(name: String): StringFieldBuilder = string(name)
  internal fun boolForMixin(name: String): BoolFieldBuilder = bool(name)
  internal fun intForMixin(name: String): IntFieldBuilder = int(name)
  internal fun longForMixin(name: String): LongFieldBuilder = long(name)
  internal fun floatForMixin(name: String): FloatFieldBuilder = float(name)
  internal fun doubleForMixin(name: String): DoubleFieldBuilder = double(name)
  internal fun instantForMixin(name: String): InstantFieldBuilder = instant(name)
  internal fun dateForMixin(name: String): DateFieldBuilder = date(name)
  internal fun uuidForMixin(name: String): UuidFieldBuilder = uuid(name)
  internal fun bytesForMixin(name: String): BytesFieldBuilder = bytes(name)
  @PublishedApi internal inline fun <reified E : Enum<E>> enumForMixin(name: String): EnumFieldBuilder<E> =
    enum(name, E::class)

  internal fun <T : Any> jsonForMixin(name: String, klass: KClass<T>): JsonFieldBuilder<T> =
    json(name, klass)

  @PublishedApi internal inline fun <reified T : Any> jsonForMixin(name: String): JsonFieldBuilder<T> =
    registerJson(name, typeOf<T>())

  // ── Edge builder methods ───────────────────────────────────────

  /**
   * Declare a relationship whose foreign key column uses [columnName] exactly as written.
   * [constraintName] overrides the default foreign key name, `fk_<table>_<column>`.
   */
  protected inline fun <reified Target : EntSchema> belongsTo(
    columnName: String,
    constraintName: String? = null,
  ): BelongsToBuilder<Target> = belongsTo(columnName, Target::class, constraintName)

  @PublishedApi
  internal fun <Target : EntSchema> belongsTo(
    columnName: String,
    target: KClass<Target>,
    constraintName: String? = null,
  ): BelongsToBuilder<Target> {
    validateName(columnName, "FK column")
    if (constraintName != null) {
      validateConstraintName(constraintName)
    }
    val builder = BelongsToBuilder<Target>(columnName, target, constraintName)
    builder.declarationOwner = this
    edgeBuilders.add(builder)
    return builder
  }

  /** Declare an inverse to-many relationship named by its delegated Kotlin property. */
  protected inline fun <reified Target : EntSchema> hasMany(): HasManyBuilder<Target> =
    hasMany(Target::class)

  @PublishedApi
  internal fun <Target : EntSchema> hasMany(
    target: KClass<Target>,
  ): HasManyBuilder<Target> = HasManyBuilder<Target>(target).also {
    it.declarationOwner = this
    edgeBuilders.add(it)
  }

  /** Declare an inverse zero-or-one relationship named by its delegated Kotlin property. */
  protected inline fun <reified Target : EntSchema> hasOne(): HasOneBuilder<Target> =
    hasOne(Target::class)

  @PublishedApi
  internal fun <Target : EntSchema> hasOne(
    target: KClass<Target>,
  ): HasOneBuilder<Target> = HasOneBuilder<Target>(target).also {
    it.declarationOwner = this
    edgeBuilders.add(it)
  }

  /** Declare a junction-backed relationship named by its delegated Kotlin property. */
  protected inline fun <reified Target : EntSchema> manyToMany(): ManyToManyBuilder<Target> =
    manyToMany(Target::class)

  @PublishedApi
  internal fun <Target : EntSchema> manyToMany(
    target: KClass<Target>,
  ): ManyToManyBuilder<Target> = ManyToManyBuilder<Target>(target).also {
    it.declarationOwner = this
    edgeBuilders.add(it)
  }

  // ── Index builder methods ──────────────────────────────────────

  protected fun index(name: String, vararg fields: IndexableColumn): IndexBuilder {
    validateName(name, "Index")
    for (col in fields) {
      val owner = when (col) {
        is FieldBuilder<*, *> -> col.declarationOwner
        is FkColumn -> col.declarationOwner
        else -> null
      }
      if (owner != null && owner !== this) {
        require(false) {
          "index() references '${col.fieldName}' which belongs to schema " +
            "'${owner::class.simpleName}', not '${this::class.simpleName}'"
        }
      }
    }
    return IndexBuilder(name, fields.toList()).also { it.declarationOwner = this; indexBuilders.add(it) }
  }

  /**
   * Registration hook for the `entkt.postgres.vector.postgresVectorIndex(name,
   * field)` extension. Mirrors [index]
   * — same column-ownership validation — so the import-gated extension can
   * register a native vector index without reaching `IndexBuilder`'s internal
   * ctor or the protected `index()`.
   */
  @PublishedApi
  internal fun registerPostgresVectorIndex(name: String, field: IndexableColumn): IndexBuilder {
    validateName(name, "Index")
    val owner = when (field) {
      is FieldBuilder<*, *> -> field.declarationOwner
      is FkColumn -> field.declarationOwner
      else -> null
    }
    require(owner == null || owner === this) {
      "postgresVectorIndex() references '${field.fieldName}' which belongs to schema " +
        "'${owner!!::class.simpleName}', not '${this::class.simpleName}'"
    }
    // A pgvector index is only valid over a pgvector column — reject anything
    // else here rather than letting it fail at CREATE INDEX.
    val native = (field as? FieldBuilder<*, *>)?.nativeStorage as? ColumnStorage.Native
    require(native != null && native.codec == "postgres.vector") {
      "postgresVectorIndex('$name') requires a pgvector column, but '${field.fieldName}' is not one"
    }
    // HNSW and IVFFlat both cap at 2000 dimensions (the column itself allows
    // up to 16000), so an index over a wider vector can never be built.
    require(native.dimensions <= 2000) {
      "postgresVectorIndex('$name') on '${field.fieldName}': pgvector HNSW/IVFFlat indexes " +
        "support at most 2000 dimensions, but the column is ${native.dimensions}-dimensional"
    }
    return IndexBuilder(name, listOf(field), isVectorIndex = true).also { it.declarationOwner = this; indexBuilders.add(it) }
  }

  internal fun indexForMixin(name: String, vararg fields: IndexableColumn): IndexBuilder =
    index(name, *fields)

  protected fun <M : EntMixin> include(factory: (EntMixin.Scope) -> M): M {
    val mixin = factory(EntMixin.Scope(this))
    validateMixinBindings(mixin)
    return mixin
  }

  /**
   * Checks a mixin's own declarations the way [findDeclarationBindingProblems] checks the schema's.
   * It runs while the mixin is included, since the mixin instance is not kept.
   */
  private fun validateMixinBindings(mixin: EntMixin) {
    val mixinClass: KClass<*> = mixin::class
    val mixinName = mixinClass.simpleName ?: "<anonymous mixin>"

    val declaredHere: Set<String> = mixinClass.declaredMemberProperties
      .asSequence()
      .filter { it.visibility == KVisibility.PUBLIC }
      .map { it.name }
      .toSet()

    val boundHere: Set<String> = fieldBuilders
      .asSequence()
      .filter { it.declarationMixinClass == mixinClass }
      .mapNotNull { it.declarationName }
      .toSet()

    // A builder-typed property that never bound: `by lazy { ... }`,
    // a computed getter, or an ordinary `=`.
    for (prop in mixinClass.declaredMemberProperties) {
      if (prop.visibility != KVisibility.PUBLIC) continue
      val returnType = prop.returnType.classifier as? KClass<*> ?: continue
      if (!isDeclarationType(returnType)) continue
      if (prop.name in boundHere) continue
      error(
        "Mixin '$mixinName': property '${prop.name}' holds a schema builder but never " +
          "bound a declaration name. Declare it directly with `by` — for example " +
          "`val ${prop.name} by instant(\"...\")`. A wrapper delegate such as " +
          "`by lazy { ... }` or a computed getter (`get() = ...`) does not register a " +
          "declaration, and would silently drop the column.",
      )
    }

    // A declaration that bound through this mixin but is declared on
    // a superclass of it — V1 binds only direct declarations.
    val namedIndexes = indexBuilders
      .filter { it.declarationMixinClass == mixinClass }
      .mapNotNull { it.declarationName }
    for (name in boundHere + namedIndexes) {
      if (name in declaredHere) continue
      error(
        "Mixin '$mixinName': declaration '$name' is not declared on '$mixinName' " +
          "itself. V1 binds only declarations on the concrete mixin class — move the " +
          "declaration onto '$mixinName'.",
      )
    }
  }

  internal fun <M : EntMixin> includeForMixin(factory: (EntMixin.Scope) -> M): M =
    include(factory)

  // ── Declaration checks ─────────────────────────────────────────

  /** Lists every field, edge and index declared in a form entkt cannot generate from. */
  fun findDeclarationProblems(): List<String> =
    findDeclarationBindingProblems() +
      findIndexDeclarationBindingProblems() +
      findIndexIdColumnProblems() +
      findVectorIndexAccessMethodProblems()

  /**
   * Whether a property of this type can only be a schema declaration, so that one that never bound
   * is a dropped declaration. [IndexableColumn] counts, although a foreign key handle and the id
   * have that type without being declarations; [holdsColumnReference] tells those apart.
   */
  private fun isDeclarationType(type: KClass<*>): Boolean =
    type.isSubclassOf(FieldBuilder::class) ||
      type.isSubclassOf(EdgeBuilderBase::class) ||
      type == FieldHandle::class ||
      type == IndexableColumn::class ||
      type == BelongsToHandle::class ||
      type == HasManyHandle::class ||
      type == HasOneHandle::class ||
      type == ManyToManyHandle::class

  /**
   * Whether [prop] holds a foreign key handle (`belongsTo(...).fk`) or an [EntId], which are passed to
   * `index(...)` and are not declarations. It reads the backing field, never the getter, so looking
   * cannot register a declaration.
   */
  private fun holdsColumnReference(prop: kotlin.reflect.KProperty1<*, *>): Boolean {
    val javaField = prop.javaField ?: return false
    return try {
      javaField.isAccessible = true
      val value = javaField.get(this)
      value is FkColumn || value is EntId
    } catch (_: Exception) {
      false
    }
  }

  /**
   * A declaration written with `=` registers a builder without binding its property name.
   * A declaration wrapped in `by lazy` can leave a property without a registered builder,
   * so validation inspects both registered builders and the schema's Kotlin properties.
   */
  private fun findDeclarationBindingProblems(): List<String> {
    val schemaName = this::class.simpleName ?: "<anonymous>"

    val unbound = buildList {
      for (f in fieldBuilders) if (f.declarationName == null) add("field '${f.fieldName}'")
      for (e in edgeBuilders) if (e.declarationName == null) add("edge '${e.diagnosticName}'")
    }
    if (unbound.isNotEmpty()) {
      // The rest reads each builder's declaration name, and would report a `=` declaration twice.
      return listOf(
        "Schema '$schemaName': ${unbound.joinToString(", ")} " +
          (if (unbound.size == 1) "is" else "are") +
          " registered but not bound to a Kotlin property, so no generated API name " +
          "exists. Declare with `by` instead of `=` — for example " +
          "`val myField by string(\"my_field\")`.",
      )
    }

    val problems = mutableListOf<String>()

    // Declaration names must be unique per schema. Kotlin already
    // guarantees this within one class, but a mixin contributes into
    // the host's namespace, so a host field and a mixin field — or
    // two included mixins — can still collide.
    val byDeclaration = mutableMapOf<String, String>()
    fun claim(name: String, what: String) {
      val existing = byDeclaration.put(name, what)
      if (existing != null) {
        problems.add(
          "Schema '$schemaName': declaration name '$name' is claimed by both " +
            "$existing and $what. Generated members would collide — rename one " +
            "declaration (a mixin contributes its fields into the including " +
            "schema's namespace).",
        )
      }
    }
    for (f in fieldBuilders) claim(f.declarationName!!, "field '${f.fieldName}'")
    for (e in edgeBuilders) claim(e.declarationName!!, "edge '${e.edgeName}'")

    val declaredHere: Set<String> = this::class.declaredMemberProperties
      .asSequence()
      .filter { it.visibility == KVisibility.PUBLIC }
      .map { it.name }
      .toSet()

    // Only a declaration bound *on this class* accounts for a
    // property of the same name. A mixin contributes into the host's
    // namespace, so without this filter a mixin field named `title`
    // would vouch for an unbound host `val title`, and the host's
    // column would vanish silently.
    val boundOnSchema: Set<String> = buildSet {
      for (f in fieldBuilders) if (!f.declarationFromMixin) f.declarationName?.let { add(it) }
      for (e in edgeBuilders) if (!e.declarationFromMixin) e.declarationName?.let { add(it) }
    }

    // `memberProperties`, not `declaredMemberProperties`: an unbound
    // declaration on an abstract schema base class is just as
    // invisible to the author, and is otherwise never inspected.
    for (prop in this::class.memberProperties) {
      if (prop.visibility != KVisibility.PUBLIC) continue
      val returnType = prop.returnType.classifier as? KClass<*> ?: continue
      if (!isDeclarationType(returnType)) continue
      if (prop.name in boundOnSchema) continue
      @Suppress("UNCHECKED_CAST")
      if (holdsColumnReference(prop as kotlin.reflect.KProperty1<Any, *>)) continue
      problems.add(
        "Schema '$schemaName': property '${prop.name}' holds a schema builder but never " +
          "bound a declaration name. Declare it directly with `by` — for example " +
          "`val ${prop.name} by string(\"...\")`. A wrapper delegate such as " +
          "`by lazy { ... }` or a computed getter (`get() = ...`) does not register " +
          "a declaration, and would silently drop the column.",
      )
    }

    for ((name, what) in byDeclaration) {
      val fromMixin = fieldBuilders.any { it.declarationName == name && it.declarationFromMixin } ||
        edgeBuilders.any { it.declarationName == name && it.declarationFromMixin }
      if (fromMixin || name in declaredHere) continue
      problems.add(
        "Schema '$schemaName': $what is bound to declaration '$name', which is not " +
          "declared on '$schemaName' itself. V1 binds only declarations on the " +
          "concrete schema class or an included mixin — move the declaration onto " +
          "'$schemaName', or contribute it through a mixin.",
      )
    }
    return problems
  }

  /** Named indexes have their own namespace; ordinary `=` indexes need no declaration binding. */
  private fun findIndexDeclarationBindingProblems(): List<String> {
    val schemaName = this::class.simpleName ?: "<anonymous>"
    val declaredHere = this::class.declaredMemberProperties
      .filter { it.visibility == KVisibility.PUBLIC }
      .map { it.name }
      .toSet()
    val problems = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    for (index in indexBuilders) {
      val name = index.declarationName ?: continue
      if (!seen.add(name)) {
        problems.add(
          "Schema '$schemaName': index declaration name '$name' is claimed by multiple indexes. " +
            "Generated indexes accessors would collide — rename one declaration.",
        )
      }
      if (index.declarationMixinClass == null && name !in declaredHere) {
        problems.add(
          "Schema '$schemaName': index declaration '$name' is not declared on '$schemaName' itself. " +
            "Declare it on the concrete schema class or contribute it through an included mixin.",
        )
      }
    }
    return problems
  }

  /** An id passed to `index(...)` must be this schema's own. */
  private fun findIndexIdColumnProblems(): List<String> {
    val schemaName = this::class.simpleName ?: "<anonymous>"
    return indexBuilders.flatMap { index -> index.findIdColumnProblems(id, schemaName) }
  }

  /** A `postgresVectorIndex(...)` is unfinished until `.hnsw(...)` or `.ivfflat(...)` names its access method. */
  private fun findVectorIndexAccessMethodProblems(): List<String> {
    val schemaName = this::class.simpleName ?: "<anonymous>"
    return indexBuilders.flatMap { index -> index.findAccessMethodProblems(schemaName) }
  }

  // ── Accessors ──────────────────────────────────────────────────

  fun fields(): List<Field> = fieldBuilders.map { it.build() }

  /** The fields that are not the foreign key column of a `belongsTo` edge. */
  fun nonForeignKeyFields(): List<Field> {
    val foreignKeyFieldNames = edges()
      .mapNotNull { edge -> (edge.kind as? EdgeKind.BelongsTo)?.field }
      .toSet()

    return fields().filterNot { field -> field.name in foreignKeyFieldNames }
  }

  fun edges(): List<Edge> = edgeBuilders.map { it.build() }

  /**
   * Lists the `belongsTo` edges on [edge]'s target that name [edge], declared on this schema, as
   * their inverse. A valid `hasMany` or `hasOne` edge has exactly one.
   */
  fun findInverseBelongsToEdges(edge: Edge): List<Edge> =
    edge.target.edges().filter { candidate ->
      candidate.kind is EdgeKind.BelongsTo && candidate.target === this && candidate.ref == edge.name
    }

  /**
   * Finds the inverse of [edge], declared on this schema, on its target schema.
   *
   * A `belongsTo` names its inverse with `.inverse(...)`, and has none without it. A `hasMany` or
   * `hasOne` is the inverse of the one `belongsTo` on its target that names it; this returns null
   * when no single `belongsTo` does, which validation reports.
   */
  fun findInverseEdge(edge: Edge): Edge? {
    if (edge.kind is EdgeKind.BelongsTo) {
      val inverseName = edge.ref ?: return null
      return edge.target.edges().first { candidate -> candidate.name == inverseName }
    }

    return findInverseBelongsToEdges(edge).singleOrNull()
  }

  fun indexes(): List<Index> = indexBuilders.map { it.build() }
}
