package com.congduan.repodeck.data.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheKeysTest {
    @Test fun keysForDifferentResourcesDoNotCollide() {
        val keys = listOf(
            CacheKeys.search("q", "stars", 1),
            CacheKeys.myRepos(1),
            CacheKeys.stars(1),
            CacheKeys.inbox(1, "Unread"),
            CacheKeys.repo("demo", "app"),
            CacheKeys.readme("demo", "app", null),
            CacheKeys.work("demo", "app", false, "open", 1),
            CacheKeys.workItem("demo", "app", 7),
            CacheKeys.comments("demo", "app", 7, 1),
            CacheKeys.releases("demo", "app", 1),
            CacheKeys.release("demo", "app", 99L),
            CacheKeys.contents("demo", "app", "main", "a.txt"),
            CacheKeys.branches("demo", "app", 1),
            CacheKeys.tags("demo", "app", 1),
            CacheKeys.pull("demo", "app", 7),
            CacheKeys.pullReviews("demo", "app", 7, 1),
            CacheKeys.pullReviewComments("demo", "app", 7, 1),
            CacheKeys.timeline("demo", "app", 7),
        )
        assertEquals(keys.size, keys.toSet().size)
        assertEquals("search|q|stars|1", CacheKeys.search("q", "stars", 1))
        assertEquals("myrepos|2", CacheKeys.myRepos(2))
        assertEquals("stars|3", CacheKeys.stars(3))
        assertEquals("inbox|All|4", CacheKeys.inbox(4, "All"))
        assertEquals("repo|demo/app", CacheKeys.repo("demo", "app"))
        assertEquals("readme|demo/app|", CacheKeys.readme("demo", "app", null))
        assertEquals("work|demo/app|issues|open|1", CacheKeys.work("demo", "app", false, "open", 1))
        assertEquals("work|demo/app|pulls|closed|2", CacheKeys.work("demo", "app", true, "closed", 2))
        assertEquals("issue|demo/app|7", CacheKeys.workItem("demo", "app", 7))
        assertEquals("comments|demo/app|7|1", CacheKeys.comments("demo", "app", 7, 1))
        assertEquals("releases|demo/app|1", CacheKeys.releases("demo", "app", 1))
        assertEquals("release|demo/app|99", CacheKeys.release("demo", "app", 99L))
        assertEquals("contents|demo/app|main|a.txt", CacheKeys.contents("demo", "app", "main", "a.txt"))
        assertEquals("branches|demo/app|1", CacheKeys.branches("demo", "app", 1))
        assertEquals("tags|demo/app|1", CacheKeys.tags("demo", "app", 1))
        assertEquals("pull|demo/app|7", CacheKeys.pull("demo", "app", 7))
        assertEquals("pullreviews|demo/app|7|1", CacheKeys.pullReviews("demo", "app", 7, 1))
        assertEquals("pullcomments|demo/app|7|1", CacheKeys.pullReviewComments("demo", "app", 7, 1))
        assertEquals("timeline|demo/app|7|1", CacheKeys.timeline("demo", "app", 7))
    }

    @Test fun prefixesMatchOnlyTheirResourceAndRepository() {
        assertTrue(CacheKeys.search("q", "stars", 1).startsWith(CacheKeys.SEARCH_PREFIX))
        assertTrue(CacheKeys.myRepos(1).startsWith(CacheKeys.MY_REPOS_PREFIX))
        assertTrue(CacheKeys.stars(1).startsWith(CacheKeys.STARS_PREFIX))
        assertTrue(CacheKeys.inbox(1, "Unread").startsWith(CacheKeys.INBOX_PREFIX))

        val work = CacheKeys.work("demo", "app", true, "open", 2)
        assertTrue(work.startsWith(CacheKeys.workPrefix("demo", "app")))
        assertFalse(CacheKeys.work("demo", "app2", true, "open", 2).startsWith(CacheKeys.workPrefix("demo", "app")))
        assertFalse(work.startsWith(CacheKeys.workPrefix("demo", "app2")))

        val readme = CacheKeys.readme("demo", "app", "main")
        assertTrue(readme.startsWith(CacheKeys.readmePrefix("demo", "app")))
        assertFalse(CacheKeys.readme("demo", "app2", "main").startsWith(CacheKeys.readmePrefix("demo", "app")))

        val item = CacheKeys.workItem("demo", "app", 7)
        assertTrue(item.startsWith(CacheKeys.workItemPrefix("demo", "app")))
        assertFalse(CacheKeys.workItem("demo", "app2", 7).startsWith(CacheKeys.workItemPrefix("demo", "app")))

        val comments = CacheKeys.comments("demo", "app", 7, 1)
        assertTrue(comments.startsWith(CacheKeys.commentsPrefix("demo", "app", 7)))
        assertFalse(CacheKeys.comments("demo", "app", 70, 1).startsWith(CacheKeys.commentsPrefix("demo", "app", 7)))

        val releases = CacheKeys.releases("demo", "app", 1)
        assertTrue(releases.startsWith(CacheKeys.releasesPrefix("demo", "app")))
        assertFalse(CacheKeys.releases("demo", "app2", 1).startsWith(CacheKeys.releasesPrefix("demo", "app")))

        val release = CacheKeys.release("demo", "app", 9L)
        assertTrue(release.startsWith(CacheKeys.releasePrefix("demo", "app")))
        assertFalse(releases.startsWith(CacheKeys.releasePrefix("demo", "app")))
        assertFalse(CacheKeys.release("demo", "app2", 9L).startsWith(CacheKeys.releasePrefix("demo", "app")))

        val contents = CacheKeys.contents("demo", "app", "main", "src/a.kt")
        assertTrue(contents.startsWith(CacheKeys.contentsPrefix("demo", "app")))
        assertFalse(CacheKeys.contents("demo", "app2", "main", "a.kt").startsWith(CacheKeys.contentsPrefix("demo", "app")))

        val branches = CacheKeys.branches("demo", "app", 1)
        assertTrue(branches.startsWith(CacheKeys.branchesPrefix("demo", "app")))
        assertFalse(CacheKeys.branches("demo", "app2", 1).startsWith(CacheKeys.branchesPrefix("demo", "app")))

        val tags = CacheKeys.tags("demo", "app", 1)
        assertTrue(tags.startsWith(CacheKeys.tagsPrefix("demo", "app")))
        assertFalse(CacheKeys.tags("demo", "app2", 1).startsWith(CacheKeys.tagsPrefix("demo", "app")))

        val pull = CacheKeys.pull("demo", "app", 7)
        assertTrue(pull.startsWith(CacheKeys.PULL_PREFIX))
        assertNotEquals(pull, CacheKeys.pull("demo", "app2", 7))

        val reviews = CacheKeys.pullReviews("demo", "app", 7, 1)
        assertTrue(reviews.startsWith(CacheKeys.PULL_REVIEWS_PREFIX))
        assertTrue(reviews.startsWith(CacheKeys.pullReviewsPrefix("demo", "app", 7)))
        assertFalse(CacheKeys.pullReviews("demo", "app", 70, 1).startsWith(CacheKeys.pullReviewsPrefix("demo", "app", 7)))
        assertFalse(CacheKeys.pullReviews("demo", "app2", 7, 1).startsWith(CacheKeys.pullReviewsPrefix("demo", "app", 7)))
        assertFalse(pull.startsWith(CacheKeys.PULL_REVIEWS_PREFIX))

        val pullComments = CacheKeys.pullReviewComments("demo", "app", 7, 1)
        assertTrue(pullComments.startsWith(CacheKeys.PULL_REVIEW_COMMENTS_PREFIX))
        assertTrue(pullComments.startsWith(CacheKeys.pullReviewCommentsPrefix("demo", "app", 7)))
        assertFalse(CacheKeys.pullReviewComments("demo", "app", 70, 1)
            .startsWith(CacheKeys.pullReviewCommentsPrefix("demo", "app", 7)))
        assertFalse(CacheKeys.pullReviewComments("demo", "app2", 7, 1)
            .startsWith(CacheKeys.pullReviewCommentsPrefix("demo", "app", 7)))
        assertFalse(pull.startsWith(CacheKeys.PULL_REVIEW_COMMENTS_PREFIX))

        val timeline = CacheKeys.timeline("demo", "app", 7)
        assertTrue(timeline.startsWith(CacheKeys.TIMELINE_PREFIX))
        assertTrue(timeline.startsWith(CacheKeys.timelinePrefix("demo", "app", 7)))
        assertTrue(timeline.startsWith(CacheKeys.timelineRepoPrefix("demo", "app")))
        assertFalse(CacheKeys.timeline("demo", "app", 70).startsWith(CacheKeys.timelinePrefix("demo", "app", 7)))
        assertFalse(CacheKeys.timeline("demo", "app2", 7).startsWith(CacheKeys.timelineRepoPrefix("demo", "app")))
    }

    @Test
    fun pullDiscussionPrefixesAreMutuallyIsolated() {
        val prefixes = listOf(
            CacheKeys.PULL_PREFIX,
            CacheKeys.PULL_REVIEWS_PREFIX,
            CacheKeys.PULL_REVIEW_COMMENTS_PREFIX,
            CacheKeys.TIMELINE_PREFIX,
            CacheKeys.COMMENTS_PREFIX,
            CacheKeys.WORK_PREFIX,
        )
        prefixes.forEach { a ->
            prefixes.filter { it != a }.forEach { b ->
                assertFalse("$a must not start with $b", a.startsWith(b))
                assertFalse("$b must not start with $a", b.startsWith(a))
            }
        }
        assertFalse(CacheKeys.pull("demo", "app", 7).startsWith(CacheKeys.PULL_REVIEWS_PREFIX))
        assertFalse(CacheKeys.pull("demo", "app", 7).startsWith(CacheKeys.PULL_REVIEW_COMMENTS_PREFIX))
        assertFalse(CacheKeys.pull("demo", "app", 7).startsWith(CacheKeys.TIMELINE_PREFIX))
    }

    @Test fun repoKeysRequireExactRemovalBecausePrefixWouldOverlap() {
        val app = CacheKeys.repo("demo", "app")
        val app2 = CacheKeys.repo("demo", "app2")
        assertNotEquals(app, app2)
        // Demonstrates why repo entries are removed by exact key instead of a prefix.
        assertTrue(app2.startsWith(app))
    }

    @Test fun escapedComponentsDoNotCollide() {
        assertNotEquals(
            CacheKeys.contents("o", "n", "a|b", "c"),
            CacheKeys.contents("o", "n", "a", "b|c"),
        )
        assertNotEquals(
            CacheKeys.search("a|b", "stars", 1),
            CacheKeys.search("a", "b|stars", 1),
        )
        assertNotEquals(
            CacheKeys.contents("o", "n", "main", "dir/a%2Fb"),
            CacheKeys.contents("o", "n", "main", "dir/a/b"),
        )
        assertNotEquals(
            CacheKeys.contents("o", "n", "main", "dir/a%7Cb"),
            CacheKeys.contents("o", "n", "main", "dir/a|b"),
        )
        assertTrue(CacheKeys.contents("o", "n", "a|b", "c").startsWith(CacheKeys.contentsPrefix("o", "n")))
        assertNotEquals(
            CacheKeys.timeline("o", "n", 7),
            CacheKeys.timeline("o", "n", 70),
        )
        assertNotEquals(
            CacheKeys.pullReviews("o", "n", 7, 1),
            CacheKeys.pullReviewComments("o", "n", 7, 1),
        )
        assertNotEquals(
            CacheKeys.pull("o", "n", 7),
            CacheKeys.pullReviews("o", "n", 7, 1),
        )
    }
}
