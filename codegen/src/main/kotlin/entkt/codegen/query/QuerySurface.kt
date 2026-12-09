package entkt.codegen.query

import com.squareup.kotlinpoet.ClassName

/** Names the two query surfaces; their configuration and execution implementations are shared. */
internal enum class QuerySurface(
    private val querySuffix: String,
    private val indexesSuffix: String,
) {
    Full("Query", "Indexes"),
    ReadOnly("ReadQuery", "ReadIndexes"),
    ;

    fun queryClass(packageName: String, entityName: String): ClassName =
        ClassName(packageName, entityName + querySuffix)

    fun indexesClass(packageName: String, entityName: String): ClassName =
        ClassName(packageName, entityName + indexesSuffix)
}
