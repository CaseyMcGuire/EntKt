package entkt.schema

import kotlin.reflect.KProperty

@Suppress("UNCHECKED_CAST")
abstract class FieldBuilder<Self : FieldBuilder<Self, V>, V> internal constructor(
  override val fieldName: String,
  private val type: FieldType,
) : FieldHandle<V> {
  override val fieldType: FieldType get() = type

  @PublishedApi internal var declarationOwner: EntSchema? = null

  /**
   * The name of the `val` this builder is delegated to. [provideDelegate] sets it. Null for a builder
   * that was never bound, which [EntSchema.findDeclarationProblems] reports.
   */
  internal var declarationName: String? = null

  /** The [EntMixin] class this builder was bound inside, or null when it was bound on the schema. */
  internal var declarationMixinClass: kotlin.reflect.KClass<*>? = null

  /** True when this builder was bound inside an [EntMixin]. */
  internal val declarationFromMixin: Boolean get() = declarationMixinClass != null

  /**
   * Binds this builder to the property that declares it and returns the builder as the delegate, with
   * its own type, so that `val title by string("t")` is a [StringFieldBuilder].
   */
  operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): Self {
    declarationName = bindDeclarationName(
      property = property,
      kind = "Field",
      storageName = fieldName,
      owner = declarationOwner,
      existing = declarationName,
      thisRef = thisRef,
      mixinAllowed = true,
      onMixinBinding = { declarationMixinClass = it },
    )
    return self()
  }

  /** Reading the delegated property yields the builder itself. */
  operator fun getValue(thisRef: Any?, property: KProperty<*>): Self = self()

  private var nullable: Boolean = false
  private var columnUniqueIndex: ColumnUniqueIndex? = null
  private var immutable: Boolean = false
  private var sensitive: Boolean = false
  private var default: Any? = null
  private var updateDefault: UpdateDefault? = null
  private var enumClass: kotlin.reflect.KClass<out Enum<*>>? = null
  private var storage: ColumnStorage? = null
  private var jsonType: kotlin.reflect.KType? = null

  protected fun setUpdateDefault(value: UpdateDefault) {
    this.updateDefault = value
  }
  private var comment: String? = null

  private fun self(): Self = this as Self

  fun nullable(): Self = apply { nullable = true }.let { self() }
  fun immutable(): Self = apply { immutable = true }.let { self() }
  fun sensitive(): Self = apply { sensitive = true }.let { self() }
  protected fun setDefault(value: Any) { default = value }
  protected fun setUniqueIndex(name: String?) { columnUniqueIndex = ColumnUniqueIndex(name) }
  fun comment(text: String): Self = apply { comment = text }.let { self() }

  @PublishedApi
  internal fun setEnumClass(klass: kotlin.reflect.KClass<out Enum<*>>) {
    this.enumClass = klass
  }

  /**
   * Attach native storage metadata (e.g. Postgres `pgvector`). Set once at
   * registration (mirrors [setEnumClass]); folded into [Field] by [build].
   */
  @PublishedApi
  internal fun setNativeStorage(s: ColumnStorage) {
    this.storage = s
  }

  /** Native storage attached to this field (e.g. pgvector), or null. */
  internal val nativeStorage: ColumnStorage? get() = storage

  /**
   * Attach the full Kotlin type (including type arguments) for a typed JSON
   * field. Set once at registration (mirrors [setEnumClass]); folded into
   * [Field] by [build].
   */
  @PublishedApi
  internal fun setJsonType(type: kotlin.reflect.KType) {
    this.jsonType = type
  }

  fun build(): Field {
    return Field(
      name = fieldName,
      type = type,
      nullable = nullable,
      uniqueIndex = columnUniqueIndex,
      immutable = immutable,
      sensitive = sensitive,
      default = default,
      updateDefault = updateDefault,
      enumClass = enumClass,
      comment = comment,
      declarationName = declarationName,
      storage = storage,
      jsonType = jsonType,
    )
  }
}
