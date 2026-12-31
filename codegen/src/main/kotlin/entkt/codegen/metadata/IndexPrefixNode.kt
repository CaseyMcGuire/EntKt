package entkt.codegen.metadata

import entkt.schema.EntSchema

/**
 * A node in the tree of index column prefixes. The root has an empty [prefix] and stands for
 * `indexes` itself; every other node is reached by chaining equality methods.
 *
 * - [children]: the columns that can follow this prefix with an equality.
 * - [rangeColumns]: the columns that can follow with a `{ }` range block, which ends the chain.
 * - [isUniqueTerminal]: true when the prefix is all the columns of a unique index and none is
 *   nullable. Only then does the node get `find()`.
 */
internal class IndexPrefixNode(
  val prefix: List<IndexColumnGenerationSpec>,
  val children: List<IndexChild>,
  val rangeColumns: List<IndexColumnGenerationSpec>,
  val isUniqueTerminal: Boolean,
) {
  companion object {
    /**
     * Builds the root of the left-prefix tree of [schema]'s indexes that generate helpers, or
     * null when no index does.
     */
    fun rootOf(schema: EntSchema): IndexPrefixNode? {
      val indexes = IndexGenerationSpec.allOf(schema)
      if (indexes.isEmpty()) return null
      return buildIndexNode(emptyList(), indexes)
    }

    private fun buildIndexNode(
      prefix: List<IndexColumnGenerationSpec>,
      indexes: List<IndexGenerationSpec>,
    ): IndexPrefixNode {
      val depth = prefix.size

      // Unique terminal: a unique index whose full column list is exactly
      // this prefix, with no nullable column in it.
      val isUnique = prefix.isNotEmpty() &&
        prefix.all { !it.nullable } &&
        indexes.any { it.unique && it.columns.size == depth }

      // Group the next valid column (at this depth) across every index that
      // shares this prefix.
      val nextOrder = LinkedHashMap<String, IndexColumnGenerationSpec>()
      val nextIndexes = LinkedHashMap<String, MutableList<IndexGenerationSpec>>()
      for (idx in indexes) {
        if (idx.columns.size <= depth) continue
        val col = idx.columns[depth]
        nextOrder[col.columnName] = col
        nextIndexes.getOrPut(col.columnName) { mutableListOf() }.add(idx)
      }

      val children = nextOrder.map { (colName, col) ->
        IndexChild(col, buildIndexNode(prefix + col, nextIndexes.getValue(colName)))
      }
      val rangeColumns = nextOrder.values.filter { it.ordered }.toList()

      return IndexPrefixNode(prefix, children, rangeColumns, isUnique)
    }
  }

  /** This node and every node below it, each parent before its children. */
  fun findAllNodes(): List<IndexPrefixNode> {
    val nodes = mutableListOf(this)

    for (child in children) {
      nodes.addAll(child.node.findAllNodes())
    }

    return nodes
  }
}
