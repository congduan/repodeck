@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.congduan.repodeck.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.congduan.repodeck.BuildConfig
import com.congduan.repodeck.data.*
import com.congduan.repodeck.ui.markdown.CodeHighlighter
import com.congduan.repodeck.ui.markdown.MarkdownCard
import com.congduan.repodeck.ui.markdown.markdownCard
import com.congduan.repodeck.ui.markdown.rememberMarkdownCardState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

private val DetailItemGap = 12.dp
private val WorkItemGap = 16.dp

private data class Nav(val destination: Destination, val title: String, val icon: ImageVector)
private val tabs = listOf(
    Nav(Destination.Discover, "Discover", Icons.Outlined.Explore),
    Nav(Destination.Repositories, "Repos", Icons.Outlined.FolderOpen),
    Nav(Destination.Stars, "Stars", Icons.Outlined.StarBorder),
    Nav(Destination.Inbox, "Inbox", Icons.Outlined.NotificationsNone),
    Nav(Destination.Account, "Account", Icons.Outlined.PersonOutline),
)

@Composable
fun RepoDeckApp(vm: DeckViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    BackHandler(enabled = s.detail != null) { vm.back() }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        val wide = maxWidth >= 720.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    header = { BrandMark(Modifier.padding(vertical = 16.dp)) },
                ) {
                    tabs.forEach { tab ->
                        NavigationRailItem(selected = s.destination == tab.destination,
                            onClick = { vm.go(tab.destination) },
                            icon = { Icon(tab.icon, null) }, label = { Text(tab.title) })
                    }
                }
                VerticalDivider()
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    if (s.detail == null) HomeHeader(s, vm) else DetailHeader(s.detail!!, vm)
                },
                bottomBar = {
                    if (!wide && s.detail == null) NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                    ) {
                        tabs.forEach { tab -> NavigationBarItem(
                            selected = s.destination == tab.destination,
                            onClick = { vm.go(tab.destination) },
                            icon = { Icon(tab.icon, null) }, label = { Text(tab.title) }) }
                    }
                }
            ) { inner ->
                Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
                    val d = s.detail
                    if (d != null) DetailScreen(d, s.account, vm,
                        Modifier.widthIn(max = 1000.dp).fillMaxWidth())
                    else HomeScreen(s, vm, Modifier.widthIn(max = 1000.dp).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun BrandMark(modifier: Modifier = Modifier) {
    Surface(modifier.size(38.dp), shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.primaryContainer) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.DashboardCustomize, contentDescription = "RepoDeck",
                tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun HomeHeader(s: DeckState, vm: DeckViewModel) {
    TopAppBar(
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        title = {
            Text(
                tabs.firstOrNull { it.destination == s.destination }?.title ?: "RepoDeck",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        },
        actions = {
            if (s.destination != Destination.Account) IconButton(onClick = vm::refresh, enabled = !s.loading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
            }
            IconButton(onClick = { vm.go(Destination.Account) }) { Avatar(s.account, 32) }
        },
    )
}

@Composable
private fun DetailHeader(d: DetailState, vm: DeckViewModel) {
    val context = LocalContext.current
    TopAppBar(
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        navigationIcon = { IconButton(onClick = { vm.back() }) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
        } },
        title = {
            Column {
                Text(d.repo.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text(d.repo.owner.login, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        actions = {
            IconButton(onClick = vm::refreshDetail, enabled = !d.loading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh repository")
            }
            IconButton(onClick = { openExternal(context, d.repo.htmlUrl) }) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open repository on GitHub")
            }
        },
    )
}

private fun openExternal(context: android.content.Context, url: String?) {
    val target = url?.let { LinkPolicy.externalUrl(it) } ?: return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
}

@Composable
private fun Avatar(user: User?, size: Int) {
    val url = user?.avatar?.let { raw ->
        val uri = Uri.parse(raw)
        raw.takeIf { uri.scheme == "https" && uri.host == "avatars.githubusercontent.com" }
    }
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center) {
        if (url != null) AsyncImage(model = url, contentDescription = user?.login,
            modifier = Modifier.fillMaxSize())
        else Text(user?.login?.take(1)?.uppercase(Locale.ROOT) ?: "G",
            color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HomeScreen(s: DeckState, vm: DeckViewModel, modifier: Modifier) {
    if (s.destination == Destination.Account) {
        AccountScreen(s, vm, modifier)
        return
    }
    val needsAccount = s.destination != Destination.Discover && s.account == null
    val context = LocalContext.current
    // refresh() clears the lists before fetching, so the indicator is tied to user-initiated
    // pulls only and never to load-more pagination.
    var pullRefreshing by remember(s.destination) { mutableStateOf(false) }
    LaunchedEffect(s.loading) { if (!s.loading) pullRefreshing = false }
    PullToRefreshBox(
        isRefreshing = pullRefreshing && s.loading,
        onRefresh = {
            if (!s.loading) {
                pullRefreshing = true
                vm.refresh()
            }
        },
        modifier = modifier.fillMaxHeight(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp, 10.dp, 18.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (s.destination == Destination.Discover) item {
                SearchArea(s, vm)
            }
            if (s.offlineNotice) item {
                OfflineNotice()
            }
            if (needsAccount) item {
                EmptyPanel("Make it yours", "Sign in to access your personal repositories, stars and notifications.",
                    Icons.Outlined.AccountCircle, "Sign in", { vm.go(Destination.Account) })
            } else {
                if (s.destination == Destination.Inbox) {
                    item { InboxToolbar(s, vm) }
                    s.inboxNotice?.let { notice ->
                        item { InboxNotice(notice, s.inboxExternalUrl, context, vm::clearInboxNotice) }
                    }
                }
                if (s.error != null) item { ErrorPanel(s.error, vm::refresh) }
                if (s.loading && s.repos.isEmpty() && s.inbox.isEmpty()) item { LoadingPanel() }
                if (s.destination == Destination.Inbox) {
                    items(s.inbox, key = { it.id }) { inbox ->
                        InboxCard(inbox, s.inboxBusy, { vm.openNotification(inbox) }, { vm.markRead(inbox) }, { vm.unsubscribe(inbox) })
                    }
                    if (!s.loading && s.error == null && s.inbox.isEmpty()) item {
                        val message = when (s.inboxFilter) {
                            InboxFilter.Unread -> "No unread notifications returned by GitHub."
                            InboxFilter.Participating -> "No notifications where you are participating."
                            InboxFilter.All -> "No notifications returned by GitHub."
                        }
                        EmptyPanel("You're caught up", message, Icons.Outlined.NotificationsNone)
                    }
                } else {
                    items(s.repos, key = { it.id }) { repo -> RepoCard(repo) { vm.openRepo(repo) } }
                    if (!s.loading && s.error == null && s.repos.isEmpty()) item {
                        EmptyPanel("No repositories", "Try a different search or refresh the list.", Icons.Outlined.FolderOpen)
                    }
                }
                if (s.hasNext || (s.loading && (s.repos.isNotEmpty() || s.inbox.isNotEmpty())))
                    item { MoreButton(s.loading, vm::loadMore) }
            }
        }
    }
}

@Composable
private fun OfflineNotice() {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text("Showing cached content · offline",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun SearchArea(s: DeckState, vm: DeckViewModel) {
    var input by remember(s.query) { mutableStateOf(s.query) }
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); vm.search(input) }
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (input.isEmpty()) Text("Search repositories, language:rust…", maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(value = input, onValueChange = { input = it.replace("\n", " ") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.fillMaxWidth())
            }
            if (input.isNotEmpty()) IconButton(onClick = { input = "" }) {
                Icon(Icons.Outlined.Close, contentDescription = "Clear", modifier = Modifier.size(17.dp))
            }
            IconButton(onClick = { submit() }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Search", modifier = Modifier.size(19.dp))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = s.sort == "stars", onClick = { vm.changeSort("stars") }, label = { Text("Most stars") })
        FilterChip(selected = s.sort == "updated", onClick = { vm.changeSort("updated") }, label = { Text("Recently updated") })
        FilterChip(selected = s.sort == "forks", onClick = { vm.changeSort("forks") }, label = { Text("Most forks") })
    }
    Spacer(Modifier.height(10.dp))
    Text(if (s.query.isBlank()) "POPULAR REPOSITORIES" else "SEARCH RESULTS",
        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ScreenHeading(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(description, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RepoCard(repo: Repo, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Avatar(repo.owner, 44)
                Column(Modifier.weight(1f)) {
                    Text(repo.owner.login, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(repo.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (repo.isPrivate) BadgeTag("Private")
                else Icon(Icons.Outlined.ChevronRight, "Open", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            repo.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(15.dp), verticalAlignment = Alignment.CenterVertically) {
                repo.language?.let { Language(it) }
                Stat(Icons.Outlined.StarBorder, compact(repo.stars), "stars")
                Stat(Icons.AutoMirrored.Outlined.CallSplit, compact(repo.forks), "forks")
                if (repo.archived) BadgeTag("Archived")
            }
        }
    }
}

@Composable
private fun Language(language: String) {
    val color = when (language.lowercase()) {
        "kotlin" -> Color(0xFF7F52FF)
        "java" -> Color(0xFFB07219)
        "rust" -> Color(0xFFDEA584)
        "python" -> Color(0xFF3776AB)
        "typescript" -> Color(0xFF3178C6)
        "javascript" -> Color(0xFFF1E05A)
        else -> MaterialTheme.colorScheme.primary
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Text(language, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun compact(n: Int): String = when {
    n >= 1_000_000 -> String.format(Locale.ROOT, "%.1fM", n / 1_000_000.0)
    n >= 1000 -> String.format(Locale.ROOT, "%.1fk", n / 1000.0)
    else -> n.toString()
}

@Composable
private fun Stat(icon: ImageVector, value: String, description: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(17.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun BadgeTag(label: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraSmall) {
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun InboxToolbar(s: DeckState, vm: DeckViewModel) {
    var confirmAll by remember { mutableStateOf(false) }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Mark all notifications as read?") },
        text = { Text("This marks every thread in your GitHub notifications as read.") },
        confirmButton = { TextButton(onClick = { confirmAll = false; vm.markAllRead() }) { Text("Mark all read") } },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = s.inboxFilter == InboxFilter.Unread,
                onClick = { vm.setInboxFilter(InboxFilter.Unread) }, label = { Text("Unread") })
            FilterChip(selected = s.inboxFilter == InboxFilter.Participating,
                onClick = { vm.setInboxFilter(InboxFilter.Participating) }, label = { Text("Participating") })
            FilterChip(selected = s.inboxFilter == InboxFilter.All,
                onClick = { vm.setInboxFilter(InboxFilter.All) }, label = { Text("All") })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { confirmAll = true },
                enabled = s.inbox.any { it.unread } && !s.inboxBusy) { Text("Mark all read") }
            if (s.inboxBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun InboxNotice(
    notice: String,
    externalUrl: String?,
    context: android.content.Context,
    onDismiss: () -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(notice, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            if (externalUrl != null) TextButton(onClick = { openExternal(context, externalUrl) }) {
                Text("Open on GitHub")
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = "Dismiss")
            }
        }
    }
}

@Composable
private fun InboxCard(
    item: InboxItem,
    busy: Boolean,
    onClick: () -> Unit,
    onMarkRead: () -> Unit,
    onUnsubscribe: () -> Unit,
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top) {
                val icon = when (item.subject.type) {
                    "PullRequest" -> Icons.AutoMirrored.Outlined.CallSplit
                    "Issue" -> Icons.Outlined.BugReport
                    "Release" -> Icons.Outlined.NewReleases
                    else -> Icons.Outlined.NotificationsNone
                }
                Icon(icon, contentDescription = item.subject.type, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.repository.fullName, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(item.subject.title, fontWeight = FontWeight.SemiBold)
                    Text("${item.reason} · ${item.updatedAt.take(10)}", style = MaterialTheme.typography.labelSmall)
                    Text(NotificationRoutes.destinationLabel(item.subject, item.repository.fullName),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium)
                }
                if (item.unread) Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
            }
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (item.unread) TextButton(onClick = onMarkRead, enabled = !busy) { Text("Mark read") }
                TextButton(onClick = onUnsubscribe, enabled = !busy) { Text("Unsubscribe") }
            }
        }
    }
}

@Composable
private fun AccountScreen(s: DeckState, vm: DeckViewModel, modifier: Modifier) {
    var input by remember { mutableStateOf("") }
    val context = LocalContext.current
    var confirmSignOut by remember { mutableStateOf(false) }
    var editProfile by remember { mutableStateOf(false) }
    var addOpen by remember { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<AccountSummary?>(null) }
    val account = s.account
    var previousAccountId by remember { mutableStateOf(account?.id) }
    LaunchedEffect(account?.id) {
        val current = account?.id
        if (current != previousAccountId) {
            addOpen = false
            previousAccountId = current
        }
    }
    if (editProfile && account != null) ProfileEditDialog(account, s.profileBusy, s.profileError,
        onDismiss = { editProfile = false },
        onSave = { name, bio, company, location, blog ->
            editProfile = false
            vm.saveProfile(name, bio, company, location, blog)
        })
    if (confirmSignOut) {
        val nextLogin = s.accounts.firstOrNull { !it.active }?.login
        val signOutText = "The locally saved token for @${account?.login.orEmpty()} will be deleted. It is not revoked on GitHub." +
            if (s.accounts.size > 1 && nextLogin != null) " You will be switched to @$nextLogin." else ""
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text(signOutText) },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; vm.signOut() }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } }
        )
    }
    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove @${target.login}?") },
            text = { Text("The locally saved token will be deleted. It is not revoked on GitHub.") },
            confirmButton = { TextButton(onClick = { removeTarget = null; vm.removeAccount(target.id) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removeTarget = null }) { Text("Cancel") } }
        )
    }
    LazyColumn(modifier.fillMaxHeight(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (account != null) {
            item {
                Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Avatar(account, 66)
                            Column(Modifier.weight(1f)) {
                                Text(account.name ?: account.login, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text("@${account.login}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            BadgeTag("Connected")
                        }
                        account.bio?.takeIf(String::isNotBlank)?.let { Text(it) }
                        val details = listOfNotNull(
                            account.company?.takeIf(String::isNotBlank)?.let { "Company: $it" },
                            account.location?.takeIf(String::isNotBlank)?.let { "Location: $it" },
                            account.blog?.takeIf(String::isNotBlank)?.let { "Blog: $it" },
                            account.twitterUsername?.takeIf(String::isNotBlank)?.let { "X: @$it" },
                        )
                        if (details.isNotEmpty()) Text(details.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        s.profileNotice?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) }
                        s.profileError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                            ProfileMetric(account.publicRepos, "Public repos")
                            ProfileMetric(account.followers, "Followers")
                            ProfileMetric(account.following, "Following")
                        }
                    }
                }
            }
            item { OutlinedButton(onClick = { editProfile = true }, enabled = !s.profileBusy && !s.switching && !s.authenticating,
                modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp))
                Text(if (s.profileBusy) "Saving…" else "Edit profile", Modifier.padding(start = 6.dp))
            } }
            item { OutlinedButton(onClick = { openExternal(context, "https://github.com/${account.login}") },
                modifier = Modifier.fillMaxWidth()) { Text("View GitHub profile") } }
            item { AccountsCard(s.accounts, s.authenticating, s.switching, s.authError, resumable = false,
                caption = "Tokens stay encrypted on this device. Switching replaces the active session and clears loaded content.",
                onSwitch = vm::switchAccount, onRemove = { removeTarget = it }, onAdd = { addOpen = !addOpen }) }
            if (addOpen) item {
                Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Add another account", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("Paste a personal access token for another GitHub account. It becomes the active account once it connects; your existing accounts stay saved.")
                        OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true,
                            label = { Text("Personal access token (not your password)") }, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(), enabled = !s.authenticating && !s.switching)
                        Button(onClick = { val candidate = input; input = ""; vm.signIn(candidate) },
                            modifier = Modifier.fillMaxWidth(), enabled = input.isNotBlank() && !s.authenticating && !s.switching) {
                            if (s.authenticating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("Connect")
                        }
                    }
                }
            }
            item { OutlinedButton(onClick = { confirmSignOut = true }, enabled = !s.authenticating && !s.switching,
                modifier = Modifier.fillMaxWidth()) { Text("Sign out") } }
        } else {
            if (s.accounts.isNotEmpty()) item {
                AccountsCard(s.accounts, s.authenticating, s.switching, s.authError, resumable = true,
                    caption = "Saved tokens stay on this device. Pick an account to reconnect, or remove one you no longer use.",
                    onSwitch = vm::switchAccount, onRemove = { removeTarget = it })
            }
            item {
                Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("Use a personal access token", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("GitHub does not accept account passwords for app sign-in. Paste a personal access token instead — public browsing works without an account.")
                        OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true,
                            label = { Text("Personal access token (not your password)") }, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(), enabled = !s.authenticating && !s.switching)
                        Button(onClick = { val candidate = input; input = ""; vm.signIn(candidate) },
                            modifier = Modifier.fillMaxWidth(), enabled = input.isNotBlank() && !s.authenticating && !s.switching) {
                            if (s.authenticating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("Connect")
                        }
                        TextButton(onClick = { openExternal(context, "https://github.com/settings/tokens") }) {
                            Text("Manage tokens on GitHub")
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.padding(start = 6.dp).size(16.dp))
                        }
                        if (s.accounts.isEmpty()) s.authError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        item {
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Column {
                        Text("Private by design", fontWeight = FontWeight.Bold)
                        Text("Tokens stay encrypted on your device; only ciphertext is stored. RepoDeck communicates directly with GitHub; no third-party backend or analytics.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item { Text("RepoDeck · ${BuildConfig.VERSION_NAME} developer preview\nIndependent open-source client, not affiliated with GitHub.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun AccountLetter(login: String) {
    Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center) {
        Text(login.take(1).uppercase(Locale.ROOT),
            color = MaterialTheme.colorScheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
    }
}

/** Saved-account list shared by the signed-in and signed-out states. `resumable` allows reconnecting to any row. */
@Composable
private fun AccountsCard(
    accounts: List<AccountSummary>,
    authenticating: Boolean,
    switching: Boolean,
    authError: String?,
    resumable: Boolean,
    caption: String,
    onSwitch: (Long) -> Unit,
    onRemove: (AccountSummary) -> Unit,
    onAdd: (() -> Unit)? = null,
) {
    val busy = authenticating || switching
    Card(shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Accounts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            accounts.forEach { summary ->
                if (summary.active && !resumable) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AccountLetter(summary.login)
                        Text(summary.login, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BadgeTag("Active")
                    }
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled = !busy) { onSwitch(summary.id) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AccountLetter(summary.login)
                            Text(summary.login, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { onRemove(summary) }, enabled = !busy) {
                            Icon(Icons.Outlined.Close, contentDescription = "Remove @${summary.login}")
                        }
                    }
                }
            }
            if (switching) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(if (resumable) "Connecting account…" else "Switching account…")
            }
            authError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (onAdd != null) OutlinedButton(onClick = onAdd, enabled = !switching, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, null, Modifier.size(16.dp))
                Text("Add account", Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun ProfileMetric(n: Int, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(compact(n), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyPanel(title: String, message: String, icon: ImageVector,
    action: String? = null, onAction: (() -> Unit)? = null) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium)
            if (action != null && onAction != null) Button(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun LoadingPanel() {
    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 3.dp)
        Text("Loading from GitHub…", modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun ErrorPanel(message: String, retry: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(message, color = MaterialTheme.colorScheme.onErrorContainer)
            TextButton(onClick = retry) { Text("Retry") }
        }
    }
}

@Composable
private fun MoreButton(loading: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
        if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else Text("Load more")
    }
}

@Composable
private fun DetailScreen(d: DetailState, account: User?, vm: DeckViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val signedIn = account != null
    var readmeEdit by remember(d.repo.id) { mutableStateOf(false) }
    var fileEdit by remember(d.repo.id) { mutableStateOf(false) }
    val (linkBase, imageBase) = LinkPolicy.repositoryDocBases(d.repo.fullName, d.displayRef, null)
    val (readmeLinkBase, readmeImageBase) = LinkPolicy.repositoryDocBases(d.repo.fullName, d.displayRef, d.readmePath)
    val (editLinkBase, editImageBase) = LinkPolicy.repositoryDocBases(d.repo.fullName, d.displayRef, d.file?.path)
    val openLink: (String) -> Unit = { url ->
        if (!vm.openInternalLink(url)) openExternal(context, url)
    }
    // Only user-initiated pulls show the indicator; tab switches and pagination also set loading.
    var tabRefreshing by remember(d.repo.id) { mutableStateOf(false) }
    LaunchedEffect(d.loading) { if (!d.loading) tabRefreshing = false }

    if (d.selectedWork != null || d.selectedRelease != null) {
        val work = d.selectedWork
        val release = d.selectedRelease
        var workEdit by remember(work?.number) { mutableStateOf(false) }
        var commentEdit by remember(work?.number) { mutableStateOf<WorkComment?>(null) }
        var commentText by remember(work?.number) { mutableStateOf("") }
        var replyTarget by remember(d.repo.id, work?.number) { mutableStateOf<Long?>(null) }
        var replyText by remember(d.repo.id, work?.number) { mutableStateOf("") }
        var reviewOpen by remember(d.repo.id, work?.number) { mutableStateOf(false) }
        var reviewEvent by remember(d.repo.id, work?.number) { mutableStateOf("COMMENT") }
        var reviewBody by remember(d.repo.id, work?.number) { mutableStateOf("") }
        var reviewSeqAtOpen by remember(d.repo.id, work?.number) { mutableStateOf(0L) }
        var expandedFiles by remember(d.repo.id, work?.number) { mutableStateOf(emptySet<String>()) }
        LaunchedEffect(d.replyPostedSeq) {
            if (d.replyPostedSeq > 0L && replyTarget == d.replyPostedCommentId) {
                replyTarget = null
                replyText = ""
            }
        }
        LaunchedEffect(d.reviewPostedSeq) {
            if (reviewOpen && d.reviewPostedSeq > reviewSeqAtOpen) {
                reviewOpen = false
                reviewEvent = "COMMENT"
                reviewBody = ""
            }
        }
        if (work != null && workEdit) WorkEditDialog(work, d.writeBusy,
            onDismiss = { workEdit = false },
            onSave = { title, body -> workEdit = false; vm.editWork(work.number, work.pullRequest != null, title, body) })
        commentEdit?.let { target ->
            if (work != null) TextBodyDialog("Edit comment", target.body.orEmpty(), d.writeBusy,
                onDismiss = { commentEdit = null },
                onSave = { body -> commentEdit = null; vm.editComment(work.number, target.id, body) })
        }
        if (reviewOpen && work != null) ReviewDialog(
            busy = d.writeBusy,
            action = reviewEvent,
            onActionChange = { reviewEvent = it },
            body = reviewBody,
            onBodyChange = { reviewBody = it },
            error = d.writeError,
            onDismiss = { reviewOpen = false },
            onSubmit = { vm.submitReview(work.number, reviewEvent, reviewBody) },
        )
        val workListState = rememberLazyListState()
        val bodyState = rememberMarkdownCardState(
            source = work?.body ?: release?.body ?: "No description provided.",
            linkBase = linkBase,
            imageBase = imageBase,
            onLinkClick = openLink,
            listState = workListState,
            segmentGap = WorkItemGap,
        )
        val isPull = work != null && (work.pullRequest != null || d.tab == DetailTab.Pulls)
        PullToRefreshBox(
            isRefreshing = d.selectionRefreshing,
            onRefresh = { vm.refreshSelected() },
            modifier = modifier.fillMaxHeight(),
        ) {
        LazyColumn(Modifier.fillMaxSize(), state = workListState, contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(WorkItemGap)) {
            item {
                ScreenHeading(work?.title ?: release?.name ?: release?.tagName.orEmpty(),
                    work?.let { "#${it.number} · ${it.state} · ${it.user?.login.orEmpty()}" }
                        ?: release?.tagName.orEmpty())
            }
            if (isPull) {
                val pullInfo = d.pullInfo
                when {
                    pullInfo != null -> item { PullMetaCard(pullInfo, d.pullContextLoading) }
                    d.pullContextLoading -> item { PullContextLoadingCard() }
                }
                d.pullContextError?.let { error ->
                    item { Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
                item {
                    PullSectionBar(d.pullSection, d.pullInfo?.changedFiles ?: d.pullFiles.size, vm::selectPullSection)
                }
            }
            item { OutlinedButton(onClick = { openExternal(context, work?.htmlUrl ?: release?.htmlUrl) },
                modifier = Modifier.fillMaxWidth()) { Text("Open on GitHub") } }
            d.writeNotice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) } }
            d.writeError?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
            if (isPull && d.pullSection == PullSection.Files) {
                d.pullFilesError?.let { error ->
                    item { Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
                if (d.pullFilesLoading && d.pullFiles.isEmpty()) item { PullFilesLoadingCard() }
                items(d.pullFiles, key = { "file-${it.filename}" }) { file ->
                    val expanded = file.filename in expandedFiles
                    PullFileCard(
                        file = file,
                        expanded = expanded,
                        onToggle = {
                            expandedFiles = if (expanded) expandedFiles - file.filename
                            else expandedFiles + file.filename
                        },
                        onOpenExternal = {
                            val url = file.blobUrl?.takeIf { it.isNotBlank() }
                                ?: "${d.repo.htmlUrl.trimEnd('/')}/pull/${work?.number ?: 0}/files"
                            openExternal(context, url)
                        },
                    )
                }
                if (!d.pullFilesLoading && !d.pullContextLoading && d.pullFiles.isEmpty() && d.pullFilesError == null) item {
                    Text("No file changes.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (d.pullFilesNext) item { MoreButton(d.pullFilesLoading) { vm.loadPullFiles(append = true) } }
            } else {
            markdownCard(bodyState, segmentGap = WorkItemGap)
            if (work != null) item {
                ReactionBar(summary = work.reactions, mine = d.workReactionsMine,
                    canReact = signedIn, enabled = signedIn && !d.writeBusy,
                    onToggle = { vm.toggleReaction(work.number, null, it) })
            }
            if (work != null) {
                if (isPull) {
                    if (signedIn) item {
                        OutlinedButton(onClick = {
                            reviewSeqAtOpen = d.reviewPostedSeq
                            reviewOpen = true
                        }, enabled = !d.writeBusy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Review")
                        }
                    }
                    if (d.pullReviews.isNotEmpty()) {
                        item { Text("Reviews", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                        items(d.pullReviews, key = { "review-${it.id}" }) { review ->
                            ReviewCard(review, linkBase, imageBase, openLink)
                        }
                        if (d.reviewsNext) item {
                            MoreButton(d.reviewsLoading) { vm.loadReviews(append = true) }
                        }
                    }
                    if (d.reviewComments.isNotEmpty()) {
                        item { Text("Review comments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                        items(d.reviewComments, key = { "review-comment-${it.id}" }) { comment ->
                            ReviewCommentCard(comment, d.writeBusy,
                                onQuote = if (signedIn) ({
                                    commentText = quoteComment(comment.body.orEmpty(), commentText)
                                }) else null,
                                onReply = if (signedIn) ({
                                    if (replyTarget == comment.id) {
                                        replyTarget = null
                                        replyText = ""
                                    } else {
                                        replyTarget = comment.id
                                        replyText = ""
                                    }
                                }) else null,
                                replyExpanded = replyTarget == comment.id,
                                replyText = replyText,
                                onReplyTextChange = { if (replyTarget == comment.id) replyText = it },
                                onSubmitReply = {
                                    vm.replyToReviewComment(work.number, comment.id, replyText)
                                },
                                onCancelReply = {
                                    replyTarget = null
                                    replyText = ""
                                },
                                reactionsMine = d.reviewCommentReactionsMine[comment.id].orEmpty(),
                                canReact = signedIn,
                                reactionEnabled = signedIn && !d.writeBusy,
                                onReaction = { vm.toggleReviewCommentReaction(comment.id, it) },
                                linkBase = linkBase, imageBase = imageBase, onLinkClick = openLink)
                        }
                    }
                    if (d.reviewCommentsNext) item {
                        MoreButton(d.reviewCommentsLoading) { vm.loadReviewComments(append = true) }
                    }
                    val timelineLines = d.timeline.mapNotNull { timelineSummary(it) }
                    if (timelineLines.isNotEmpty()) {
                        item { Text("Timeline", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                        items(timelineLines) { line ->
                            Text("• $line", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (signedIn) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { workEdit = true }, enabled = !d.writeBusy, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp))
                                Text("Edit", Modifier.padding(start = 6.dp))
                            }
                            OutlinedButton(onClick = {
                                vm.setWorkState(work.number, work.pullRequest != null, if (work.state == "open") "closed" else "open")
                            }, enabled = !d.writeBusy, modifier = Modifier.weight(1f)) {
                                Text(if (work.state == "open") "Close" else "Reopen")
                            }
                        }
                    }
                }
                item { Text("Comments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                if (d.commentsLoading && d.comments.isEmpty()) item { LoadingPanel() }
                items(d.comments, key = { it.id }) { c ->
                    CommentCard(c, mine = account != null && c.user?.login != null && c.user?.login == account.login,
                        busy = d.writeBusy, onEdit = { commentEdit = c }, onDelete = { vm.deleteComment(work.number, c.id) },
                        onQuote = if (signedIn) ({
                            commentText = quoteComment(c.body.orEmpty(), commentText)
                        }) else null,
                        reactions = c.reactions,
                        reactionsMine = d.commentReactionsMine[c.id].orEmpty(),
                        canReact = signedIn,
                        reactionEnabled = signedIn && !d.writeBusy,
                        onReaction = { vm.toggleReaction(work.number, c.id, it) },
                        linkBase = linkBase, imageBase = imageBase, onLinkClick = openLink)
                }
                if (!d.commentsLoading && d.comments.isEmpty()) item {
                    Text("No comments yet.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (d.commentsNext) item { MoreButton(d.commentsLoading) { vm.loadComments(work.number, append = true) } }
                if (signedIn) item {
                    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(value = commentText, onValueChange = { commentText = it },
                                label = { Text("Write a comment") }, minLines = 3, enabled = !d.writeBusy,
                                modifier = Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Button(enabled = commentText.isNotBlank() && !d.writeBusy, onClick = {
                                    val body = commentText
                                    commentText = ""
                                    vm.postComment(work.number, body)
                                }) {
                                    if (d.writeBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Text("Comment")
                                }
                            }
                        }
                    }
                } else item {
                    Text("Sign in to comment or edit this item.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            }
        }
        }
        return
    }

    if (readmeEdit && d.readme != null) FileEditorScreen(
        title = "Edit README",
        path = d.readmePath ?: "README.md",
        initial = d.readme.orEmpty(),
        mono = false,
        busy = d.writeBusy,
        placeholderMessage = "Update ${d.readmePath ?: "README.md"}",
        branchHint = "Commits directly to GitHub on ${d.displayRef}.",
        linkBase = readmeLinkBase,
        imageBase = readmeImageBase,
        onLinkClick = openLink,
        onDismiss = { readmeEdit = false },
        onSave = { content, message -> readmeEdit = false; vm.saveReadme(content, message) })
    if (fileEdit && d.fileText != null) FileEditorScreen(
        title = "Edit ${d.file?.name ?: "file"}",
        path = d.file?.path,
        initial = d.fileText.orEmpty(),
        mono = true,
        busy = d.writeBusy,
        placeholderMessage = "Update ${d.file?.path.orEmpty()}",
        branchHint = "Commits directly to GitHub on ${d.displayRef}.",
        linkBase = editLinkBase,
        imageBase = editImageBase,
        onLinkClick = openLink,
        onDismiss = { fileEdit = false },
        onSave = { content, message -> fileEdit = false; vm.saveFile(content, message) })
    if (d.refsOpen) RefPickerDialog(d, vm)

    val tabs = DetailTab.entries
    val pagerState = key(d.repo.fullName) {
        rememberPagerState(initialPage = d.tab.ordinal, pageCount = { tabs.size })
    }
    val pagerScope = rememberCoroutineScope()
    val currentTab by rememberUpdatedState(d.tab)
    LaunchedEffect(pagerState, d.tab) {
        if (pagerState.currentPage != d.tab.ordinal || pagerState.currentPageOffsetFraction != 0f) {
            pagerState.animateScrollToPage(d.tab.ordinal)
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }.collect { (page, scrolling) ->
            if (!scrolling && tabs[page] != currentTab) {
                vm.selectDetailTab(tabs[page])
                val accepted = withTimeoutOrNull(300L) {
                    snapshotFlow { currentTab }.first { it == tabs[page] }
                } != null
                if (!accepted) pagerScope.launch { pagerState.animateScrollToPage(currentTab.ordinal) }
            }
        }
    }
    Column(modifier.fillMaxHeight()) {
        ScrollableTabRow(selectedTabIndex = d.tab.ordinal,
            containerColor = MaterialTheme.colorScheme.background, edgePadding = 12.dp) {
            DetailTab.entries.forEach { tab -> Tab(selected = d.tab == tab, onClick = { vm.selectDetailTab(tab) },
                text = { Text(if (tab == DetailTab.Pulls) "PRs" else tab.name) }) }
        }
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val tab = tabs[page]
            val listState = rememberLazyListState()
            val fileNameLower = d.file?.name.orEmpty().lowercase(Locale.ROOT)
            val codeIsMarkdown = fileNameLower.endsWith(".md") || fileNameLower.endsWith(".markdown")
            val (fileLinkBase, fileImageBase) =
                if (tab == DetailTab.Code && codeIsMarkdown) {
                    LinkPolicy.repositoryDocBases(d.repo.fullName, d.displayRef, d.file?.path)
                } else {
                    null to null
                }
            val docSource = when (tab) {
                DetailTab.Overview -> d.readme ?: "No README is available for this repository."
                DetailTab.Code -> if (codeIsMarkdown) d.fileText.orEmpty() else ""
                else -> ""
            }
            val docState = rememberMarkdownCardState(
                source = docSource,
                linkBase = when (tab) {
                    DetailTab.Overview -> readmeLinkBase
                    DetailTab.Code -> fileLinkBase
                    else -> null
                },
                imageBase = when (tab) {
                    DetailTab.Overview -> readmeImageBase
                    DetailTab.Code -> fileImageBase
                    else -> null
                },
                onLinkClick = openLink,
                listState = listState,
                segmentGap = DetailItemGap,
            )
            PullToRefreshBox(
                isRefreshing = tabRefreshing && d.loading,
                onRefresh = {
                    if (!d.loading) {
                        tabRefreshing = true
                        vm.refreshDetail()
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) {
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(18.dp, 12.dp, 18.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(DetailItemGap)) {
            if (d.error != null) item { ErrorPanel(d.error, vm::refreshDetail) }
            d.writeNotice?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) } }
            d.writeError?.let { item { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
            when (tab) {
                DetailTab.Overview -> {
                    item { RepositoryOverview(d, signedIn, vm) }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("README", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = { vm.openRefPicker() }) {
                                Icon(Icons.AutoMirrored.Outlined.CallSplit, contentDescription = "Branch or tag",
                                    modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                Text(d.displayRef, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 4.dp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (d.ref != null && d.refKind == RefKind.Tag) {
                                    Box(Modifier.padding(start = 4.dp)) { BadgeTag("tag") }
                                }
                                Icon(Icons.Outlined.ExpandMore, contentDescription = "Choose branch or tag",
                                    modifier = Modifier.size(18.dp))
                            }
                            if (signedIn && d.readme != null && d.readmeSha != null && !d.editingDisabled) {
                                TextButton(onClick = { readmeEdit = true }, enabled = !d.writeBusy) {
                                    Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp))
                                    Text("Edit", Modifier.padding(start = 4.dp))
                                }
                            }
                        }
                    }
                    if (d.editingDisabled && signedIn && d.readme != null && d.readmeSha != null) item {
                        Text("Editing is disabled while viewing a tag.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (d.loading && !d.readmeLoaded) item { LoadingPanel() }
                    else if (d.readmeError != null) item { ErrorPanel(d.readmeError, vm::refreshDetail) }
                    else markdownCard(docState, segmentGap = DetailItemGap)
                }
                DetailTab.Code -> {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.openRefPicker() }) {
                                Icon(Icons.AutoMirrored.Outlined.CallSplit, contentDescription = "Branch or tag",
                                    tint = MaterialTheme.colorScheme.primary)
                                Text(d.displayRef, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(start = 6.dp))
                                if (d.refKind == RefKind.Tag) {
                                    Box(Modifier.padding(start = 6.dp)) { BadgeTag("tag") }
                                }
                                Icon(Icons.Outlined.ExpandMore, contentDescription = "Choose branch or tag")
                            }
                            if (d.path.isNotEmpty() || d.file != null) TextButton(onClick = { vm.back() }) { Text("Up") }
                        }
                        Text(d.file?.path ?: d.path.ifBlank { "/" }, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp))
                    }
                    if (d.file != null) {
                        if (d.loading) item { LoadingPanel() }
                        else if (d.fileText != null) {
                            if (codeIsMarkdown) {
                                markdownCard(docState, segmentGap = DetailItemGap)
                            } else {
                                item { CodeFileCard(d.fileText!!, CodeHighlighter.languageForFileName(d.file?.name)) }
                            }
                        }
                        else if (d.error == null) item { EmptyPanel("No text", "Open the file on GitHub.", Icons.Outlined.Code) }
                        if (d.fileText != null && d.file?.sha != null && signedIn && !d.editingDisabled) item {
                            OutlinedButton(onClick = { fileEdit = true }, enabled = !d.writeBusy,
                                modifier = Modifier.fillMaxWidth()) { Text("Edit file") }
                        }
                        if (d.editingDisabled && d.fileText != null && d.file?.sha != null && signedIn) item {
                            Text("Editing is disabled while viewing a tag.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        item {
                            OutlinedButton(onClick = { openExternal(context, d.file.htmlUrl) },
                                modifier = Modifier.fillMaxWidth()) { Text("Open file on GitHub") }
                        }
                    } else {
                        if (d.loading) item { LoadingPanel() }
                        items(d.entries, key = { it.path }) { entry -> ContentRow(entry) {
                            if (entry.type == "dir" || entry.type == "file" && entry.size <= GitHubApi.MAX_TEXT_BYTES)
                                vm.openEntry(entry)
                            else openExternal(context, entry.htmlUrl)
                        } }
                        if (!d.loading && d.error == null && d.entries.isEmpty()) item {
                            EmptyPanel("Empty folder", "No files in this directory.", Icons.Outlined.FolderOpen)
                        }
                    }
                }
                DetailTab.Issues, DetailTab.Pulls -> {
                    if (tab != d.tab) item { LoadingPanel() } else {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("open", "closed", "all").forEach { filter ->
                                FilterChip(selected = d.itemState == filter, onClick = { vm.selectWorkState(filter) },
                                    label = { Text(filter.replaceFirstChar { it.uppercaseChar() }) })
                            }
                        }
                    }
                    if (d.loading && d.work.isEmpty()) item { LoadingPanel() }
                    items(d.work, key = { it.id }) { value -> WorkCard(value, tab == DetailTab.Pulls) { vm.showWork(value) } }
                    if (!d.loading && d.error == null && d.work.isEmpty()) item { EmptyPanel("Nothing here",
                        "GitHub returned no matching items on this page.", Icons.Outlined.CheckCircle) }
                    if (d.hasNext) item { MoreButton(d.loading, vm::loadMoreDetail) }
                    }
                }
                DetailTab.Releases -> {
                    if (tab != d.tab) item { LoadingPanel() } else {
                    if (d.loading && d.releases.isEmpty()) item { LoadingPanel() }
                    items(d.releases, key = { it.id }) { r ->
                        Card(onClick = { vm.showRelease(r) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Icon(Icons.Outlined.NewReleases, null, tint = MaterialTheme.colorScheme.primary)
                                    Text(r.name ?: r.tagName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    if (r.prerelease) BadgeTag("Pre-release")
                                }
                                Text("${r.tagName} · ${r.publishedAt?.take(10).orEmpty()}", style = MaterialTheme.typography.labelMedium)
                                r.body?.takeIf(String::isNotBlank)?.let { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                    if (!d.loading && d.error == null && d.releases.isEmpty()) item {
                        EmptyPanel("No releases", "Published releases will appear here.", Icons.Outlined.NewReleases)
                    }
                    if (d.hasNext) item { MoreButton(d.loading, vm::loadMoreDetail) }
                    }
                }
            }
            }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReactionBar(
    summary: ReactionSummary?,
    mine: Set<String>,
    canReact: Boolean,
    enabled: Boolean,
    onToggle: (String) -> Unit,
) {
    val visible = visibleReactions(summary)
    if (visible.isEmpty() && !canReact) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        visible.forEach { (content, count) ->
            val selected = content in mine
            val clickable = canReact && enabled
            val shape = MaterialTheme.shapes.large
            val chipColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant
            val foreground = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
            val description = "${reactionName(content)} reaction, $count"
            val state = if (selected) "selected" else "not selected"
            Box(
                modifier = Modifier
                    .sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                    .clip(shape)
                    .background(chipColor)
                    .border(1.dp, if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant, shape)
                    .then(if (clickable) Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = if (selected) "Remove reaction" else "Add reaction",
                        onClick = { onToggle(content) },
                    ) else Modifier)
                    .semantics {
                        contentDescription = description
                        stateDescription = state
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("${reactionEmoji(content)} $count",
                    style = MaterialTheme.typography.labelLarge, color = foreground)
            }
        }
        if (canReact) {
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menuOpen = true }, enabled = enabled) {
                    Icon(Icons.Outlined.AddReaction, contentDescription = "Add reaction")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    REACTION_CONTENTS.forEach { content ->
                        DropdownMenuItem(
                            text = { Text("${reactionEmoji(content)} ${reactionName(content)}") },
                            onClick = {
                                menuOpen = false
                                onToggle(content)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentCard(
    c: WorkComment,
    mine: Boolean,
    busy: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onQuote: (() -> Unit)? = null,
    reactions: ReactionSummary? = null,
    reactionsMine: Set<String> = emptySet(),
    canReact: Boolean = false,
    reactionEnabled: Boolean = false,
    onReaction: (String) -> Unit = {},
    linkBase: String? = null,
    imageBase: String? = null,
    onLinkClick: ((String) -> Unit)? = null,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete comment?") },
        text = { Text("This permanently deletes the comment on GitHub and cannot be undone.") },
        confirmButton = {
            TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Avatar(c.user, 28)
                Text(c.user?.login ?: "ghost", fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                if (mine) BadgeTag("You")
                Text(c.createdAt?.take(10).orEmpty(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!c.body.isNullOrBlank()) MarkdownCard(source = c.body!!, compact = true,
                linkBase = linkBase, imageBase = imageBase, onLinkClick = onLinkClick)
            ReactionBar(summary = reactions, mine = reactionsMine, canReact = canReact,
                enabled = reactionEnabled, onToggle = onReaction)
            if (onQuote != null || mine) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onQuote != null) TextButton(onClick = onQuote) { Text("Quote") }
                if (mine) {
                    TextButton(onClick = onEdit, enabled = !busy) { Text("Edit") }
                    TextButton(onClick = { confirmDelete = true }, enabled = !busy) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun PullMetaCard(info: PullRequestInfo, loading: Boolean) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.AutoMirrored.Outlined.CallSplit, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text("${info.head.ref.ifBlank { "?" }} → ${info.base.ref.ifBlank { "?" }}",
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                BadgeTag(pullRequestStatusLabel(info))
            }
            Text("+${info.additions} −${info.deletions} · ${info.changedFiles} files",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PullContextLoadingCard() {
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text("Loading pull request details…", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReviewCard(
    r: PullReview,
    linkBase: String?,
    imageBase: String?,
    onLinkClick: ((String) -> Unit)?,
) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Avatar(r.user, 28)
                Text(r.user?.login ?: "ghost", fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                BadgeTag(reviewStateLabel(r.state))
                Text(r.submittedAt?.take(10).orEmpty(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!r.body.isNullOrBlank()) MarkdownCard(source = r.body!!, compact = true,
                linkBase = linkBase, imageBase = imageBase, onLinkClick = onLinkClick)
        }
    }
}

@Composable
private fun ReviewCommentCard(
    c: PullReviewComment,
    busy: Boolean,
    onQuote: (() -> Unit)?,
    onReply: (() -> Unit)? = null,
    replyExpanded: Boolean = false,
    replyText: String = "",
    onReplyTextChange: (String) -> Unit = {},
    onSubmitReply: () -> Unit = {},
    onCancelReply: () -> Unit = {},
    reactionsMine: Set<String> = emptySet(),
    canReact: Boolean = false,
    reactionEnabled: Boolean = false,
    onReaction: (String) -> Unit = {},
    linkBase: String?,
    imageBase: String?,
    onLinkClick: ((String) -> Unit)?,
) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Avatar(c.user, 28)
                Text(c.user?.login ?: "ghost", fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                if (c.inReplyToId != null) {
                    Text("Reply", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(c.createdAt?.take(10).orEmpty(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            c.path?.takeIf { it.isNotBlank() }?.let { path ->
                Text(path, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            c.diffHunk?.takeIf { it.isNotBlank() }?.let { hunk -> DiffHunkBlock(hunk) }
            if (!c.body.isNullOrBlank()) MarkdownCard(source = c.body!!, compact = true,
                linkBase = linkBase, imageBase = imageBase, onLinkClick = onLinkClick)
            ReactionBar(summary = c.reactions, mine = reactionsMine, canReact = canReact,
                enabled = reactionEnabled, onToggle = onReaction)
            if (onQuote != null || onReply != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onQuote != null) TextButton(onClick = onQuote, enabled = !busy,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) { Text("Quote") }
                if (onReply != null) TextButton(onClick = onReply, enabled = !busy,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) { Text("Reply") }
            }
            if (replyExpanded && onReply != null) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = replyText, onValueChange = onReplyTextChange,
                        label = { Text("Write a reply") }, minLines = 2, enabled = !busy,
                        modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        TextButton(onClick = onCancelReply, enabled = !busy,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) { Text("Cancel") }
                        Button(onClick = onSubmitReply, enabled = replyText.isNotBlank() && !busy,
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) { Text("Reply") }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiffHunkBlock(hunk: String) {
    val lines = hunk.trimEnd('\n').lines()
    val shown = if (lines.size > 6) listOf("…") + lines.takeLast(6) else lines
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(10.dp)) {
            Text(shown.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                softWrap = false)
        }
    }
}

@Composable
private fun WorkEditDialog(work: WorkItem, busy: Boolean, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var title by remember { mutableStateOf(work.title) }
    var body by remember { mutableStateOf(work.body.orEmpty()) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Edit #${work.number}") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Description") },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(title.trim(), body) }, enabled = title.isNotBlank() && !busy) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
private fun ReviewDialog(
    busy: Boolean,
    action: String,
    onActionChange: (String) -> Unit,
    body: String,
    onBodyChange: (String) -> Unit,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    val requiresBody = action != "APPROVE"
    val tooLong = body.length > 65536
    val options = listOf(
        "APPROVE" to "Approve",
        "REQUEST_CHANGES" to "Request changes",
        "COMMENT" to "Comment",
    )
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Submit review") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                options.forEach { (value, label) ->
                    val selected = action == value
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clip(MaterialTheme.shapes.small)
                            .selectable(selected = selected, enabled = !busy, role = Role.RadioButton) {
                                onActionChange(value)
                            }
                            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = null, enabled = !busy)
                        Text(label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (requiresBody) {
                    Text("A review body is required.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = body,
                    onValueChange = onBodyChange,
                    label = { Text("Review body") },
                    enabled = !busy,
                    isError = tooLong,
                    textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                )
                if (tooLong) {
                    Text("Review body is too long (maximum 65,536 characters).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
                if (!busy && error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSubmit,
                enabled = !busy && !tooLong && (!requiresBody || body.isNotBlank())) {
                Text("Submit")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
private fun TextBodyDialog(title: String, initial: String, busy: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Comment") },
                enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp))
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotBlank() && !busy) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
private fun RefPickerDialog(d: DetailState, vm: DeckViewModel) {
    AlertDialog(
        onDismissRequest = { vm.closeRefPicker() },
        title = { Text("Branch or tag") },
        confirmButton = { TextButton(onClick = { vm.closeRefPicker() }) { Text("Close") } },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                if (d.refsError != null) {
                    Text(d.refsError, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.loadRefs(append = false) }) { Text("Retry") }
                }
                if (d.refsLoading && d.branches.isEmpty() && d.tags.isEmpty()) {
                    LoadingPanel()
                } else {
                    LazyColumn {
                        item {
                            Text("Branches", style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp))
                        }
                        items(d.branches, key = { "b:" + it.name }) { branch ->
                            RefRow(name = branch.name, kind = RefKind.Branch,
                                selected = d.displayRef == branch.name && d.refKind == RefKind.Branch,
                                default = branch.name == d.repo.defaultBranch,
                                onClick = { vm.selectRef(branch.name, RefKind.Branch) })
                        }
                        item {
                            Text("Tags", style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp))
                        }
                        if (d.tags.isEmpty()) item {
                            Text("No tags", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(d.tags, key = { "t:" + it.name }) { tag ->
                            RefRow(name = tag.name, kind = RefKind.Tag,
                                selected = d.ref == tag.name && d.refKind == RefKind.Tag,
                                default = false,
                                onClick = { vm.selectRef(tag.name, RefKind.Tag) })
                        }
                        if (d.branchesNext || d.tagsNext) item {
                            TextButton(onClick = { vm.loadRefs(append = true) }, enabled = !d.refsLoading) {
                                Text(if (d.refsLoading) "Loading…" else "Load more")
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun RefRow(name: String, kind: RefKind, selected: Boolean, default: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.small,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(if (kind == RefKind.Branch) Icons.AutoMirrored.Outlined.CallSplit else Icons.Outlined.Sell,
                contentDescription = if (kind == RefKind.Branch) "Branch" else "Tag",
                tint = MaterialTheme.colorScheme.primary)
            Text(name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (default) BadgeTag("default")
            if (selected) Icon(Icons.Outlined.Check, contentDescription = "Selected")
        }
    }
}

@Composable
private fun RepositoryOverview(d: DetailState, signedIn: Boolean, vm: DeckViewModel) {
    val r = d.repo
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(21.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(r.owner, 56)
                Column(Modifier.weight(1f)) {
                    Text(r.owner.login, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(r.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                BadgeTag(if (r.isPrivate) "Private" else "Public")
            }
            r.description?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            r.language?.let { Language(it) }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                ProfileMetric(r.stars, "Stars")
                ProfileMetric(r.forks, "Forks")
                ProfileMetric(r.openIssues, "Open items")
            }
            if (signedIn) {
                OutlinedButton(onClick = vm::toggleStar,
                    enabled = d.starred != null && !d.starBusy, modifier = Modifier.fillMaxWidth()) {
                    if (d.starBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else {
                        Icon(if (d.starred == true) Icons.Filled.Star else Icons.Outlined.StarBorder, null,
                            modifier = Modifier.size(18.dp))
                        Text(when(d.starred) { true -> "Starred"; false -> "Star repository"; null -> "Star status unavailable" },
                            modifier = Modifier.padding(start = 6.dp))
                    }
                }
            } else OutlinedButton(onClick = { vm.go(Destination.Account) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.StarBorder, null); Text("Sign in to star", modifier = Modifier.padding(start = 8.dp))
            }
            if (r.topics.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    r.topics.take(12).forEach { BadgeTag(it) }
                }
            }
        }
    }
}

@Composable
private fun ContentRow(entry: ContentEntry, onClick: () -> Unit) {
    Surface(onClick = onClick, color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.small) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(13.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (entry.type == "dir") Icons.Outlined.FolderOpen else Icons.AutoMirrored.Outlined.InsertDriveFile,
                contentDescription = entry.type, tint = MaterialTheme.colorScheme.primary)
            Text(entry.name, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.type == "file") Text(sizeLabel(entry.size), style = MaterialTheme.typography.labelSmall)
            Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun sizeLabel(bytes: Long): String =
    if (bytes >= 1024) String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0) else "$bytes B"

@Composable
private fun WorkCard(item: WorkItem, pull: Boolean, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top) {
            Icon(if (pull) Icons.AutoMirrored.Outlined.CallSplit else Icons.Outlined.RadioButtonChecked,
                contentDescription = if (pull) "Pull request" else "Issue",
                tint = if (item.state == "open") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("#${item.number} · ${item.user?.login.orEmpty()} · ${item.updatedAt?.take(10).orEmpty()}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BadgeTag(item.state.replaceFirstChar { it.uppercaseChar() })
                    if (item.draft) BadgeTag("Draft")
                }
            }
        }
    }
}

@Composable
private fun ProfileEditDialog(
    account: User,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (name: String, bio: String, company: String, location: String, blog: String) -> Unit,
) {
    var name by remember { mutableStateOf(account.name.orEmpty()) }
    var bio by remember { mutableStateOf(account.bio.orEmpty()) }
    var company by remember { mutableStateOf(account.company.orEmpty()) }
    var location by remember { mutableStateOf(account.location.orEmpty()) }
    var blog by remember { mutableStateOf(account.blog.orEmpty()) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Edit GitHub profile") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = bio, onValueChange = { bio = it }, label = { Text("Bio") },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp))
                OutlinedTextField(value = company, onValueChange = { company = it }, label = { Text("Company") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("Location") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = blog, onValueChange = { blog = it }, label = { Text("Website") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Text("Requires a classic token with the user scope.", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, bio, company, location, blog) }, enabled = !busy) {
                Text(if (busy) "Saving…" else "Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}
