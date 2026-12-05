package com.avi.mikud.domain.engine

/** The decisions the engine can make (see spec §40). */
enum class DecisionType { ALLOW, BLOCK, WARN, REQUIRE_APPROVAL, REQUIRE_COOLDOWN, ENFORCEMENT_UNAVAILABLE }

enum class BlockReason {
    QUICK_BLOCK, POMODORO, SCHEDULE, USAGE_LIMIT, OPEN_LIMIT, ALWAYS_ON,
    WEBSITE, ADULT_CONTENT, UNSUPPORTED_BROWSER, CONTENT_RULE, STRICT_MODE, PURCHASE,
    PARENT_LOCK, PARENT_SCHEDULE, PARENT_LIMIT, PARENT_APP, PARENT_NEW_APP, SHABBAT,
    SELF_LOCK, SELF_SCHEDULE, SELF_LIMIT, SELF_APP, NONE
}

/** What the user can do next. */
enum class NextAction { NONE, WAIT, STOP_OR_PAUSE, REQUEST_UNLOCK, CANNOT_UNLOCK, ASK_PARENT }

/** One rule that currently blocks the item. */
data class Match(
    val reason: BlockReason,
    val profileId: Long?,
    val profileName: String?,
    /** null = no end time. */
    val until: Long?,
    val detail: String = "",
)

data class Decision(
    val type: DecisionType,
    val reason: BlockReason = BlockReason.NONE,
    val profileId: Long? = null,
    val profileName: String? = null,
    val until: Long? = null,
    val nextAction: NextAction = NextAction.NONE,
    val matches: List<Match> = emptyList(),
    /** For WARN: remaining budget in millis. */
    val remainingMs: Long? = null,
) {
    val isBlocking: Boolean get() = type == DecisionType.BLOCK

    companion object {
        val ALLOW = Decision(DecisionType.ALLOW)
    }
}
