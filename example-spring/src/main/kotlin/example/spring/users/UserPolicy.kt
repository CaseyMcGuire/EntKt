package example.spring.users

import entkt.runtime.privacy.EntityPolicy
import entkt.runtime.privacy.PrivacyDecision
import entkt.runtime.privacy.PrivacyRule
import entkt.runtime.privacy.PrivacyRuleContext
import entkt.runtime.privacy.allowAll
import entkt.runtime.validation.ValidationRule
import entkt.runtime.validation.max
import entkt.runtime.validation.maxLength
import entkt.runtime.validation.min
import entkt.runtime.validation.minLength
import example.ent.ReadOnlyEntClient
import example.ent.User
import example.ent.UserDeleteRuleInput
import example.ent.UserPolicyScope
import example.ent.UserUpdateRuleInput
import example.ent.UserWriteCandidate
import example.spring.auth.AppViewer

object UserPolicy : EntityPolicy<User, UserPolicyScope> {
    private val fieldRules = listOf(
        minLength(UserWriteCandidate::name, 1),
        maxLength(UserWriteCandidate::name, 64),
        min(UserWriteCandidate::age, 0),
        max(UserWriteCandidate::age, 150),
    )

    override fun configure(scope: UserPolicyScope) = scope.run {
        privacy {
            // Profiles are public and registration is open in this demo —
            // `allowAll` is the stock rule, so no per-type rule is needed.
            load(allowAll)
            create(allowAll)
            update(AllowSelfUpdate())
            delete(AllowSelfDelete())
        }
        validation {
            // An update checks the same rules against the row it would write.
            for (rule in fieldRules) {
                create(rule)
                update(ValidationRule { context, item -> rule.validate(context, item.candidate) })
            }
        }
    }
}

/** Only the user themselves can update their profile. */
class AllowSelfUpdate : PrivacyRule<AppViewer, ReadOnlyEntClient, UserUpdateRuleInput> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: UserUpdateRuleInput,
    ): PrivacyDecision {
        val viewerId = context.viewer.userId
            ?: return PrivacyDecision.Deny("authentication required")
        return if (viewerId == item.before.id) PrivacyDecision.Allow
        else PrivacyDecision.Deny("can only update your own profile")
    }
}

/** Only the user themselves can delete their account. */
class AllowSelfDelete : PrivacyRule<AppViewer, ReadOnlyEntClient, UserDeleteRuleInput> {
    override fun run(
        context: PrivacyRuleContext<AppViewer, ReadOnlyEntClient>,
        item: UserDeleteRuleInput,
    ): PrivacyDecision {
        val viewerId = context.viewer.userId
            ?: return PrivacyDecision.Deny("authentication required")
        return if (viewerId == item.entity.id) PrivacyDecision.Allow
        else PrivacyDecision.Deny("can only delete your own account")
    }
}
