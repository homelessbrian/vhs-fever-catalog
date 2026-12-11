package org.vhsfever.review

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pick the right movie on TMDB (or name it yourself), and fill in the tape's details. */
@Composable
fun MovieScreen(m: AppModel, fileId: String) {
    val f = m.byId[fileId] ?: return
    val scope = rememberCoroutineScope()
    val (current, _) = m.movieFor(f)
    val rel0 = m.releaseFor(f)
    var chosen by remember(fileId) { mutableStateOf(current) }
    var query by remember(fileId) { mutableStateOf(current?.takeIf { !it.isManual && !it.isNoMatch }?.title ?: f.suggestions.firstOrNull()?.title ?: f.titleName) }
    var results by remember(fileId) { mutableStateOf(f.suggestions) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val details = remember { mutableStateMapOf<String, Tmdb.Details?>() }
    var year by remember(fileId) { mutableStateOf(rel0.year ?: "") }
    var region by remember(fileId) { mutableStateOf(rel0.region ?: "") }
    var distributor by remember(fileId) { mutableStateOf(rel0.distributor ?: "") }
    var notes by remember(fileId) { mutableStateOf(rel0.notes ?: "") }
    var allInRelease by remember(fileId) { mutableStateOf(false) }
    // A name typed in by hand, for movies TMDB doesn't have.
    var ownTitle by remember(fileId) { mutableStateOf(current?.takeIf { it.isManual }?.title ?: "") }
    var ownYear by remember(fileId) { mutableStateOf(current?.takeIf { it.isManual }?.year ?: "") }
    val ctx = LocalContext.current
    val ceiling = year.toIntOrNull() ?: f.tmdbCeiling

    fun runSearch() {
        searchError = null; expanded = null
        if (!Tmdb.available) { searchError = "This build has no TMDB key, so search is off. Name it yourself below."; return }
        searching = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Tmdb.search(query, ceiling) } }
            r.onSuccess { results = it; if (it.isEmpty()) searchError = "No results. Try fewer words, or add the year." }.onFailure { searchError = it.message }
            searching = false
        }
    }

    LaunchedEffect(fileId) { if (query.isNotBlank()) runSearch() }
    fun loadDetails(mv: Movie) {
        if (details.containsKey(mv.key)) return
        details[mv.key] = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Tmdb.details(mv) } }
            r.onSuccess { details[mv.key] = it }
        }
    }

    var saving by remember(fileId) { mutableStateOf(false) }
    fun saveAndBack(movie: Movie?) {
        if (saving) return; saving = true
        val rel = ReleaseInfo("VHS", year.ifBlank { null }, region.ifBlank { null },
            distributor.ifBlank { null }, notes.ifBlank { null })
        if (allInRelease && f.editionId != null) m.setReleaseDecision(f.editionId, movie, rel)
        else m.update(f.id) { it.copy(movie = movie, release = rel) }
        m.showToast("Match saved")
        m.back()
    }
    fun pick(mv: Movie) {
        val det = details[mv.key]
        val picked = mv.copy(overview = null, imdbId = det?.imdbId ?: mv.imdbId, tooNew = false,
            genres = det?.genres?.takeIf { it.isNotEmpty() } ?: mv.genres)
        chosen = picked
        expanded = null
        // One tap is the whole job: save and go straight back to reviewing.
        saveAndBack(picked)
    }

    Column(Modifier.fillMaxSize()) {
        VfHeader("Which movie is it?", sub = f.name, onBack = { m.back() })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.md),
            verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.lg)).background(C.panel).padding(Space.sm),
                horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(46.dp, 69.dp).clip(RoundedCornerShape(Radius.xs)).background(C.panel2)) {
                    chosen?.poster?.let { CoverImage(it, Modifier.fillMaxSize()) }
                }
                Column(Modifier.weight(1f)) {
                    Text(chosen?.heading ?: "Nothing chosen", color = C.text, fontWeight = FontWeight.SemiBold)
                    chosen?.genres?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), color = C.gold, fontSize = Type.bodySmall) }
                    Text(when {
                        chosen == null -> "Pick one below, or name it yourself"
                        chosen?.isNoMatch == true -> "Nothing matches — the suggestion won’t come back"
                        chosen?.isManual == true -> "Your own name — not from TMDB"
                        else -> "Tap a result below to change it"
                    }, color = C.muted, fontSize = Type.bodySmall)
                }
                if (chosen != null && chosen?.isNoMatch != true)
                    VfLinkButton("Clear", onClick = { chosen = Movie.noMatch(); ownTitle = ""; ownYear = "" }, color = C.muted)
            }
            if (f.rawName != f.titleName) Text("Name on the file: ${f.rawName}", color = C.muted, fontSize = Type.bodySmall)
            OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("Title, “Title 1961”, or IMDb ID / link") },
                colors = fieldColors(), shape = RoundedCornerShape(Radius.md),
                trailingIcon = {
                    if (searching) CircularProgressIndicator(Modifier.size(20.dp), color = C.gold, strokeWidth = 2.dp)
                    else IconButton(onClick = { runSearch() }) { Icon(Icons.Filled.Search, "Search", tint = C.gold) }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                modifier = Modifier.fillMaxWidth())
            ceiling?.let { Text("This tape is from $it — movies after $it are marked too new.", color = C.muted, fontSize = Type.bodySmall) }
            searchError?.let { Text(it, color = C.warn, fontSize = Type.body) }
            if (results === f.suggestions && results.isNotEmpty()) SectionLabel("The bot's suggestions")
            results.forEachIndexed { idx, mv ->
                val rowKey = "$idx:${mv.key}"
                val open = expanded == rowKey
                val isChosen = chosen?.key == mv.key
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md))
                    .background(if (isChosen) C.chosenBg else C.panel)
                    .border(1.dp, if (isChosen) C.good else C.line, RoundedCornerShape(Radius.md))
                    .clickable { pick(mv) }.padding(Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), modifier = Modifier.alpha(if (mv.tooNew) 0.65f else 1f)) {
                        Box(Modifier.size(if (open) 70.dp else 46.dp, if (open) 105.dp else 69.dp).clip(RoundedCornerShape(Radius.xs)).background(C.panel2)) {
                            mv.poster?.let { CoverImage(it, Modifier.fillMaxSize()) }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                            Text(mv.title, color = C.text, fontWeight = FontWeight.SemiBold)
                            Text(listOfNotNull(mv.year, mv.genres.take(3).joinToString(" · ").ifEmpty { null }).joinToString(" · "),
                                color = C.muted, fontSize = Type.bodySmall)
                            if (mv.tooNew) Text("Too new for a ${ceiling ?: ""} tape", color = C.bad, fontSize = Type.bodySmall)
                            Text(if (idx == 0) "Best guess — tap to use" else "Tap to use", color = C.good, fontSize = Type.bodySmall, fontWeight = FontWeight.Bold)
                            if (open && !mv.overview.isNullOrBlank()) Text(mv.overview, color = C.muted, fontSize = Type.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (open) {
                        val det = details[mv.key]
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                            VfLinkButton("TMDB ↗", onClick = {
                                mv.pageUrl?.let { u -> ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } })
                            (det?.imdbId ?: mv.imdbId)?.let { id -> VfLinkButton("IMDb ↗", onClick = {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.imdb.com/title/$id/"))) }) }
                            det?.runtime?.let { Text("$it min · file ${mins(f.durationSec)}", color = C.muted) }
                        }
                        if (det == null) Text("Loading release dates…", color = C.muted, fontSize = Type.bodySmall)
                        else {
                            SectionLabel("VHS / DVD releases on TMDB")
                            if (det.physical.isEmpty()) Text("None listed", color = C.muted, fontSize = Type.bodySmall)
                            det.physical.take(8).forEach { (where, date) ->
                                Row { Text(where, color = C.muted, fontSize = Type.bodySmall, modifier = Modifier.weight(1f)); Text(date, color = C.text, fontSize = Type.bodySmall) }
                            }
                        }
                        Button(onClick = { pick(mv) }, colors = ButtonDefaults.buttonColors(containerColor = C.good, contentColor = C.onGood),
                            shape = RoundedCornerShape(Radius.md), modifier = Modifier.fillMaxWidth().height(Touch.min)) {
                            Text("Use this movie", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            SectionLabel("Not on TMDB? Name it yourself", C.gold)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                OutlinedTextField(ownTitle, { ownTitle = it; if (chosen?.isManual == true) chosen = Movie.manual(it, ownYear) },
                    label = { Text("Title") }, singleLine = true,
                    colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.weight(2f))
                OutlinedTextField(ownYear, { v -> ownYear = v.filter(Char::isDigit).take(4)
                        if (chosen?.isManual == true) chosen = Movie.manual(ownTitle, ownYear) },
                    label = { Text("Year") }, singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(Radius.md),
                    modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                OutlinedButton(onClick = { chosen = Movie.noMatch(); saveAndBack(Movie.noMatch()) }, shape = RoundedCornerShape(Radius.md),
                    modifier = Modifier.weight(1f).height(Touch.min)) {
                    Text(if (chosen?.isNoMatch == true) "✓ No match" else "No match", color = C.text)
                }
                Button(onClick = { val manual = Movie.manual(ownTitle, ownYear); chosen = manual; saveAndBack(manual) },
                    enabled = ownTitle.isNotBlank(), shape = RoundedCornerShape(Radius.md),
                    colors = ButtonDefaults.buttonColors(containerColor = C.good, contentColor = C.onGood),
                    modifier = Modifier.weight(1f).height(Touch.min)) {
                    Text(if (chosen?.isManual == true) "✓ Using this name" else "Use this name", fontWeight = FontWeight.Bold)
                }
            }

            SectionLabel("The tape", C.blue)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("Tape year") }, singleLine = true,
                    colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(region, { region = it }, label = { Text("Country") }, singleLine = true,
                    colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.weight(1f))
            }
            OutlinedTextField(distributor, { distributor = it }, label = { Text("Label / distributor") }, placeholder = { Text("e.g. Walt Disney Classics") },
                singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it }, label = { Text("Tape notes") }, placeholder = { Text("e.g. Canadian copy, clamshell, rental") },
                singleLine = true, colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.fillMaxWidth())

            SectionLabel("On the TV", C.gold)
            val d = m.decisionFor(f)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                OutlinedButton(onClick = { m.togglePlayFirst(f) }, shape = RoundedCornerShape(Radius.md),
                    modifier = Modifier.weight(1f).height(Touch.min)) {
                    Text(if (d?.playFirst == true) "★ Plays first" else "☆ Play first", color = C.text)
                }
                OutlinedButton(onClick = { m.toggleManagerPick(f) }, shape = RoundedCornerShape(Radius.md),
                    modifier = Modifier.weight(1f).height(Touch.min)) {
                    Text(if (m.isManagerPick(f)) "♛ Manager's pick" else "♔ Manager's pick", color = C.text)
                }
            }
            Text("Play first chooses which copy the TV plays. Manager's pick puts this movie on the Manager's Picks shelf. " +
                "Either one also marks this copy good.", color = C.muted, fontSize = Type.bodySmall)

            if (f.editionId != null) {
                SectionLabel("Apply to")
                ScopeOption("This file" + if (f.copyIds.isNotEmpty()) " and its Archive copy" else "", !allInRelease) { allInRelease = false }
                val n = m.files.count { it.editionId == f.editionId && !it.isCopy }
                ScopeOption("All $n files of this ${f.releaseYear ?: ""} tape".replace("  ", " "), allInRelease) { allInRelease = true }
            }
        }
        Button(onClick = { saveAndBack(chosen) }, enabled = !saving, colors = ButtonDefaults.buttonColors(containerColor = C.gold, contentColor = C.onGold), shape = RoundedCornerShape(Radius.lg),
            modifier = Modifier.fillMaxWidth().padding(Space.md).height(52.dp)) { Text("Save", fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun ScopeOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(C.panel)
        .border(1.dp, if (selected) C.gold else C.line, RoundedCornerShape(Radius.md)).clickable(onClick = onClick).padding(Space.xs),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick, colors = RadioButtonDefaults.colors(selectedColor = C.gold))
        Text(label, color = C.text, fontSize = Type.body)
    }
}
