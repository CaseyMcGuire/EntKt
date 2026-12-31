package entkt.schema

import kotlin.reflect.KClass

/**
 * A reusable set of fields and indexes that a schema includes. Its declarations register on the
 * including schema. A mixin has no table and no id, and cannot declare edges.
 */
abstract class EntMixin protected constructor(
  scope: Scope,
) {
  @PublishedApi
  internal val schema: Scope = scope

  protected fun string(name: String) = schema.string(name)
  protected fun bool(name: String) = schema.bool(name)
  protected fun int(name: String) = schema.int(name)
  protected fun long(name: String) = schema.long(name)
  protected fun float(name: String) = schema.float(name)
  protected fun double(name: String) = schema.double(name)
  protected fun instant(name: String) = schema.instant(name)
  protected fun date(name: String) = schema.date(name)
  protected fun uuid(name: String) = schema.uuid(name)
  protected fun bytes(name: String) = schema.bytes(name)

  protected inline fun <reified E : Enum<E>> enum(name: String) = schema.enum<E>(name)

  protected fun <T : Any> json(name: String, klass: KClass<T>): JsonFieldBuilder<T> = schema.json(name, klass)

  protected inline fun <reified T : Any> json(name: String): JsonFieldBuilder<T> = schema.json<T>(name)

  protected fun index(name: String, vararg fields: IndexableColumn) =
    schema.index(name, *fields)

  protected fun <M : EntMixin> include(factory: (Scope) -> M): M = schema.include(factory)

  class Scope internal constructor(
    @PublishedApi
    internal val host: EntSchema,
  ) {
    fun string(name: String) = host.stringForMixin(name)
    fun bool(name: String) = host.boolForMixin(name)
    fun int(name: String) = host.intForMixin(name)
    fun long(name: String) = host.longForMixin(name)
    fun float(name: String) = host.floatForMixin(name)
    fun double(name: String) = host.doubleForMixin(name)
    fun instant(name: String) = host.instantForMixin(name)
    fun date(name: String) = host.dateForMixin(name)
    fun uuid(name: String) = host.uuidForMixin(name)
    fun bytes(name: String) = host.bytesForMixin(name)

    @PublishedApi
    internal inline fun <reified E : Enum<E>> enum(name: String) = host.enumForMixin<E>(name)

    fun <T : Any> json(name: String, klass: KClass<T>): JsonFieldBuilder<T> = host.jsonForMixin(name, klass)

    @PublishedApi
    internal inline fun <reified T : Any> json(name: String): JsonFieldBuilder<T> = host.jsonForMixin<T>(name)

    fun index(name: String, vararg fields: IndexableColumn) = host.indexForMixin(name, *fields)

    fun <M : EntMixin> include(factory: (Scope) -> M): M = host.includeForMixin(factory)
  }
}
