package example.spring.auth

import entkt.runtime.privacy.ViewerContext
import org.springframework.stereotype.Component
import org.springframework.web.context.annotation.RequestScope
import java.util.UUID

/**
 * Request-scoped authentication context. Populated by [AuthFilter]
 * from the X-User-Id header.
 */
@Component
@RequestScope
class AuthContext {
    var userId: UUID? = null
}

/** Capture the authenticated viewer once for an entity operation. */
fun AuthContext.viewerContext(): ViewerContext<AppViewer> =
    ViewerContext.AsViewer(AppViewer(userId))
