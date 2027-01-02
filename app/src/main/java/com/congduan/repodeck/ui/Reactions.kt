package com.congduan.repodeck.ui

import com.congduan.repodeck.data.REACTION_CONTENTS
import com.congduan.repodeck.data.ReactionSummary

fun reactionEmoji(content: String): String = when (content) {
    "+1" -> "👍"
    "-1" -> "👎"
    "laugh" -> "😄"
    "hooray" -> "🎉"
    "confused" -> "😕"
    "heart" -> "❤️"
    "rocket" -> "🚀"
    "eyes" -> "👀"
    else -> "?"
}

fun reactionName(content: String): String = when (content) {
    "+1" -> "Thumbs up"
    "-1" -> "Thumbs down"
    "laugh" -> "Laugh"
    "hooray" -> "Hooray"
    "confused" -> "Confused"
    "heart" -> "Heart"
    "rocket" -> "Rocket"
    "eyes" -> "Eyes"
    else -> content
}

fun ReactionSummary.countFor(content: String): Int = when (content) {
    "+1" -> plusOne
    "-1" -> minusOne
    "laugh" -> laugh
    "hooray" -> hooray
    "confused" -> confused
    "heart" -> heart
    "rocket" -> rocket
    "eyes" -> eyes
    else -> 0
}

fun visibleReactions(summary: ReactionSummary?): List<Pair<String, Int>> {
    if (summary == null) return emptyList()
    return REACTION_CONTENTS.mapNotNull { content ->
        val count = summary.countFor(content)
        if (count > 0) content to count else null
    }
}

fun toggleMine(mine: Set<String>, content: String, added: Boolean): Set<String> =
    if (added) mine + content else mine - content
