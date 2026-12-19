package com.freedomfighter.readersaudio.ui

import android.content.Context
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import com.freedomfighter.readers.speech.share.ModelFiles
import kotlinx.coroutines.launch
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.freedomfighter.readersaudio.App
import com.freedomfighter.readersaudio.MainActivity
import com.freedomfighter.readersaudio.R
import com.freedomfighter.readersaudio.TranscribeService
import com.freedomfighter.readersaudio.data.FontChoice
import com.freedomfighter.readersaudio.data.Item
import com.freedomfighter.readersaudio.data.Palettes
import com.freedomfighter.readersaudio.data.Prefs
import com.freedomfighter.readersaudio.data.TextSize
import com.freedomfighter.readersaudio.data.ThemeMode
import com.freedomfighter.readersaudio.data.clock
import com.freedomfighter.readers.speech.summary.SummaryModel
import com.freedomfighter.readers.speech.translate.TranslateModel
import com.freedomfighter.readersaudio.transcribe.Transcriber
import com.freedomfighter.readers.speech.whisper.Models
import com.freedomfighter.readers.speech.whisper.Prompts
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

sealed class Screen {
    data object List : Screen()
    data object Player : Screen()
    data object Settings : Screen()
    /** The main points of one file, read back from the head of its transcript. */
    data class Points(val id: String) : Screen()
}

class Nav {
    val stack = mutableStateListOf<Screen>(Screen.List)
    val current: Screen get() = stack.last()
    fun push(s: Screen) { if (stack.last() != s) stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.size - 1) }
    fun home() { while (stack.size > 1) stack.removeAt(stack.size - 1) }
}

/** The sibling app that holds a model, by name: the apps share their models by file descriptor. */
fun siblingName(ctx: Context, pkg: String): String = ModelFiles.siblingDisplayName(ctx, pkg)

fun speedLabel(f: Float): String = (if (f == f.toInt().toFloat()) f.toInt().toString() else f.toString()) + "×"

@Composable
fun languageLabel(code: String): String =
    if (code.isBlank()) stringResource(R.string.language_auto) else Locale(code).getDisplayLanguage(Locale.getDefault())

/** The name of a theme, as the settings row and the menu show it. */
@Composable
fun themeName(m: ThemeMode): String = stringResource(when (m) {
    ThemeMode.DARK -> R.string.theme_dark; ThemeMode.LIGHT -> R.string.theme_light; ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LAVANDE -> R.string.theme_lavande; ThemeMode.SAUGE -> R.string.theme_sauge; ThemeMode.NORDIQUE -> R.string.theme_nordique
    ThemeMode.TERRACOTTA -> R.string.theme_terracotta; ThemeMode.COQUETTE -> R.string.theme_coquette; ThemeMode.MILITANTE -> R.string.theme_militante
    ThemeMode.TORRIDE -> R.string.theme_torride; ThemeMode.NATURE -> R.string.theme_nature
})

/** A hairline, [fraction] of it in the foreground colour. */
@Composable
fun Progress(fraction: Float, modifier: Modifier = Modifier) {
    val colors = LocalColors.current
    Canvas(modifier.fillMaxWidth().height(3.dp)) {
        drawRect(colors.rule, topLeft = Offset(0f, size.height / 3), size = Size(size.width, size.height / 3))
        drawRect(colors.fg, size = Size(size.width * fraction, size.height))
    }
}

/** The line under a title: where the file was left, and the transcript. */
@Composable
fun itemStatus(item: Item, activity: MainActivity): String {
    val ctx = LocalContext.current
    val ui = activity.ui
    val t = TranscribeService.Live
    val current = ui.mediaId == item.id
    val pos = if (current) ui.positionMs else item.positionMs
    val dur = if (current && ui.durationMs > 0) ui.durationMs else item.durationMs
    val time = when { dur > 0 && pos > 0 -> clock(pos) + " / " + clock(dur); dur > 0 -> clock(dur); else -> "" }
    val extra = when {
        t.id == item.id -> TranscribeService.phaseLabel(ctx, t.phase, t.percent)
        item.id in t.waiting -> stringResource(R.string.phase_waiting)
        item.id in t.doubts -> stringResource(R.string.language_confirm)
        t.errorId == item.id && t.error.isNotBlank() -> t.error
        item.transcriptUri.isNotBlank() -> stringResource(R.string.transcript_word)
        else -> ""
    }
    return listOf(time, extra).filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * "stop the transcription" or "stop the summary": during the points it is the points that stop,
 * and calling that a transcription told the user the wrong thing about what he was cancelling.
 */
@Composable
private fun stopLabel(item: Item): String {
    val t = TranscribeService.Live
    val points = (t.id == item.id && t.phase == "summary") || item.id in t.waitingPoints
    val translation = (t.id == item.id && t.phase == "translate") || item.id in t.waitingTranslation
    return stringResource(if (translation) R.string.stop_translation else if (points) R.string.stop_summary else R.string.stop_transcription)
}

/**
 * The recording plainly speaks [TranscribeService.Doubt.heard], not the language chosen by hand:
 * say so, and let the person pick before an hour is spent transcribing in the wrong language —
 * whisper told the wrong language writes a fluent translation, not nonsense. The heard one comes
 * first. Either answer is kept for this file, so it is not asked again.
 */
@Composable
private fun LanguageQuestion(item: Item, activity: MainActivity, d: TranscribeService.Doubt) {
    val typo = LocalTypo.current
    Small(stringResource(R.string.language_doubt, languageLabel(d.heard), languageLabel(d.chosen)),
        Modifier.padding(horizontal = rowPadH).padding(bottom = 8.dp), color = LocalColors.current.fg, maxLines = 4)
    for (code in listOf(d.heard, d.chosen)) {
        TextRow(stringResource(R.string.transcribe_lang, languageLabel(code)), inverted = code == d.heard, size = typo.title, lines = 2) {
            activity.transcribe(item, code, d.model, d.summary, sure = true)
        }
    }
}

/**
 * The language heard, under the transcript: « language heard: English », or with the one chosen
 * by hand when the person kept another. Null when nothing was listened for (older transcripts).
 */
@Composable
private fun heardLine(item: Item): String? {
    if (item.heardLanguage.isBlank()) return null
    return if (item.language.isBlank() || item.language == item.heardLanguage) stringResource(R.string.language_heard, languageLabel(item.heardLanguage))
    else stringResource(R.string.language_heard_chosen, languageLabel(item.heardLanguage), languageLabel(item.language))
}

/** Everything one can do with a file: from a long press in the list, or ⋯ in the player. */
@Composable
fun ItemMenu(item: Item, activity: MainActivity, nav: Nav, onDismiss: () -> Unit, onTranscribe: (Item) -> Unit, inPlayer: Boolean = false) {
    val t = TranscribeService.Live
    val busy = t.id == item.id || item.id in t.waiting
    val hasTranscript = item.transcriptUri.isNotBlank()
    TextMenu(item.title, buildList {
        if (!inPlayer) add(MenuItem(stringResource(R.string.play)) { activity.play(item); nav.push(Screen.Player) })
        if (hasTranscript) add(MenuItem(stringResource(R.string.open_transcript), secondary = stringResource(R.string.transcript_saved)) { activity.openTranscript(item) })
        if (busy) add(MenuItem(stopLabel(item)) { activity.cancelTranscription() })
        else add(MenuItem(stringResource(if (hasTranscript) R.string.transcribe_again else R.string.transcribe)) { onTranscribe(item) })
        add(MenuItem(stringResource(R.string.share_audio)) { activity.shareAudio(item) })
        if (hasTranscript) add(MenuItem(stringResource(R.string.share_transcript)) { activity.shareTranscript(item) })
        if (hasTranscript && !busy) add(pointsMenuItem(item, activity, nav))
        if (hasTranscript && !busy) translateOffer(item)?.let { o -> add(MenuItem(o.title, secondary = o.secondary) { o.onClick?.invoke(activity) }) }
        add(MenuItem(stringResource(R.string.save_copy)) { activity.saveCopy(item) })
        if (inPlayer) add(MenuItem(stringResource(R.string.stop)) { activity.stopPlayback(); nav.pop() })
        else add(MenuItem(stringResource(R.string.remove)) { activity.remove(item) })
    }, onDismiss = onDismiss)
}

/**
 * What the main points come to: ready, still to fetch, or refused on a phone that cannot hold
 * the model. Shared by the player row and the file's menu so both say the same thing.
 */
@Composable
private fun pointsState(): Triple<Boolean, Boolean, String> {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val roomy = remember { SummaryModel.phoneCanHoldIt(context) }
    val fetching by SummaryModel.downloading.collectAsState()
    val failed by app.modelError.collectAsState()
    val here = remember(fetching) { SummaryModel.isDownloaded(context) }
    val part = remember(fetching) { SummaryModel.partPercent(context) }
    val says = when {
        !roomy -> stringResource(R.string.summary_needs_memory, SummaryModel.phoneMemoryGb(context))
        fetching >= 0 -> stringResource(R.string.phase_model, fetching)
        here -> stringResource(R.string.summary_hint)
        // A failed fetch used to say nothing at all, and what was already down looked lost.
        failed.isNotBlank() -> failed
        part > 0 -> stringResource(R.string.model_resume, part)
        else -> "${SummaryModel.MB} MB · " + stringResource(R.string.model_not_yet)
    }
    return Triple(roomy, here, says)
}

private class Offer(val title: String, val secondary: String?, val onClick: ((MainActivity) -> Unit)?)

/**
 * The translation of a transcript already made, into the language of the phone: open it when it
 * is there, offer it otherwise. Not offered when it would change nothing — a talk transcribed in
 * the language one reads — and a phone that cannot hold the model is told so rather than left
 * to find out when the process dies.
 */
@Composable
private fun translateOffer(item: Item): Offer? {
    val context = LocalContext.current
    val target = Prefs.deviceLanguage().takeIf { it in TRANSLATABLE } ?: "en"
    val name = languageLabel(target)
    if (item.translationLang == target && item.translationUri.isNotBlank())
        return Offer(stringResource(R.string.open_translation, name), stringResource(R.string.transcript_saved)) { it.openTranslation(item) }
    if (item.language.isNotBlank() && item.language == target) return null
    val roomy = remember { TranslateModel.phoneCanHoldIt(context) }
    val here = remember { TranslateModel.isDownloaded(context) }
    val secondary = when {
        !roomy -> stringResource(R.string.translate_needs_memory, TranslateModel.phoneMemoryGb(context))
        here -> stringResource(R.string.translate_hint)
        else -> "${TranslateModel.MB} MB · " + stringResource(R.string.model_not_yet)
    }
    return Offer(stringResource(R.string.translate_into, name), secondary, if (!roomy) null else ({ a -> a.translate(item, target) }))
}

private val TRANSLATABLE = setOf("en", "fr", "de", "es", "pt", "ru")

/**
 * The main points of a transcript already made. Without this the summary could only be had by
 * transcribing the whole file again, which for an hour of audio nobody will do.
 */
@Composable
private fun pointsMenuItem(item: Item, activity: MainActivity, nav: Nav): MenuItem {
    if (hasPoints(item)) return MenuItem(stringResource(R.string.summary_now), secondary = stringResource(R.string.summary_ready)) {
        nav.push(Screen.Points(item.id))
    }
    val (roomy, here, says) = pointsState()
    return MenuItem(stringResource(R.string.summary_now), secondary = says) {
        if (!roomy) Unit else if (here) activity.summarise(item) else activity.app.fetchSummaryModel()
    }
}

/**
 * Whether the transcript already carries its points. A transcript written before the app kept
 * that flag is read once and the flag set, so points already there are shown rather than offered
 * to be written all over again.
 */
@Composable
private fun hasPoints(item: Item): Boolean {
    val context = LocalContext.current
    val app = context.applicationContext as App
    LaunchedEffect(item.id, item.transcriptUri, item.hasPoints) {
        if (!item.hasPoints && item.transcriptUri.isNotBlank()) {
            val found = withContext(Dispatchers.IO) { Transcriber.points(context, item) != null }
            if (found) app.library.update(item.id) { it.copy(hasPoints = true) }
        }
    }
    return item.hasPoints
}

@Composable
private fun PointsRow(item: Item, nav: Nav) {
    val activity = LocalContext.current as MainActivity
    if (hasPoints(item)) {
        TextRow(stringResource(R.string.summary_now), secondary = stringResource(R.string.summary_ready), size = LocalTypo.current.title) {
            nav.push(Screen.Points(item.id))
        }
        return
    }
    val (roomy, here, says) = pointsState()
    TextRow(
        stringResource(R.string.summary_now), secondary = says, size = LocalTypo.current.title,
        onClick = if (!roomy) null else ({ if (here) activity.summarise(item) else activity.app.fetchSummaryModel() }),
    )
}

/**
 * The main points, read back from the head of the transcript. Without this the row could only
 * offer to write them again: tapping it to see what one had waited for started the whole thing
 * over, which is exactly what happened to the user.
 */
@Composable
fun PointsScreen(nav: Nav, app: App, activity: MainActivity, id: String) {
    val context = LocalContext.current
    val colors = LocalColors.current
    val typo = LocalTypo.current
    val all by app.library.items.collectAsState()
    val item = all.firstOrNull { it.id == id }
    if (item == null) { nav.pop(); return }
    var points by remember(item.transcriptUri, item.hasPoints) { mutableStateOf<String?>(null) }
    var reading by remember(item.transcriptUri, item.hasPoints) { mutableStateOf(true) }
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(item.transcriptUri, item.hasPoints) {
        points = withContext(Dispatchers.IO) { Transcriber.points(context, item) }
        reading = false
    }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.summary_now), onBack = { nav.pop() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Small(item.title, Modifier.padding(horizontal = rowPadH).padding(top = 12.dp), maxLines = 2)
                val text = points
                when {
                    reading -> Unit
                    text != null -> T(text, Modifier.padding(horizontal = rowPadH, vertical = 16.dp), size = typo.title,
                        align = TextAlign.Start, lineHeightMul = 1.4f)
                    else -> Small(stringResource(R.string.summary_failed), Modifier.padding(horizontal = rowPadH, vertical = 16.dp), maxLines = 3)
                }
            }
            Rule(color = colors.fg)
            TextRow(stringResource(R.string.open_transcript), secondary = stringResource(R.string.transcript_saved), size = typo.title) { activity.openTranscript(item) }
            // The same states as the row that wrote them the first time: without the model on
            // the phone, writing them again can only fail, so the tap fetches it instead.
            val (roomy, here, says) = pointsState()
            TextRow(
                stringResource(R.string.points_again), secondary = if (here) null else says, size = typo.title,
                onClick = if (!roomy) null else ({ if (here) picking = true else activity.app.fetchSummaryModel() }),
            )
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        // The language of the points: the one the file was transcribed in, unless another is wanted
        // — a talk in English can be given French points. "Detected" means nothing here, so it is
        // left out of the list.
        if (picking) {
            val current = item.language.ifBlank { Prefs.deviceLanguage() }
            TextMenu(stringResource(R.string.language), Prompts.choices(Prefs.deviceLanguage()).filter { it.isNotBlank() }.map { code ->
                MenuItem(languageLabel(code), secondary = if (code == current) "✓" else null) { activity.summarise(item, code); nav.pop() }
            }, onDismiss = { picking = false })
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The list: last played first; the file playing sits inverted at the bottom, above "+ open"
// ---------------------------------------------------------------------------------------------

@Composable
fun ListScreen(nav: Nav, app: App, activity: MainActivity) {
    val settings by app.prefs.settings.collectAsState()
    val all by app.library.items.collectAsState()
    val ui = activity.ui
    var menu by remember { mutableStateOf(false) }
    var rowMenu by remember { mutableStateOf<String?>(null) }
    var sheetFor by remember { mutableStateOf<String?>(null) }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.app_title), onBack = null, trailing = "⋯", onTrailing = { menu = true })
            LazyColumn(Modifier.weight(1f)) {
                if (all.isEmpty()) item { Small(stringResource(R.string.empty), Modifier.padding(horizontal = rowPadH, vertical = 16.dp), maxLines = 5) }
                items(all, key = { it.id }) { item ->
                    val status = itemStatus(item, activity)
                    TextRow(
                        item.title, secondary = status.ifBlank { null },
                        onLongPress = { rowMenu = item.id },
                        onClick = { if (ui.mediaId != item.id) activity.play(item); nav.push(Screen.Player) }
                    )
                }
            }
            Rule()
            val current = all.firstOrNull { it.id == ui.mediaId }
            if (current != null) {
                TextRow((if (ui.playing) "❚❚  " else if (ui.waiting) waitingLabel() + "  " else "▶  ") + current.title, inverted = true, secondary = itemStatus(current, activity).ifBlank { null }) { nav.push(Screen.Player) }
            }
            TextRow(stringResource(R.string.open_files)) { activity.openFiles() }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        if (menu) TextMenu(null, listOf(
            MenuItem(stringResource(R.string.open_files)) { activity.openFiles() }
        ), onDismiss = { menu = false }, footer = listOf(
            MenuItem(themeName(Palettes.next(settings.theme))) { app.prefs.nextTheme() },
            MenuItem(stringResource(R.string.settings)) { nav.push(Screen.Settings) }
        ))
        rowMenu?.let { id ->
            val item = all.firstOrNull { it.id == id }
            if (item == null) rowMenu = null else ItemMenu(item, activity, nav, onDismiss = { rowMenu = null }, onTranscribe = { sheetFor = it.id })
        }
        sheetFor?.let { id ->
            val item = all.firstOrNull { it.id == id }
            if (item == null) sheetFor = null else TranscribeSheet(item, activity, onDismiss = { sheetFor = null })
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The player: the time, large; a rule to tap; −5 · play · +10; speed; the transcript
// ---------------------------------------------------------------------------------------------

@Composable
fun PlayerScreen(nav: Nav, app: App, activity: MainActivity) {
    val typo = LocalTypo.current
    val tick = rememberTick()
    val all by app.library.items.collectAsState()
    val settings by app.prefs.settings.collectAsState()
    val ui = activity.ui
    val item = all.firstOrNull { it.id == ui.mediaId } ?: all.filter { it.lastPlayed > 0 }.maxByOrNull { it.lastPlayed }
    var menu by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(false) }
    BackHandler { nav.pop() }
    if (item == null) { LaunchedEffect(Unit) { nav.pop() }; return }
    val current = ui.mediaId == item.id
    val playing = current && ui.playing
    // The press is answered before the sound is: the player says when it is filling up, and for
    // the first moments after a tap, before it has anything to report, the tap itself is the
    // reason. A button that stays « ▶ » reads as a press lost.
    var tapped by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(tapped, playing) { if (tapped) { if (!playing) delay(2500); tapped = false } }
    val waiting = !playing && ((current && ui.waiting) || tapped)
    val pos = if (current) ui.positionMs else item.positionMs
    val dur = if (current && ui.durationMs > 0) ui.durationMs else item.durationMs
    val t = TranscribeService.Live
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(item.title, onBack = { nav.pop() }, trailing = "⋯", onTrailing = { menu = true })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                VSpace(28.dp)
                T(clock(pos), Modifier.padding(horizontal = rowPadH), size = typo.big, align = TextAlign.Start, maxLines = 1)
                Small(if (dur > 0) clock(dur) else "", Modifier.padding(horizontal = rowPadH), maxLines = 1)
                var width by remember { mutableIntStateOf(1) }
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = rowPadH).height(44.dp)
                        .onSizeChanged { width = it.width }
                        .pointerInput(dur, current, item.id) {
                            detectTapGestures { o: Offset ->
                                if (dur > 0) {
                                    val p = (o.x / width * dur).toLong().coerceIn(0, dur)
                                    if (current) activity.seekTo(p) else activity.play(item.copy(positionMs = p))
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) { Progress(if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f) }
                // three cards side by side: each shares its margin with its neighbour
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Box(Modifier.weight(1f)) { Side(end = false) { Control(stringResource(R.string.back5), Modifier.fillMaxWidth()) { tick(); if (current) activity.seekBy(-5_000) } } }
                    Box(Modifier.weight(1f)) {
                        Side(start = false, end = false) {
                            Control(
                                when { playing -> "❚❚"; waiting -> waitingLabel(); else -> "▶" },
                                Modifier.fillMaxWidth(), inverted = playing || waiting
                            ) { tick(); if (!playing) tapped = true; if (current) activity.toggle() else activity.play(item) }
                        }
                    }
                    Box(Modifier.weight(1f)) { Side(start = false) { Control(stringResource(R.string.fwd10), Modifier.fillMaxWidth()) { tick(); if (current) activity.seekBy(10_000) } } }
                }
                TextRow(speedLabel(settings.speed), secondary = stringResource(R.string.speed), size = typo.title) {
                    val i = Prefs.SPEEDS.indexOf(settings.speed).let { if (it < 0) 1 else it }
                    activity.setSpeed(Prefs.SPEEDS[(i + 1) % Prefs.SPEEDS.size])
                }
                Rule(Modifier.padding(vertical = 8.dp))
                when {
                    t.id == item.id -> TextRow(TranscribeService.phaseLabel(LocalContext.current, t.phase, t.percent), secondary = stopLabel(item), size = typo.title) { activity.cancelTranscription() }
                    item.id in t.waiting -> TextRow(stringResource(R.string.phase_waiting), secondary = stopLabel(item), size = typo.title) { activity.cancelTranscription() }
                    // The question replaces the rows of an earlier transcript until it is answered:
                    // the two rows under it are what starts the transcription again.
                    item.id in t.doubts -> LanguageQuestion(item, activity, t.doubts.getValue(item.id))
                    item.transcriptUri.isNotBlank() -> {
                        TextRow(stringResource(R.string.open_transcript), secondary = heardLine(item) ?: stringResource(R.string.transcript_saved), size = typo.title) { activity.openTranscript(item) }
                        TextRow(stringResource(R.string.share_transcript), size = typo.title) { activity.shareTranscript(item) }
                        PointsRow(item, nav)
                        translateOffer(item)?.let { o -> TextRow(o.title, secondary = o.secondary, size = typo.title, onClick = o.onClick?.let { f -> { f(activity) } }) }
                    }
                    else -> TextRow(stringResource(R.string.transcribe), secondary = stringResource(R.string.transcribe_hint), size = typo.title) { sheet = true }
                }
                if (t.errorId == item.id && t.error.isNotBlank() && t.id != item.id) {
                    Small(t.error, Modifier.padding(horizontal = rowPadH, vertical = 6.dp), maxLines = 3)
                }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
        if (menu) ItemMenu(item, activity, nav, onDismiss = { menu = false }, onTranscribe = { sheet = true }, inPlayer = true)
        if (sheet) TranscribeSheet(item, activity, onDismiss = { sheet = false })
    }
}


/**
 * The play button while the sound is on its way — a stream filling up, a video being fetched
 * first. The glyph stays and dots come and go after it: the press was taken, the sound follows.
 */
@Composable
fun waitingLabel(): String {
    val step by produceState(0) { while (true) { delay(400); value = (value + 1) % 3 } }
    return "▶ " + "· ".repeat(step + 1).trim()
}

@Composable
private fun Control(label: String, modifier: Modifier, inverted: Boolean = false, onClick: () -> Unit) {
    val colors = LocalColors.current
    val typo = LocalTypo.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // a card with a colour theme (the play button keeps the accent); a plain box in the inks
    val bg = when { inverted -> colors.accent; pressed -> colors.press; else -> colors.tile }
    Box(
        modifier.height(76.dp).tileCard(bg).background(if (inverted) colors.accent else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        T(label, size = typo.title, color = if (inverted) colors.onAccent else colors.fg, align = TextAlign.Center, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------------
// Settings: the transcription, the look
// ---------------------------------------------------------------------------------------------

@Composable
fun SettingsScreen(nav: Nav, app: App) {
    val context = LocalContext.current
    val s by app.prefs.settings.collectAsState()
    val downloading by Models.downloading.collectAsState()
    BackHandler { nav.pop() }
    Page {
        Column(Modifier.fillMaxSize()) {
            ScreenTitle(stringResource(R.string.settings), onBack = { nav.pop() })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                var importingModel by remember { mutableStateOf(false) }
                var importModelMsg by remember { mutableStateOf("") }
                val scope = rememberCoroutineScope()
                val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    importingModel = true
                    importModelMsg = ""
                    scope.launch {
                        val slot = withContext(Dispatchers.IO) {
                            val hint = runCatching {
                                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                                    if (c.moveToFirst()) c.getString(0) else null
                                }
                            }.getOrNull()
                            ModelFiles.importLocalUri(context, uri, hint)
                        }
                        importingModel = false
                        importModelMsg = if (slot != null) context.getString(R.string.local_model_imported, slot)
                        else context.getString(R.string.local_model_unrecognised)
                    }
                }
                Small(stringResource(R.string.transcripts_hint), Modifier.padding(horizontal = rowPadH).padding(top = 16.dp, bottom = 4.dp), maxLines = 5)
                TextRow(
                    stringResource(R.string.import_local_model),
                    secondary = when {
                        importingModel -> stringResource(R.string.importing_local_model)
                        importModelMsg.isNotBlank() -> importModelMsg
                        else -> stringResource(R.string.import_local_model_hint)
                    },
                    onClick = if (importingModel) null else ({ pickModel.launch(arrayOf("*/*")) }),
                )
                Rule(Modifier.padding(vertical = 8.dp))
                TextRow(themeName(s.theme), secondary = stringResource(R.string.colours)) { app.prefs.nextTheme() }
                TextRow(when (s.textSize) { TextSize.SMALL -> "S"; TextSize.MEDIUM -> "M"; TextSize.LARGE -> "L" }, secondary = stringResource(R.string.text_size)) {
                    app.prefs.setTextSize(when (s.textSize) { TextSize.SMALL -> TextSize.MEDIUM; TextSize.MEDIUM -> TextSize.LARGE; TextSize.LARGE -> TextSize.SMALL })
                }
                TextRow(when (s.font) { FontChoice.SANS -> "sans-serif"; FontChoice.SERIF -> "serif"; FontChoice.MONO -> "mono" }, secondary = stringResource(R.string.font)) {
                    app.prefs.setFont(when (s.font) { FontChoice.SANS -> FontChoice.SERIF; FontChoice.SERIF -> FontChoice.MONO; FontChoice.MONO -> FontChoice.SANS })
                }
                TextRow(if (s.haptics) stringResource(R.string.on) else stringResource(R.string.off), secondary = stringResource(R.string.haptics)) { app.prefs.setHaptics(!s.haptics) }
                Rule(Modifier.padding(vertical = 8.dp))
                TextRow(stringResource(R.string.app_name), secondary = stringResource(R.string.about)) { }
            }
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
    }
}


/**
 * Asked before every transcription: the language spoken, found by listening by default, and the
 * quality, normal by default. High quality is Whisper large-v3-turbo: better punctuation and
 * accuracy, much slower. A bottom sheet in the Reader's style.
 */
/** What is advised here: long listening, so the model that does not take the whole afternoon. */
private val RECOMMENDED = Models.NORMAL

@Composable
fun TranscribeSheet(item: Item, activity: MainActivity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalColors.current
    val typo = LocalTypo.current
    // Found by listening unless chosen here: the phone's language, or the last one chosen, sent
    // English talks to be transcribed as French — fluently, so nobody noticed until reading.
    var language by remember { mutableStateOf("") }
    var quality by remember { mutableStateOf(Models.DEFAULT) }
    // The main points: remembered from last time, and only offered to a phone that can hold the
    // two gigabytes the model needs. The first tap fetches it; the choice applies to this file.
    val roomy = remember { SummaryModel.phoneCanHoldIt(context) }
    val modelDownloading by SummaryModel.downloading.collectAsState()
    val modelFailed by activity.app.modelError.collectAsState()
    val summaryHere = remember(modelDownloading) { SummaryModel.isDownloaded(context) }
    val sharedFrom = remember(modelDownloading) { SummaryModel.sharedFrom(context) }
    val modelPart = remember(modelDownloading) { SummaryModel.partPercent(context) }
    var points by remember { mutableStateOf(activity.app.prefs.settings.value.summaryOnPhone && summaryHere) }
    var picking by remember { mutableStateOf(false) }
    val downloading by Models.downloading.collectAsState()
    BackHandler(onBack = onDismiss)
    val tiles = colors.tiles
    Box(Modifier.fillMaxSize().background(colors.bg.copy(alpha = 0.6f)).noRippleClickable(onClick = onDismiss)) {
        CompositionLocalProvider(LocalInTile provides true) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .then(if (tiles) Modifier.padding(horizontal = tileGap).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) else Modifier)
                .background(if (tiles) colors.tile else colors.bg).noRippleClickable { }
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            if (tiles) Spacer(Modifier.height(10.dp)) else Rule(color = colors.fg)
            Small(item.title, Modifier.padding(horizontal = rowPadH).padding(top = 14.dp, bottom = 2.dp), maxLines = 1)
            TextRow(languageLabel(language), secondary = stringResource(R.string.language), size = typo.title) { picking = true }
            Rule(Modifier.padding(vertical = 4.dp))
            Models.ALL.forEach { m ->
                val state = when {
                    Models.isDownloaded(context, m) -> ""
                    downloading >= 0 -> " · " + stringResource(R.string.phase_model, downloading)
                    else -> " · " + stringResource(R.string.model_not_yet)
                }
                // Talks and audiobooks run to the hour: the careful model is four times slower.
                val note = when {
                    m == RECOMMENDED -> " · " + stringResource(R.string.recommended)
                    m == Models.HIGH -> " · " + stringResource(R.string.quality_high_hint)
                    else -> ""
                }
                TextRow(
                    stringResource(if (m == Models.HIGH) R.string.quality_high else R.string.quality_normal),
                    inverted = quality == m.key, secondary = stringResource(R.string.size_mb, m.mb) + note + state, size = typo.title
                ) { quality = m.key }
            }
            Rule(Modifier.padding(vertical = 4.dp))
            if (roomy) {
                val pointsState = when {
                    modelDownloading >= 0 -> " · " + stringResource(R.string.phase_model, modelDownloading)
                    summaryHere -> ""
                    modelFailed.isNotBlank() -> " · $modelFailed"
                    modelPart > 0 -> " · " + stringResource(R.string.model_resume, modelPart)
                    else -> " · " + stringResource(R.string.model_not_yet)
                }
                TextRow(
                    stringResource(R.string.summary_on_phone), inverted = points && summaryHere,
                    secondary = if (sharedFrom != null) stringResource(R.string.model_shared, siblingName(context, sharedFrom)) else "${SummaryModel.MB} MB$pointsState",
                    size = typo.title,
                ) {
                    if (summaryHere) { points = !points; activity.app.prefs.setSummaryOnPhone(points) }
                    else activity.app.fetchSummaryModel()
                }
            } else {
                // A phone too small to hold the model is told so, as in Reader's Recorder: a row
                // that simply vanishes reads as a feature lost in the last update.
                TextRow(
                    stringResource(R.string.summary_on_phone), size = typo.title,
                    secondary = stringResource(R.string.summary_needs_memory, SummaryModel.phoneMemoryGb(context)),
                )
            }
            if (tiles) Spacer(Modifier.height(6.dp)) else Rule(color = colors.fg)
            // The language is said on the button itself: it cannot be missed on the way to pressing it.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { TextRow(stringResource(R.string.action_cancel), onClick = onDismiss) }
                Box(Modifier.weight(2f)) {
                    TextRow(stringResource(R.string.transcribe_lang, languageLabel(language)), inverted = true, lines = 2) {
                        activity.transcribe(item, language, quality, points && summaryHere); onDismiss()
                    }
                }
            }
        }
        }
    }
    if (picking) TextMenu(stringResource(R.string.language), Prompts.choices(Prefs.deviceLanguage()).map { code ->
        MenuItem(languageLabel(code), secondary = if (code == language) "✓" else null) { language = code }
    }, onDismiss = { picking = false })
}
