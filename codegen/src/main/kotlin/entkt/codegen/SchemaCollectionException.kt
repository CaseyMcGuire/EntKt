package entkt.codegen

/** Thrown by [collectSchemas] when the schemas on the classpath cannot be collected. */
class SchemaCollectionException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
