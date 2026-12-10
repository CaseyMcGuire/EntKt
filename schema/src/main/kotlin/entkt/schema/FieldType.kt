package entkt.schema

enum class FieldType {
    STRING,
    BOOL,
    INT,
    LONG,
    FLOAT,
    DOUBLE,
    INSTANT,
    DATE,
    UUID,
    BYTES,
    ENUM,

    /**
     * Postgres `pgvector` column. The
     * specifics live on the column's [ColumnStorage.Native]; this is just the
     * discriminator codegen and the driver switch on. Declared via the
     * `entkt.postgres.vector.postgresVector(name, dimensions)` extension.
     */
    PGVECTOR,

    /** A typed JSON field encoded by the configured mapper. */
    JSON,
}
