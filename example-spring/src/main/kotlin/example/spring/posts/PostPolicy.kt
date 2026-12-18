package example.spring.posts

import entkt.runtime.privacy.EntityPolicy
import entkt.runtime.privacy.PrivacyDecision
import entkt.runtime.privacy.PrivacyRule
import entkt.runtime.privacy.PrivacyRuleContext
import entkt.runtime.validation.ValidationRule
import entkt.runtime.validation.maxLength
import entkt.runtime.validation.minLength
import example.ent.ReadOnlyEntClient
import example.ent.PostWriteCandidate
import example.ent.PostDeleteRuleInput
import example.ent.PostPolicyScope
import example.ent.PostUpdateRuleInput
import example.ent.Post
import example.spring.auth.AppViewer

object PostPolicy : EntityPolicy<Post, PostPolicyScope> {
    private val titleRules = listOf(
        minLength(PostWriteCandidate::title, 1),
        maxLength(PostWriteCandidate::title, 200),
    )

    override fun configure(scope: PostPolicyScope) = scope.run {
        privacy {
            load(AllowPublishedPosts(), AllowAuthorLoad())
            create(RequireAuthToCreate())
            update(AllowAuthorUpdate())
            delete(AllowAuthorDelete())
        }
        validation {
            // An update checks the same rules against the row it would write.
            for (rule in titleRules) {
                create(rule)
                update(ValidationRule { context, item -> rule.validate(context, item.candidate) })
            }
        }
    }
}

/** Published posts are visible to everyone. */
class AllowPublishedPosts : PrivacyRule<AppViewer, ReadOnlyEntClient, Post> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: Post,
    ): PrivacyDecision =
        if (item.published) PrivacyDecision.Allow
        else PrivacyDecision.Continue
}

/** Unpublished posts are visible to their author. */
class AllowAuthorLoad : PrivacyRule<AppViewer, ReadOnlyEntClient, Post> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: Post,
    ): PrivacyDecision {
        val viewerId = context.viewer.userId ?: return PrivacyDecision.Continue
        return if (viewerId == item.authorId) PrivacyDecision.Allow
        else PrivacyDecision.Continue
    }
}

/** Any authenticated user can create posts; anonymous callers are denied. */
class RequireAuthToCreate : PrivacyRule<AppViewer, ReadOnlyEntClient, PostWriteCandidate> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: PostWriteCandidate,
    ): PrivacyDecision =
        if (context.viewer.userId == null) PrivacyDecision.Deny("authentication required")
        else PrivacyDecision.Allow
}

/** Only the author can update their post. */
class AllowAuthorUpdate : PrivacyRule<AppViewer, ReadOnlyEntClient, PostUpdateRuleInput> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: PostUpdateRuleInput,
    ): PrivacyDecision {
        val viewerId = context.viewer.userId
            ?: return PrivacyDecision.Deny("authentication required")
        return if (viewerId == item.before.authorId) PrivacyDecision.Allow
        else PrivacyDecision.Deny("only the author can update this post")
    }
}

/** Only the author can delete their post. */
class AllowAuthorDelete : PrivacyRule<AppViewer, ReadOnlyEntClient, PostDeleteRuleInput> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: PostDeleteRuleInput,
    ): PrivacyDecision {
        val viewerId = context.viewer.userId
            ?: return PrivacyDecision.Deny("authentication required")
        return if (viewerId == item.entity.authorId) PrivacyDecision.Allow
        else PrivacyDecision.Deny("only the author can delete this post")
    }
}
