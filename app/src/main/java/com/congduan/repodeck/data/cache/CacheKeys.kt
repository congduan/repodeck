package com.congduan.repodeck.data.cache

/** Central key format so cache entries and prefix invalidations cannot collide. */
object CacheKeys {
    const val SEARCH_PREFIX = "search|"
    const val MY_REPOS_PREFIX = "myrepos|"
    const val STARS_PREFIX = "stars|"
    const val INBOX_PREFIX = "inbox|"
    const val REPO_PREFIX = "repo|"
    const val README_PREFIX = "readme|"
    const val WORK_PREFIX = "work|"
    const val ISSUE_PREFIX = "issue|"
    const val COMMENTS_PREFIX = "comments|"
    const val RELEASES_PREFIX = "releases|"
    const val RELEASE_PREFIX = "release|"
    const val CONTENTS_PREFIX = "contents|"
    const val BRANCHES_PREFIX = "branches|"
    const val TAGS_PREFIX = "tags|"
    const val PULL_PREFIX = "pull|"
    const val PULL_REVIEWS_PREFIX = "pullreviews|"
    const val PULL_REVIEW_COMMENTS_PREFIX = "pullcomments|"
    const val TIMELINE_PREFIX = "timeline|"

    // Escape the delimiter and its own escape character so components cannot forge boundaries.
    private fun part(value: String) = value.replace("%", "%25").replace("|", "%7C")

    fun search(query: String, sort: String, page: Int) = "search|${part(query)}|${part(sort)}|$page"
    fun myRepos(page: Int) = "myrepos|$page"
    fun stars(page: Int) = "stars|$page"
    fun inbox(page: Int, filterName: String) = "inbox|${part(filterName)}|$page"
    fun repo(owner: String, name: String) = "repo|${part(owner)}/${part(name)}"
    fun readme(owner: String, name: String, ref: String?) = "readme|${part(owner)}/${part(name)}|${part(ref.orEmpty())}"
    fun readmePrefix(owner: String, name: String) = "readme|${part(owner)}/${part(name)}|"
    fun work(owner: String, name: String, pulls: Boolean, state: String, page: Int) =
        "work|${part(owner)}/${part(name)}|${if (pulls) "pulls" else "issues"}|${part(state)}|$page"
    fun workPrefix(owner: String, name: String) = "work|${part(owner)}/${part(name)}|"
    fun workItem(owner: String, name: String, number: Int) = "issue|${part(owner)}/${part(name)}|$number"
    fun workItemPrefix(owner: String, name: String) = "issue|${part(owner)}/${part(name)}|"
    fun comments(owner: String, name: String, number: Int, page: Int) =
        "comments|${part(owner)}/${part(name)}|$number|$page"
    fun commentsPrefix(owner: String, name: String, number: Int) = "comments|${part(owner)}/${part(name)}|$number|"
    fun commentsRepoPrefix(owner: String, name: String) = "comments|${part(owner)}/${part(name)}|"
    fun releases(owner: String, name: String, page: Int) = "releases|${part(owner)}/${part(name)}|$page"
    fun releasesPrefix(owner: String, name: String) = "releases|${part(owner)}/${part(name)}|"
    fun release(owner: String, name: String, id: Long) = "release|${part(owner)}/${part(name)}|$id"
    fun releasePrefix(owner: String, name: String) = "release|${part(owner)}/${part(name)}|"
    fun contents(owner: String, name: String, ref: String?, path: String) =
        "contents|${part(owner)}/${part(name)}|${part(ref.orEmpty())}|${part(path)}"
    fun contentsPrefix(owner: String, name: String) = "contents|${part(owner)}/${part(name)}|"
    fun branches(owner: String, name: String, page: Int) = "branches|${part(owner)}/${part(name)}|$page"
    fun branchesPrefix(owner: String, name: String) = "branches|${part(owner)}/${part(name)}|"
    fun tags(owner: String, name: String, page: Int) = "tags|${part(owner)}/${part(name)}|$page"
    fun tagsPrefix(owner: String, name: String) = "tags|${part(owner)}/${part(name)}|"
    fun pull(owner: String, name: String, number: Int) = "pull|${part(owner)}/${part(name)}|$number"
    fun pullReviews(owner: String, name: String, number: Int, page: Int) =
        "pullreviews|${part(owner)}/${part(name)}|$number|$page"
    fun pullReviewsPrefix(owner: String, name: String, number: Int) =
        "pullreviews|${part(owner)}/${part(name)}|$number|"
    fun pullReviewComments(owner: String, name: String, number: Int, page: Int) =
        "pullcomments|${part(owner)}/${part(name)}|$number|$page"
    fun pullReviewCommentsPrefix(owner: String, name: String, number: Int) =
        "pullcomments|${part(owner)}/${part(name)}|$number|"
    fun pullReviewCommentsRepoPrefix(owner: String, name: String) =
        "pullcomments|${part(owner)}/${part(name)}|"
    fun pullFiles(owner: String, name: String, number: Int, page: Int) =
        "pullfiles|${part(owner)}/${part(name)}|$number|$page"
    fun pullFilesPrefix(owner: String, name: String, number: Int) =
        "pullfiles|${part(owner)}/${part(name)}|$number|"
    fun timeline(owner: String, name: String, number: Int) =
        "timeline|${part(owner)}/${part(name)}|$number|1"
    fun timelinePrefix(owner: String, name: String, number: Int) =
        "timeline|${part(owner)}/${part(name)}|$number|"
    fun timelineRepoPrefix(owner: String, name: String) =
        "timeline|${part(owner)}/${part(name)}|"
}
