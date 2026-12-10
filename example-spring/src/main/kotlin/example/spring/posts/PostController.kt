package example.spring.posts

import entkt.runtime.privacy.ViewerContext
import entkt.runtime.query.requireLoaded
import example.ent.EntClient
import example.ent.Post
import example.ent.PostTag
import example.spring.auth.AuthContext
import example.spring.auth.viewerContext
import example.spring.tags.TagResponse
import example.spring.tags.toResponse
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/posts")
class PostController(
    private val client: EntClient,
    private val auth: AuthContext,
) {

    @GetMapping
    fun list(@RequestParam published: Boolean?): List<PostResponse> {
        val viewerContext = auth.viewerContext()
        val posts = client.posts.query {
            if (published != null) where(Post.published eq published)
            orderBy(Post.createdAt.desc())
        }.all(viewerContext).getOrThrow()
        return posts.map { it.toResponse() }
    }

    @GetMapping("/{id}")
    fun get(@PathVariable id: Long): PostResponse {
        val viewerContext = auth.viewerContext()
        val post = client.posts.findById(viewerContext, id).getOrThrow()
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        return post.toResponse()
    }

    @PostMapping
    fun create(@RequestBody req: CreatePostRequest): PostResponse {
        val viewerContext = auth.viewerContext()
        // Verify author exists
        val author = client.users.findById(viewerContext, req.authorId).getOrThrow()
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Author not found")

        val post = client.posts.create {
            title = req.title
            body = req.body
            published = req.published
            this.authorId = author.id
        }.saveAndLoad(viewerContext).getOrThrow()
        return post.toResponse()
    }

    @PutMapping("/{id}")
    fun update(@PathVariable id: Long, @RequestBody req: UpdatePostRequest): PostResponse {
        val viewerContext = auth.viewerContext()
        // No pre-load: `update(id)` does its own internal findRowById.
        // Missing-row → Failed(EntTargetAbsentException) → 404 via ErrorHandler.
        val updated = client.posts.update(id) {
            req.title?.let { title = it }
            req.body?.let { body = it }
            req.published?.let { published = it }
        }.saveAndLoad(viewerContext).getOrThrow()
        return updated.toResponse()
    }

    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long) {
        val viewerContext = auth.viewerContext()
        if (!client.posts.deleteById(viewerContext, id).getOrThrow()) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND)
        }
    }

    /**
     * List tags on a post.
     *
     * Demonstrates the generated forward M2M *eager-load* surface
     * (`PostQueryScope.loadTags { }`) declared by `Post.tags =
     * manyToMany<Tag>().throughEntity<PostTag>(...)`. The query
     * fetches the matching `Post` row plus all related `Tag` rows in
     * the runtime's M2M-eager-load helper (junction-IN → target-IN);
     * the loaded list lands on the entity's generated `Edges.tags`
     * field as `EdgeState.Loaded(tags)`. Compare to the shaped traversal in
     * [TagController.posts]: this path returns the tags on a single
     * known post via eager loading; that path returns the posts that
     * carry a single known tag via `queryPosts()` lowering to
     * `Predicate.HasM2MEdgeFromShape`.
     */
    @GetMapping("/{id}/tags")
    fun tags(@PathVariable id: Long): List<TagResponse> {
        val viewerContext = auth.viewerContext()
        val post = client.posts.query {
            where(Post.id eq id)
            loadTags()
        }.firstOrNull(viewerContext).getOrThrow()
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        return post.edges.tags.requireLoaded().map { it.toResponse() }
    }

    /** Add a tag to a post. Idempotent — re-tagging is a no-op. */
    @PostMapping("/{id}/tags")
    fun addTag(@PathVariable id: Long, @RequestBody req: AddTagRequest): TagResponse {
        val viewerContext = auth.viewerContext()
        val post = client.posts.findById(viewerContext, id).getOrThrow()
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val tag = client.tags.findById(viewerContext, req.tagId).getOrThrow()
            ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Tag not found")
        val alreadyLinked = client.postTags.query {
            where((PostTag.postId eq id) and (PostTag.tagId eq req.tagId))
        }.firstOrNull(
            ViewerContext.privacyBypass_DANGEROUS("check existing post-tag link"),
        ).getOrThrow() != null
        if (!alreadyLinked) {
            client.postTags.create {
                this.postId = post.id
                this.tagId = tag.id
            }.save(viewerContext).getOrThrow()
        }
        return tag.toResponse()
    }

    /** Remove a tag from a post. */
    @DeleteMapping("/{postId}/tags/{tagId}")
    fun removeTag(@PathVariable postId: Long, @PathVariable tagId: Int) {
        val viewerContext = auth.viewerContext()
        client.posts.findById(viewerContext, postId).getOrThrow()
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val deleted = client.postTags.deleteMany(
            viewerContext,
            (PostTag.postId eq postId) and (PostTag.tagId eq tagId),
        ).getOrThrow()
        if (deleted == 0) {
            throw ResponseStatusException(HttpStatus.NOT_FOUND)
        }
    }
}
