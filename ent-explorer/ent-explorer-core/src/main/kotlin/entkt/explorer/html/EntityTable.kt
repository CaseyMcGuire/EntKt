package entkt.explorer.html

import entkt.explorer.EntExplorerEntity
import kotlinx.html.FlowContent
import kotlinx.html.a
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.tr

/** Entity overview rows for the home and entity-index pages. */
internal fun FlowContent.entityTable(entities: List<EntExplorerEntity<*, *>>, urls: ExplorerUrls) {
    card {
        table {
            thead { tr { th { +"Entity" }; th { +"Table" }; th { +"Columns" }; th { +"Edges" } } }
            tbody {
                for (entity in entities) {
                    tr {
                        td { a(href = urls.entityList(entity.routeName)) { +entity.displayName } }
                        td { +entity.schema.tableName }
                        td { +entity.columns.size.toString() }
                        td { +entity.edges.size.toString() }
                    }
                }
            }
        }
    }
}
