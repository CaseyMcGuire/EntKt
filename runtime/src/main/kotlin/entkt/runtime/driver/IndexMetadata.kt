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
    /** Index access method. A null value uses the driver's default. */
    val accessMethod: String? = null,
    /** Explicit operator classes in [columnNames] order, when specified. */
    val operatorClasses: List<String>? = null,
    /** A null or empty map omits explicit storage parameters. */
    val storageParameterNameToValue: Map<String, String>? = null,
)
