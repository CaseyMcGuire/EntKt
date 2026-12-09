package entkt.schema

import kotlin.reflect.KClass
import kotlin.reflect.KProperty

class IndexBuilder internal constructor(
    private val name: String,
    private val columns: List<IndexableColumn>,
    /** True when created via `postgresVectorIndex(...)` — gates `.hnsw()`/`.ivfflat()`. */
    private val isVectorIndex: Boolean = false,
) {
    internal var declarationOwner: EntSchema? = null
    internal var declarationName: String? = null
    internal var declarationMixinClass: KClass<*>? = null

    /**
     * Opt into a named full-key index accessor using the Kotlin property's name.
     * Ordinary `=` declarations retain the column-based helpers only.
     */
    operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): IndexBuilder {
        declarationName = bindDeclarationName(
            property = property,
            kind = "Index",
            storageName = name,
            owner = declarationOwner,
            existing = declarationName,
            thisRef = thisRef,
            mixinAllowed = true,
            onMixinBinding = { declarationMixinClass = it },
        )
        return this
    }

    operator fun getValue(thisRef: Any?, property: KProperty<*>): IndexBuilder = this

    private var unique: Boolean = false
    private var where: String? = null
    private var using: String? = null
    private var opclasses: List<String>? = null
    private var with: Map<String, String>? = null

    fun unique(): IndexBuilder = apply { unique = true }
    fun where(clause: String): IndexBuilder = apply { where = clause }

    /**
     * Attach native index metadata (access method + per-column operator class +
     * optional storage params) — e.g. pgvector's `USING hnsw (col
     * vector_cosine_ops)`. Set by the `entkt.postgres.vector` `.hnsw()` /
     * `.ivfflat()` builders; folded into [Index] by [build].
     */
    @PublishedApi
    internal fun setVectorIndex(using: String, opclasses: List<String>, with: Map<String, String>?) {
        require(isVectorIndex) {
            "Index '$name': .hnsw()/.ivfflat() is only valid on a postgresVectorIndex(...), not a plain index()"
        }
        this.using = using
        this.opclasses = opclasses
        this.with = with
    }

    /**
     * Lists each [EntId] column that is not [schemaId]. Runs once the schema
     * is constructed, the first point where its `id` is safe to read.
     * Ids are compared by value: a schema may declare `id` with a getter, and
     * then every read returns a new, equal instance.
     */
    internal fun findIdColumnProblems(schemaId: EntId, schemaName: String): List<String> {
        val problems = mutableListOf<String>()
        for (column in columns) {
            if (column !is EntId) {
                continue
            }
            if (column != schemaId) {
                problems.add(
                    "Schema '$schemaName': index '$name' includes $column, which is not this schema's id " +
                        "($schemaId). Pass the schema's own `id` to index(...).",
                )
            }
        }
        return problems
    }

    fun build(): Index {
        require(columns.isNotEmpty()) { "Index must have at least one field" }
        // The primary key already indexes the id on its own. A second index
        // over only the id is different from it only when it is partial,
        // because it then covers fewer rows.
        val coversOnlyTheId = columns.size == 1 && columns[0] is EntId
        if (coversOnlyTheId) {
            require(where != null) {
                "Index '$name' covers only the id, which the primary key already indexes. " +
                    "Add another column, or make the index partial with .where(...)"
            }
        }
        // Typed JSON columns can't be indexed in V1 (whole-document equality and
        // JSON indexes are deferred); reject them in any index, unique or not.
        val jsonColumn = columns.firstOrNull { (it as? FieldHandle<*>)?.fieldType == FieldType.JSON }
        if (jsonColumn != null) {
            error("Index '$name' includes JSON column '${jsonColumn.fieldName}'; JSON columns cannot be indexed")
        }
        if (isVectorIndex) {
            // A pgvector index has no UNIQUE form, and needs an access method
            // (there is no default btree opclass for `vector`).
            require(!unique) { "pgvector index '$name' cannot be UNIQUE" }
            require(using != null) {
                "postgresVectorIndex('$name') requires an access method; call .hnsw(...) or .ivfflat(...)"
            }
        }
        return Index(
            name = name,
            fields = columns.map { it.fieldName },
            unique = unique,
            where = where,
            using = using,
            opclasses = opclasses,
            with = with,
            declarationName = declarationName,
        )
    }
}
