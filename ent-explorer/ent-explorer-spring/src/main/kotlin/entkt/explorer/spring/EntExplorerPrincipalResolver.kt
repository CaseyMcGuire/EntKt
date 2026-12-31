package entkt.explorer.spring

import entkt.explorer.EntExplorerRequest
import jakarta.servlet.http.HttpServletRequest
import org.springframework.context.annotation.Bean

/**
 * Resolves the application identity handed to the explorer's `authorize` and
 * `viewerContext` callbacks as [EntExplorerRequest.principal]. The default
 * uses the servlet's `userPrincipal` (populated by Spring Security);
 * applications with custom auth declare their own bean:
 *
 * ```kotlin
 * @Bean
 * fun entExplorerPrincipalResolver(auth: AuthContext) =
 *     EntExplorerPrincipalResolver { auth.userId }
 * ```
 */
fun interface EntExplorerPrincipalResolver {
  fun resolve(request: HttpServletRequest): Any?
}
