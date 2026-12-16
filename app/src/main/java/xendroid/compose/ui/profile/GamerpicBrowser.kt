package xendroid.compose.ui.profile

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import xendroid.compose.R
import xendroid.compose.data.GamerpicArchive
import xendroid.compose.ui.design.NoteTone
import xendroid.compose.ui.design.Xd
import xendroid.compose.ui.design.XdButton
import xendroid.compose.ui.design.XdButtonKind
import xendroid.compose.ui.design.XdButtonSize
import xendroid.compose.ui.design.XdIcons
import xendroid.compose.ui.design.XdNote
import xendroid.compose.ui.design.XdSearchField
import xendroid.compose.ui.design.XdSegmented
import xendroid.compose.ui.design.XdSheet
import xendroid.compose.ui.design.XdText
import xendroid.compose.ui.design.focusRing
import xendroid.compose.ui.design.xdRound
import java.io.File

/** How tall the pictures and the games are inside the sheet (the sheet itself scrolls around them). */
private val BrowseHeight = 320.dp

/**
 * Choose a profile's picture from the gamerpic archive (see [GamerpicArchive]): the most popular, or by game with a
 * search. A tap (or A) on a picture fetches it and hands it over as a file for [onPicked], to be used as if the player
 * had picked it from their own pictures (the profile cuts it to its tiles as usual). B goes from a game's pictures back
 * to the games, and from there closes the sheet.
 */
@Composable
fun GamerpicBrowserSheet(onDismiss: () -> Unit, onPicked: (Uri) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Xd.colors
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    // The key of the picture being fetched, and whether the last one could not be.
    var fetching by remember { mutableStateOf<String?>(null) }
    var fetchFailed by remember { mutableStateOf(false) }

    var popular by remember { mutableStateOf<List<GamerpicArchive.Pic>?>(null) }
    var popularFailed by remember { mutableStateOf(false) }
    var popularAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(popularAttempt) {
        popularFailed = false
        val list = GamerpicArchive.popular()
        if (list.isEmpty()) popularFailed = true else popular = list
    }

    // The list of games is only read once the player asks for it (the second tab), and then page by page.
    var titles by remember { mutableStateOf<List<GamerpicArchive.Title>>(emptyList()) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var listWanted by remember { mutableStateOf(false) }
    var listFailed by remember { mutableStateOf(false) }
    var listAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(listWanted, listAttempt) {
        if (!listWanted) return@LaunchedEffect
        listFailed = false
        val ok = GamerpicArchive.loadIndex(File(context.cacheDir, "gamerpics-index.json")) { list, done, total ->
            titles = list
            progress = if (done >= total) null else done to total
        }
        progress = null
        if (!ok) listFailed = true
    }

    val pick: (GamerpicArchive.Pic) -> Unit = { pic ->
        if (fetching == null) {
            fetching = pic.key
            fetchFailed = false
            scope.launch {
                val file = GamerpicArchive.download(pic, File(context.cacheDir, "gamerpics"))
                fetching = null
                if (file == null) fetchFailed = true else onPicked(Uri.fromFile(file))
            }
        }
    }

    val open = openId?.let { id -> titles.firstOrNull { it.id == id } }

    XdSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.gp_title),
        subtitle = stringResource(R.string.gp_subtitle),
        band = true,
        actions = { XdButton(stringResource(R.string.common_cancel), onDismiss, kind = XdButtonKind.GHOST) },
    ) {
        // In the sheet's own window, where the Back key goes first: from a game's pictures it goes back to the games.
        BackHandler(enabled = tab == 1 && open != null) { openId = null }
        XdSegmented(
            listOf(0 to stringResource(R.string.gp_tab_popular), 1 to stringResource(R.string.gp_tab_games)),
            tab,
            { tab = it; openId = null; if (it == 1) listWanted = true },
        )
        if (tab == 0) {
            val shown = popular
            when {
                shown != null -> PicGrid(shown, fetching, pick)
                popularFailed -> Failure(stringResource(R.string.gp_list_failed)) { popularAttempt++ }
                else -> Loading()
            }
        } else if (open != null) {
            TitleHeader(open.name, pluralStringResource(R.plurals.gp_count, open.count, open.count)) { openId = null }
            PicGrid(remember(open.id) { open.pics() }, fetching, pick)
        } else {
            XdSearchField(query, { query = it }, stringResource(R.string.gp_search), keyboardOnFocus = false)
            val shown = remember(titles, query) { GamerpicArchive.search(titles, query) }
            when {
                titles.isEmpty() && listFailed -> Failure(stringResource(R.string.gp_list_failed)) { listAttempt++ }
                titles.isEmpty() -> Loading()
                shown.isEmpty() && progress == null ->
                    XdNote(stringResource(R.string.gp_empty_search), tone = NoteTone.MUTED, icon = XdIcons.search)
                else -> LazyColumn(Modifier.fillMaxWidth().height(BrowseHeight), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(shown, key = { it.id }) { title -> TitleRow(title) { openId = title.id } }
                }
            }
            progress?.let { (done, total) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.gp_loading_titles, done, total), style = XdText.note, color = c.fg3)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.acc, trackColor = c.s3)
                }
            }
            if (listFailed && titles.isNotEmpty()) Failure(stringResource(R.string.gp_list_failed)) { listAttempt++ }
        }
        if (fetchFailed) XdNote(stringResource(R.string.gp_failed), tone = NoteTone.ERROR, icon = XdIcons.warn)
        XdNote(stringResource(R.string.gp_note))
    }
}

/** The gamerpics in a grid, each a tap (or A) away from being the one. */
@Composable
private fun PicGrid(pics: List<GamerpicArchive.Pic>, fetching: String?, onPick: (GamerpicArchive.Pic) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(76.dp),
        modifier = Modifier.fillMaxWidth().height(BrowseHeight),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(pics, key = { it.key }) { pic -> PicCell(pic, fetching == pic.key) { onPick(pic) } }
    }
}

@Composable
private fun PicCell(pic: GamerpicArchive.Pic, fetching: Boolean, onPick: () -> Unit) {
    val context = LocalContext.current
    val c = Xd.colors
    val shape = xdRound(10.dp)
    val request = remember(pic.key) {
        ImageRequest.Builder(context).data(pic.url).addHeader("User-Agent", GamerpicArchive.USER_AGENT).build()
    }
    Box(
        Modifier.focusRing(shape).aspectRatio(1f).clip(shape).background(c.s2).clickable(role = Role.Button) { onPick() },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(request, null, Modifier.fillMaxSize().padding(5.dp), contentScale = ContentScale.Fit)
        if (fetching) CircularProgressIndicator(Modifier.size(24.dp), color = c.acc, strokeWidth = 3.dp)
    }
}

/** A game in the list: its tile, its name and how many gamerpics it has. */
@Composable
private fun TitleRow(title: GamerpicArchive.Title, onOpen: () -> Unit) {
    val context = LocalContext.current
    val c = Xd.colors
    val shape = xdRound(10.dp)
    val tile = remember(title.id) {
        ImageRequest.Builder(context).data(title.tileUrl).addHeader("User-Agent", GamerpicArchive.USER_AGENT).build()
    }
    Row(
        Modifier.fillMaxWidth().focusRing(shape).clip(shape).clickable(role = Role.Button) { onOpen() }.padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(tile, null, Modifier.size(40.dp).clip(xdRound(6.dp)).background(c.s2), contentScale = ContentScale.Fit)
        Column(Modifier.weight(1f)) {
            Text(title.name, style = XdText.labelSm, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(R.plurals.gp_count, title.count, title.count), style = XdText.note, color = c.fg3)
        }
        Icon(XdIcons.chevR, null, Modifier.size(18.dp), tint = c.fg3)
    }
}

/** The game whose pictures are showing; a tap (or A) goes back to the list of games. */
@Composable
private fun TitleHeader(name: String, count: String, onBack: () -> Unit) {
    val c = Xd.colors
    val shape = xdRound(10.dp)
    Row(
        Modifier.fillMaxWidth().focusRing(shape).clip(shape)
            .clickable(onClickLabel = stringResource(R.string.gp_back_to_games), role = Role.Button) { onBack() }.padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(XdIcons.chevL, null, Modifier.size(18.dp), tint = c.fg2)
        Column(Modifier.weight(1f)) {
            Text(name, style = XdText.labelSm, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(count, style = XdText.note, color = c.fg3)
        }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().height(BrowseHeight), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), color = Xd.colors.acc, strokeWidth = 3.dp)
    }
}

@Composable
private fun Failure(text: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        XdNote(text, tone = NoteTone.ERROR, icon = XdIcons.warn)
        XdButton(stringResource(R.string.gp_retry), onRetry, size = XdButtonSize.SM, icon = XdIcons.refresh)
    }
}
