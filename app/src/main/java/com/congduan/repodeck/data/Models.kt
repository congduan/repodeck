package com.congduan.repodeck.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class User(
    val login: String,
    val id: Long = 0,
    val name: String? = null,
    val bio: String? = null,
    @SerialName("avatar_url") val avatar: String? = null,
    @SerialName("public_repos") val publicRepos: Int = 0,
    val followers: Int = 0,
    val following: Int = 0,
    val company: String? = null,
    val blog: String? = null,
    val location: String? = null,
    @SerialName("twitter_username") val twitterUsername: String? = null,
)

@Serializable
data class Repo(
    val id: Long,
    val name: String,
    @SerialName("full_name") val fullName: String,
    val owner: User,
    val description: String? = null,
    @SerialName("html_url") val htmlUrl: String,
    val language: String? = null,
    @SerialName("stargazers_count") val stars: Int = 0,
    @SerialName("forks_count") val forks: Int = 0,
    @SerialName("open_issues_count") val openIssues: Int = 0,
    @SerialName("private") val isPrivate: Boolean = false,
    val archived: Boolean = false,
    @SerialName("default_branch") val defaultBranch: String = "main",
    @SerialName("updated_at") val updatedAt: String? = null,
    val topics: List<String> = emptyList(),
)

@Serializable
data class SearchResponse(val items: List<Repo> = emptyList())

@Serializable
data class WorkItem(
    val id: Long,
    val number: Int,
    val title: String,
    val state: String,
    val user: User? = null,
    @SerialName("html_url") val htmlUrl: String,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("pull_request") val pullRequest: kotlinx.serialization.json.JsonObject? = null,
    val draft: Boolean = false,
    val body: String? = null,
    val reactions: ReactionSummary? = null,
)

@Serializable
data class ContentEntry(
    val name: String,
    val path: String,
    val type: String,
    val size: Long = 0,
    val encoding: String? = null,
    val content: String? = null,
    val sha: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
)

@Serializable
data class WorkComment(
    val id: Long,
    val body: String? = null,
    val user: User? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val reactions: ReactionSummary? = null,
)

@Serializable
data class ReactionSummary(
    @SerialName("total_count") val totalCount: Int = 0,
    @SerialName("+1") val plusOne: Int = 0,
    @SerialName("-1") val minusOne: Int = 0,
    val laugh: Int = 0,
    val hooray: Int = 0,
    val confused: Int = 0,
    val heart: Int = 0,
    val rocket: Int = 0,
    val eyes: Int = 0,
)

@Serializable
data class Reaction(
    val id: Long = 0,
    val content: String = "",
    val user: User? = null,
)

val REACTION_CONTENTS: List<String> = listOf("+1", "-1", "laugh", "hooray", "confused", "heart", "rocket", "eyes")

fun validReactionContent(content: String): Boolean = content in REACTION_CONTENTS

val REVIEW_EVENTS: List<String> = listOf("APPROVE", "REQUEST_CHANGES", "COMMENT")

fun validReviewEvent(event: String): Boolean = event in REVIEW_EVENTS

@Serializable
data class PullBranchRef(val ref: String = "")

@Serializable
data class PullRequestInfo(
    val number: Int = 0,
    val state: String = "",
    val merged: Boolean = false,
    val draft: Boolean = false,
    val head: PullBranchRef = PullBranchRef(),
    val base: PullBranchRef = PullBranchRef(),
    val additions: Int = 0,
    val deletions: Int = 0,
    @SerialName("changed_files") val changedFiles: Int = 0,
)

@Serializable
data class PullReview(
    val id: Long = 0,
    val user: User? = null,
    val state: String = "",
    val body: String? = null,
    @SerialName("submitted_at") val submittedAt: String? = null,
)

@Serializable
data class PullReviewComment(
    val id: Long = 0,
    val user: User? = null,
    val body: String? = null,
    val path: String? = null,
    @SerialName("diff_hunk") val diffHunk: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("in_reply_to_id") val inReplyToId: Long? = null,
    val reactions: ReactionSummary? = null,
)

@Serializable
data class PullFile(
    val filename: String = "",
    val status: String = "",
    val additions: Int = 0,
    val deletions: Int = 0,
    val changes: Int = 0,
    val patch: String? = null,
    @SerialName("previous_filename") val previousFilename: String? = null,
    @SerialName("blob_url") val blobUrl: String? = null,
)

@Serializable
data class RenameInfo(
    val from: String? = null,
    val to: String? = null,
)

@Serializable
data class LabelInfo(val name: String? = null)

@Serializable
data class TimelineEvent(
    val event: String = "",
    val actor: User? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val rename: RenameInfo? = null,
    val label: LabelInfo? = null,
    val assignee: User? = null,
)

@Serializable
data class Release(
    val id: Long,
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String,
    @SerialName("published_at") val publishedAt: String? = null,
)

@Serializable
data class InboxSubject(
    val title: String,
    val type: String,
    val url: String? = null,
    @SerialName("latest_comment_url") val latestCommentUrl: String? = null,
)

@Serializable
data class InboxItem(
    val id: String,
    val unread: Boolean,
    val reason: String,
    val subject: InboxSubject,
    val repository: Repo,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class RefCommit(val sha: String = "")

@Serializable
data class BranchRef(val name: String, val commit: RefCommit = RefCommit())

@Serializable
data class TagRef(val name: String, val commit: RefCommit = RefCommit())

enum class RefKind { Branch, Tag }

data class Page<T>(val items: List<T>, val hasNext: Boolean, val fromCache: Boolean = false)
