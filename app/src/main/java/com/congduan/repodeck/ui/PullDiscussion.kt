package com.congduan.repodeck.ui

import com.congduan.repodeck.data.PullRequestInfo
import com.congduan.repodeck.data.TimelineEvent

/** Quotes a comment body into the draft input, appending after existing text and leaving a blank line. */
fun quoteComment(body: String, existing: String = ""): String {
    if (body.isBlank()) return existing
    val normalized = body.replace("\r\n", "\n").trimEnd('\n')
    val quoted = normalized.lines().joinToString("\n") { line ->
        if (line.isEmpty()) ">" else "> $line"
    }
    val prefix = when {
        existing.isBlank() -> ""
        existing.endsWith("\n\n") -> existing
        existing.endsWith("\n") -> existing + "\n"
        else -> existing + "\n\n"
    }
    return prefix + quoted + "\n\n"
}

/** Maps a timeline event to a single readable line; null means the event is not shown. */
fun timelineSummary(event: TimelineEvent): String? {
    val actor = event.actor?.login?.takeIf { it.isNotBlank() } ?: "someone"
    val action = when (event.event) {
        "merged" -> "$actor merged this pull request"
        "closed" -> "$actor closed this"
        "reopened" -> "$actor reopened this"
        "renamed" -> {
            val to = event.rename?.to?.takeIf { it.isNotBlank() } ?: return null
            "$actor renamed this to $to"
        }
        "labeled" -> {
            val name = event.label?.name?.takeIf { it.isNotBlank() } ?: return null
            "$actor labeled this with $name"
        }
        "unlabeled" -> {
            val name = event.label?.name?.takeIf { it.isNotBlank() } ?: return null
            "$actor unlabeled this with $name"
        }
        "assigned" -> {
            val assignee = event.assignee?.login?.takeIf { it.isNotBlank() } ?: return null
            "$actor assigned $assignee"
        }
        else -> return null
    }
    val date = event.createdAt?.trim()?.takeIf { it.isNotEmpty() }?.take(10)
    return if (date != null) "$action · $date" else action
}

/** Status badge for a pull request; a closed pull request always reads Closed, even when it was a draft. */
fun pullRequestStatusLabel(info: PullRequestInfo): String = when {
    info.merged -> "Merged"
    info.state.equals("closed", ignoreCase = true) -> "Closed"
    info.draft -> "Draft"
    info.state.equals("open", ignoreCase = true) -> "Open"
    info.state.isNotBlank() -> info.state.replaceFirstChar { it.uppercaseChar() }
    else -> "Open"
}

/** Display label for a pull request review state badge. */
fun reviewStateLabel(state: String): String = when (state.trim().uppercase()) {
    "APPROVED" -> "Approved"
    "CHANGES_REQUESTED" -> "Changes requested"
    "COMMENTED" -> "Commented"
    "DISMISSED" -> "Dismissed"
    "PENDING" -> "Pending"
    else -> state.trim().lowercase()
        .replace('_', ' ')
        .replaceFirstChar { it.uppercaseChar() }
        .ifBlank { "Review" }
}
