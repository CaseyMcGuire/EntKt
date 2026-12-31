package entkt.explorer.spring

import entkt.explorer.EntExplorer
import entkt.explorer.EntExplorerRequest
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.servlet.function.RequestPredicates
import org.springframework.web.servlet.function.RouterFunction
import org.springframework.web.servlet.function.RouterFunctions
import org.springframework.web.servlet.function.ServerResponse

/**
 * Mounts the application's [EntExplorer] bean at its configured path. It does not create an
 * explorer: the application declares one, with its own authorization and viewer context, and
 * nothing happens until it does.
 *
 * ```kotlin
 * @Bean
 * fun entExplorer(client: EntClient): EntExplorer<AppViewer, EntClient> =
 *     EntExplorer(client, GeneratedEntExplorerRegistry) {
 *         authorize { it.principal != null }
 *         viewerContext { ... }
 *     }
 * ```
 *
 * The route takes every HTTP method at the path and below it, and the explorer decides the
 * response. It receives the request URI as sent, still percent-encoded.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBean(EntExplorer::class)
class EntExplorerAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  fun entExplorerPrincipalResolver(): EntExplorerPrincipalResolver =
    EntExplorerPrincipalResolver { request -> request.userPrincipal }

  @Bean
  fun entExplorerRoutes(
    explorer: EntExplorer<*, *>,
    principalResolver: EntExplorerPrincipalResolver,
  ): RouterFunction<ServerResponse> {
    val path = explorer.path.trimEnd('/')
    val predicate = RequestPredicates.path(path).or(RequestPredicates.path("$path/**"))
    return RouterFunctions.route(predicate) { serverRequest ->
      val http = serverRequest.servletRequest()
      val response = explorer.handle(
        EntExplorerRequest(
          path = http.requestURI,
          method = http.method,
          query = http.parameterMap.mapValues { it.value.toList() },
          principal = principalResolver.resolve(http),
        ),
      )
      if (response.unmapped) {
        // Unauthorized cloak: surface Boot's own error handling so
        // the response is bit-identical to any unmapped route —
        // probing /_ent reveals nothing.
        throw ResponseStatusException(HttpStatus.NOT_FOUND)
      }
      ServerResponse.status(response.status)
        .header("Content-Type", response.contentType)
        .body(response.body)
    }
  }
}
