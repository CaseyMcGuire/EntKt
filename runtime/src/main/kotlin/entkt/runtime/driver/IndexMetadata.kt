package entkt.runtime.driver

/**
 * An index declared on an entity, over one or more columns. A unique index
 * declared with `.uniqueIndex()` is on [ColumnMetadata.hasUniqueIndex] instead.
 */
data class IndexMetadata(
    /** Column names in index order. */
    val columnNames: List<String>,
    val isUnique: Boolean = false,
    val name: String,
    /** Optional SQL WHERE clause for partial indexes (e.g. `"active = true"`). */
    val whereClause: String? = null,
    /**
     * Index access method, e.g. `"hnsw"` / `"ivfflat"` for `pgvector`. Null =
     * the dialect default (btree).
     */
    val accessMethod: String? = null,
    /**
     * Per-column operator class, e.g. `["vector_cosine_ops"]`. Null for btree.
     */
    val operatorClasses: List<String>? = null,
    /**
     * Index storage parameters rendered as `WITH (k = v, ...)`, e.g. IVFFlat
     * `{"lists": "100"}` or HNSW `{"m": "16"}`. Null/empty = no `WITH` clause.
     */
    val storageParameterNameToValue: Map<String, String>? = null,
)
