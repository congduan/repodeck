package com.congduan.repodeck.ui

import com.congduan.repodeck.data.LabelInfo
import com.congduan.repodeck.data.PullRequestInfo
import com.congduan.repodeck.data.RenameInfo
import com.congduan.repodeck.data.TimelineEvent
import com.congduan.repodeck.data.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PullDiscussionTest {
    @Test
    fun quoteCommentPrefixesEachLineAndLeavesBlankLine() {
        assertEquals("> hello\n\n", quoteComment("hello"))
        assertEquals(">   one\n> two\n>\n> three  \n\n", quoteComment("  one\ntwo\n\nthree  "))
        assertEquals("> same\n\n", quoteComment("same", ""))
    }

    @Test
    fun quoteCommentAppendsAfterExistingDraft() {
        assertEquals("draft\n\n> quoted\n\n", quoteComment("quoted", "draft"))
        assertEquals("draft\n\n> a\n> b\n\n", quoteComment("a\nb", "draft\n\n"))
        assertEquals("> a\n\n", quoteComment("a", "   "))
    }

    @Test
    fun quoteCommentWithBlankBodyKeepsDraft() {
        assertEquals("", quoteComment(""))
        assertEquals("   ", quoteComment(" \n ", "   "))
        assertEquals("draft", quoteComment("   ", "draft"))
    }

    @Test
    fun quoteCommentPreservesIndentationAndTrailingWhitespace() {
        assertEquals(">     val x = 1\n> plain\n\n", quoteComment("    val x = 1\nplain"))
        assertEquals("> a  \n> b  \n\n", quoteComment("a  \nb  "))
        assertEquals("line  \n\n> quoted\n\n", quoteComment("quoted", "line  "))
        assertEquals("> a\n> b\n\n", quoteComment("a\r\nb"))
    }

    @Test
    fun quoteCommentRepeatedQuotesDoNotAccumulateExtraBlankLines() {
        val first = quoteComment("one", "draft")
        val second = quoteComment("two", first)
        assertEquals("draft\n\n> one\n\n> two\n\n", second)
        assertFalse(second.contains("\n\n\n"))
        assertEquals("> one\n\n> two\n\n", quoteComment("two", quoteComment("one")))
    }

    @Test
    fun timelineSummaryFormatsKeyEventsWithDate() {
        val actor = User("alice")
        assertEquals(
            "alice merged this pull request · 2027-01-01",
            timelineSummary(TimelineEvent(event = "merged", actor = actor, createdAt = "2027-01-01T12:30:00Z")),
        )
        assertEquals(
            "alice closed this · 2027-01-02",
            timelineSummary(TimelineEvent(event = "closed", actor = actor, createdAt = "2027-01-02T00:00:00Z")),
        )
        assertEquals(
            "alice reopened this · 2027-01-03",
            timelineSummary(TimelineEvent(event = "reopened", actor = actor, createdAt = "2027-01-03T00:00:00Z")),
        )
        assertEquals(
            "alice renamed this to fix/thing · 2027-01-04",
            timelineSummary(TimelineEvent(event = "renamed", actor = actor, createdAt = "2027-01-04T00:00:00Z",
                rename = RenameInfo(from = "old", to = "fix/thing"))),
        )
        assertEquals(
            "alice labeled this with bug · 2027-01-05",
            timelineSummary(TimelineEvent(event = "labeled", actor = actor, createdAt = "2027-01-05T00:00:00Z",
                label = LabelInfo("bug"))),
        )
        assertEquals(
            "alice unlabeled this with bug · 2027-01-06",
            timelineSummary(TimelineEvent(event = "unlabeled", actor = actor, createdAt = "2027-01-06T00:00:00Z",
                label = LabelInfo("bug"))),
        )
        assertEquals(
            "alice assigned bob · 2027-01-07",
            timelineSummary(TimelineEvent(event = "assigned", actor = actor, createdAt = "2027-01-07T00:00:00Z",
                assignee = User("bob"))),
        )
    }

    @Test
    fun timelineSummarySkipsOtherEventsAndHandlesMissingFieldsSafely() {
        listOf("commented", "committed", "reviewed", "unknown", "", "MERGED").forEach { name ->
            assertNull(timelineSummary(TimelineEvent(event = name, actor = User("alice"))))
        }
        assertNull(timelineSummary(TimelineEvent(event = "renamed", actor = User("alice"))))
        assertNull(timelineSummary(TimelineEvent(event = "renamed", actor = User("alice"), rename = RenameInfo(to = " "))))
        assertNull(timelineSummary(TimelineEvent(event = "labeled", actor = User("alice"))))
        assertNull(timelineSummary(TimelineEvent(event = "unlabeled", actor = User("alice"), label = LabelInfo(null))))
        assertNull(timelineSummary(TimelineEvent(event = "assigned", actor = User("alice"))))

        val noFields = timelineSummary(TimelineEvent(event = "merged"))
        assertEquals("someone merged this pull request", noFields)
        assertFalse(noFields.orEmpty().contains("null"))
        val noDate = timelineSummary(TimelineEvent(event = "closed", actor = User("alice"), createdAt = " "))
        assertEquals("alice closed this", noDate)
        assertFalse(noDate.orEmpty().contains("null"))
        val blankActor = timelineSummary(TimelineEvent(event = "merged", actor = User(" "), createdAt = "2027-01-01T00:00:00Z"))
        assertEquals("someone merged this pull request · 2027-01-01", blankActor)
    }

    @Test
    fun reviewStateLabelMapsKnownStatesAndNormalizesFallback() {
        assertEquals("Approved", reviewStateLabel("APPROVED"))
        assertEquals("Changes requested", reviewStateLabel("CHANGES_REQUESTED"))
        assertEquals("Commented", reviewStateLabel("COMMENTED"))
        assertEquals("Dismissed", reviewStateLabel("DISMISSED"))
        assertEquals("Pending", reviewStateLabel("PENDING"))
        assertEquals("Approved", reviewStateLabel(" approved "))
        assertEquals("Needs review", reviewStateLabel("needs_review"))
        assertEquals("Review", reviewStateLabel("  "))
    }

    @Test
    fun pullRequestStatusLabelPrefersMergedThenClosedOverDraft() {
        assertEquals("Merged", pullRequestStatusLabel(PullRequestInfo(merged = true, state = "closed", draft = true)))
        assertEquals("Closed", pullRequestStatusLabel(PullRequestInfo(state = "closed", draft = true)))
        assertEquals("Draft", pullRequestStatusLabel(PullRequestInfo(state = "open", draft = true)))
        assertEquals("Open", pullRequestStatusLabel(PullRequestInfo(state = "open")))
        assertEquals("Weird", pullRequestStatusLabel(PullRequestInfo(state = "weird")))
        assertEquals("Open", pullRequestStatusLabel(PullRequestInfo()))
    }
}
