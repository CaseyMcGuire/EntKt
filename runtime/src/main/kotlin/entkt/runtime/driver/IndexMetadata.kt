package entkt.runtime.driver

/**
 * A composite index on one or more columns. Single-column unique
 * constraints are expressed directly on [ColumnMetadata.unique]; this
 * type covers multi-column and non-unique indexes declared via the
 * schema DSL's `index(...)` method.
 */
data class IndexMetadata(
    /** Column names in index order. */
    val columns: List<String>,
    /** Whether this is a UNIQUE index. */
    val unique: Boolean = false,
    /** The index name. */
    val name: String,
    /** Optional SQL WHERE clause for partial indexes (e.g. `"active = true"`). */
    val where: String? = null,
    /**
     * Index access method, e.g. `"hnsw"` / `"ivfflat"` for `pgvector`. Null =
     * the dialect default (btree).
     */
    val using: String? = null,
    /**
     * Per-column operator class, e.g. `["vector_cosine_ops"]`. Null for btree.
     */
    val opclasses: List<String>? = null,
    /**
     * Index storage parameters rendered as `WITH (k = v, ...)`, e.g. IVFFlat
     * `{"lists": "100"}` or HNSW `{"m": "16"}`. Null/empty = no `WITH` clause.
     */
    val with: Map<String, String>? = null,
)
