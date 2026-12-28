package messaging.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.icu.text.BreakIterator
import android.media.ExifInterface
import android.util.Base64
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.delay
import messaging.client.*
import org.json.JSONObject

internal enum class Accent(val label: Int, val color: Color) {
    ORANGE(R.string.accent_orange, citrus),
    ROSE(R.string.accent_rose, Color(0xFFF3A6AE)),
    PLUM(R.string.accent_plum, Color(0xFFCDB4E8)),
    BLUE(R.string.accent_blue, Color(0xFF9CC6EA)),
    TEAL(R.string.accent_teal, Color(0xFF8FD0C2)),
    OLIVE(R.string.accent_olive, Color(0xFFC4CF7C)),
}

internal enum class Symbol(val label: Int, val path: String) {
    LEAF(R.string.symbol_leaf, "M5 20C5 10 11 4 20 4c0 9-5 15-13 14M5 20c2-6 6-9 10-11"),
    HOME(R.string.symbol_home, "M4 11l8-7 8 7v9H4zM10 20v-6h4v6"),
    WORK(R.string.symbol_work, "M3 8h18v11H3zM9 8V5h6v3M3 13h18"),
    STUDY(
        R.string.symbol_study,
        "M3 6c4-1 7 0 9 2 2-2 5-3 9-2v12c-4-1-7 0-9 2-2-2-5-3-9-2zM12 8v12",
    ),
    HEART(
        R.string.symbol_heart,
        "M12 20C5 15 3 12 3 8.5a4.5 4.5 0 0 1 9-1 4.5 4.5 0 0 1 9 1c0 3.5-2 6.5-9 11.5z",
    ),
    STAR(
        R.string.symbol_star,
        "M12 3l2.7 5.8 6.3.8-4.6 4.3 1.2 6.3L12 17l-5.6 3.2 1.2-6.3L3 9.6l6.3-.8z",
    ),
    MUSIC(
        R.string.symbol_music,
        "M9 18V5l11-2v13M9 18a3 2.5 0 1 1-6 0 3 2.5 0 0 1 6 0zM20 16a3 2.5 0 1 1-6 0 3 2.5 0 0 1 6 0z",
    ),
    TRAVEL(R.string.symbol_travel, "M3 13l18-9-6 17-4-7z"),
}

/**
 * How a profile looks to its owner. It has its own encrypted store beside the profile, so no
 * message, name card, transfer file or request can contain it. Erased with the profile.
 */
internal class Look(
    label: String = "",
    val accent: Accent = Accent.ORANGE,
    val symbol: Symbol? = null,
    val photo: ByteArray? = null,
    private val countsFor: String = "",
) {
    fun showsCounts(identity: String) = identity.isNotEmpty() && countsFor == identity

    val label = label.filterNot(Char::isISOControl).trim().clip(LABEL).trim()

    fun with(
        label: String = this.label,
        accent: Accent = this.accent,
        symbol: Symbol? = this.symbol,
        photo: ByteArray? = this.photo,
        countsFor: String = this.countsFor,
    ) = Look(label, accent, symbol, photo, countsFor)

    fun without() = with(photo = null)

    fun encode() =
        JSONObject()
            .put("label", label)
            .put("countsFor", countsFor)
            .put("accent", accent.name)
            .put("symbol", symbol?.name.orEmpty())
            .put("photo", photo?.let { Base64.encodeToString(it, Base64.NO_WRAP) }.orEmpty())
            .toString()
            .encodeToByteArray()

    companion object {
        const val LABEL = 24
        const val PHOTO = 48000

        // An unknown value falls back to the plain look. It never keeps a profile from opening.
        fun decode(bytes: ByteArray): Look {
            val data = runCatching { JSONObject(bytes.decodeToString()) }.getOrNull() ?: return Look()
            val photo =
                runCatching { Base64.decode(data.optString("photo"), Base64.DEFAULT) }.getOrNull()
            return Look(
                data.optString("label"),
                Accent.entries.firstOrNull { it.name == data.optString("accent") } ?: Accent.ORANGE,
                Symbol.entries.firstOrNull { it.name == data.optString("symbol") },
                photo?.takeIf { it.size in 1..PHOTO },
                data.optString("countsFor"),
            )
        }
    }
}

/** What a reader sees as one character. An emoji can be many code units. */
private fun characters(text: String): List<String> {
    val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
    val out = mutableListOf<String>()
    var start = iterator.first()
    while (true) {
        val end = iterator.next()
        if (end == BreakIterator.DONE) return out
        out.add(text.substring(start, end))
        start = end
    }
}

internal fun initials(name: String) = initials(name, ::characters)

/** At most [limit] code units, and never half a character. */
internal fun String.clip(limit: Int): String {
    if (length <= limit) return this
    val out = StringBuilder()
    for (c in characters(this)) {
        if (out.length + c.length > limit) break
        out.append(c)
    }
    return out.toString()
}

/** Draws the picture again, small and square. That drops its place and other metadata. */
internal fun shrinkPhoto(
    data: ByteArray,
    size: Int = 192,
    limit: Int = Look.PHOTO,
    qualities: List<Int> = listOf(85, 70, 50),
): ByteArray? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, options)
    if (options.outWidth !in 1..16000 || options.outHeight !in 1..16000) return null
    var sample = 1
    while (minOf(options.outWidth, options.outHeight) / sample > 768) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    val image = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
    val turn =
        runCatching {
                when (
                    ExifInterface(data.inputStream())
                        .getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL,
                        )
                ) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
            .getOrDefault(0f)
    val side = minOf(image.width, image.height)
    val scale = size.toFloat() / side
    val square =
        Bitmap.createBitmap(
            image,
            (image.width - side) / 2,
            (image.height - side) / 2,
            side,
            side,
            Matrix().apply {
                postScale(scale, scale)
                postRotate(turn)
            },
            true,
        )
    for (quality in qualities) {
        val out = ByteArrayOutputStream()
        square.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (out.size() <= limit) return out.toByteArray()
    }
    return null
}

/** Decorative. The name beside it says the same in words. */
@Composable
internal fun Portrait(name: String, look: Look, size: Int = 44) {
    val photo =
        remember(look) {
            look.photo?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
        }
    Surface(
        Modifier.size(size.dp).clearAndSetSemantics {},
        shape = CircleShape,
        color = look.accent.color,
        contentColor = ink,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (photo != null)
                // The accent stays visible as a ring.
                Surface(Modifier.fillMaxSize().padding((size / 18).coerceAtLeast(1).dp), CircleShape) {
                    Image(photo, null, contentScale = ContentScale.Crop)
                }
            else if (look.symbol != null)
                Icon(look.symbol.icon(), null, Modifier.size((size * .5).dp))
            else
                Text(
                    initials(name).ifEmpty { "+" },
                    fontSize = (size * .36).sp,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.SemiBold,
                )
        }
    }
}

@Composable
private fun Symbol.icon() =
    remember(this) {
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .addPath(
                addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }

internal fun Look.beside(name: String) = if (label.isEmpty()) name else "$name · $label"

/** Who messages go out as. The label is this device's own reminder and is never sent. */
@Composable
internal fun Sender(name: String, look: Look) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Portrait(name, look, 18)
        // Never cut. It says who a message goes out as, and both names have a limit.
        Text(
            stringResource(R.string.sender, look.beside(name)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .74f),
        )
    }
}

@Composable
internal fun ProfileCard(vm: ClientModel, row: ProfileRow, edit: () -> Unit) {
    val mine = row.id == vm.profile
    val name = row.label()
    val title = row.look.label.ifEmpty { name }
    OutlinedCard(
        Modifier.fillMaxWidth(),
        shape = shape,
        colors =
            CardDefaults.outlinedCardColors(
                containerColor =
                    if (mine) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surface
            ),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(mine, enabled = !vm.busy, role = Role.RadioButton) {
                    if (mine) vm.home() else vm.switchTo(row.id, null, row.identity)
                }
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Portrait(row.name, row.look)
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                if (row.look.label.isNotEmpty())
                    Small(stringResource(R.string.contacts_see, name))
                // A locked profile says nothing about itself before it is unlocked.
                if (!row.locked && row.name.isNotEmpty()) Small(row.facts(mine))
                if (mine)
                    Text(
                        stringResource(R.string.profile_open),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
            }
        }
        if (!row.unavailable && (row.locked || row.name.isNotEmpty()))
            Row(Modifier.fillMaxWidth()) {
                CardAction(R.string.show_qr, title, !vm.busy) { vm.share(row.id, row.identity) }
                if (!row.locked) CardAction(R.string.edit_look, title, !vm.busy, edit)
            }
    }
}

@Composable
private fun RowScope.CardAction(label: Int, of: String, enabled: Boolean, action: () -> Unit) {
    val text = stringResource(label)
    TextButton(
        action,
        Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "$text · $of" },
        enabled = enabled,
    ) {
        Text(text)
    }
}

// A code of a closed profile may have been used since that profile last asked. None can have been
// added, so its number is a limit. Only the open profile knows better.
@Composable
private fun ProfileRow.facts(mine: Boolean): String {
    val alerts = stringResource(if (alerts) R.string.fact_alerts_on else R.string.fact_alerts_off)
    val invites =
        when {
            invites == null -> stringResource(R.string.fact_unknown)
            invites == 0 -> stringResource(R.string.fact_no_invites)
            mine -> pluralStringResource(R.plurals.fact_invites, invites, invites)
            else -> pluralStringResource(R.plurals.fact_invites_up_to, invites, invites)
        }
    return listOfNotNull(alerts, quietLine(quiet), invites).joinToString(" · ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LookEditor(vm: ClientModel, row: ProfileRow, done: () -> Unit) {
    val scanner = LocalScanner.current
    // A photo is saved by itself and may arrive late. It must not undo words being typed.
    var draft by remember(row.id, row.identity) { mutableStateOf(row.look) }
    var label by remember(row.id, row.identity) { mutableStateOf(row.look.label) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Portrait(row.name, Look("", draft.accent, draft.symbol, row.look.photo), 72)
        Title(label.trim().ifEmpty { row.label() })
    }
    Small(stringResource(R.string.look_info, row.name))
    OutlinedTextField(
        label,
        { label = it.clip(Look.LABEL) },
        Modifier.fillMaxWidth(),
        singleLine = true,
        shape = shape,
        label = { Text(stringResource(R.string.look_label)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    Section(R.string.look_accent)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (accent in Accent.entries)
            Swatch(stringResource(accent.label), draft.accent == accent, row.name,
                Look("", accent, draft.symbol)) { draft = draft.with(accent = accent) }
    }
    Section(R.string.look_symbol)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (symbol in listOf(null) + Symbol.entries)
            Swatch(stringResource(symbol?.label ?: R.string.symbol_initials), draft.symbol == symbol,
                row.name, Look("", draft.accent, symbol)) { draft = draft.with(symbol = symbol) }
    }
    fun save(next: () -> Unit) {
        val wanted = draft
        val words = label
        vm.decorate(row.id, row.identity, next) { it.with(words, wanted.accent, wanted.symbol) }
    }
    // Picking a photo leaves the app, which may lock it. Keep the other choices first.
    Option(R.string.look_photo) { if (!vm.busy) save { scanner?.portrait(row.id, row.identity) } }
    if (row.look.photo != null)
        Option(R.string.look_photo_remove) { vm.removePhoto(row.id, row.identity) }
    if (vm.photoProblem) Text(stringResource(R.string.look_photo_bad), color = MaterialTheme.colorScheme.error)
    Primary(R.string.save, !vm.busy) { save(done) }
    TextButton(done) { Text(stringResource(R.string.profiles)) }
}

@Composable
private fun Swatch(name: String, chosen: Boolean, initials: String, look: Look, pick: () -> Unit) {
    Box(
        Modifier.size(52.dp)
            .border(2.dp, if (chosen) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
            .selectable(chosen, role = Role.RadioButton, onClick = pick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Portrait(initials, look, 40)
    }
}

/** One invitation of the open profile, as the person who scans it may see it. */
internal class Presented(
    val profile: String,
    val identity: String,
    val id: String,
    val code: String,
    val link: String,
    val uses: Int,
    val until: Long,
) {
    fun stillOpen(state: InboxView) =
        System.currentTimeMillis() < until &&
            state.identity == identity &&
            (state.requests.any { it.id == id && it.invite == code } ||
                state.invites.any { it.id == id && it.open })
}

/** The open profile's invitations. Nothing is created here before a tap. */
@Composable
internal fun ShareScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    Header(vm, stringResource(R.string.share_as, state.name))
    ScrollForm {
        SharedName(state.name)
        for (r in state.requests) {
            val code = r.invite ?: continue
            ShareRow(R.string.one_time_code, "", stringResource(R.string.invite_until, ctx.moment(r.expires))) {
                vm.present(r.id, code, r.route, 1, r.expires)
            }
        }
        for (i in state.invites) if (i.open)
            ShareRow(R.string.invite_unlabelled, i.label, i.status(ctx)) { vm.present(i) }
        Primary(R.string.new_one_time, !vm.busy) { vm.inviteOnce() }
        Secondary(R.string.new_reusable, !vm.busy) { vm.page(Page.INVITES) }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun ShareRow(fallback: Int, name: String, detail: String, open: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 52.dp).padding(vertical = 6.dp)
    ) {
        Text(name.ifEmpty { stringResource(fallback) }, fontWeight = FontWeight.SemiBold)
        Small(detail)
    }
}

/**
 * Replaces the whole inbox, so neither the screen nor an accessibility service gets anything else.
 * The code goes as soon as it was used, revoked or has expired.
 */
@Composable
internal fun PresentScreen(state: InboxView, item: Presented, done: () -> Unit) {
    val ctx = LocalContext.current
    var now by remember(item) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(item) {
        while (now < item.until) {
            delay((item.until - now).coerceIn(50, 60000))
            now = System.currentTimeMillis()
        }
    }
    val valid = item.stillOpen(state) && now < item.until
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (valid)
            Image(
                remember(item.link) { codeImage(item.link) },
                stringResource(R.string.qr_of, state.name),
                Modifier.widthIn(max = 380.dp).fillMaxWidth().aspectRatio(1f),
            )
        Text(
            state.name,
            Modifier.semantics { heading() },
            fontFamily = FontFamily.Serif,
            fontSize = 30.sp,
            lineHeight = 36.sp,
            textAlign = TextAlign.Center,
        )
        if (valid)
            Small(
                pluralStringResource(R.plurals.for_people, item.uses, item.uses) +
                    " · " +
                    stringResource(R.string.invite_until, ctx.moment(item.until))
            )
        else Text(stringResource(R.string.invite_over), textAlign = TextAlign.Center)
        Primary(R.string.done, action = done)
    }
}

internal class ProfileReplaced : Exception()

/** On [Delivery.worker]. Another profile may have taken the place of the one seen before. */
internal fun Delivery.requireSame(c: Context, profile: String, identity: String) {
    if (profile !in Profiles.list(c) || get(c, profile).identity != identity) throw ProfileReplaced()
}

internal fun Delivery.look(c: Context, profile: String) =
    runCatching { vault(c, profile, "look.").load()?.let(Look::decode) }.getOrNull() ?: Look()

/** On [Delivery.worker]. An erased profile must not get a file back. */
internal fun Delivery.saveLook(c: Context, profile: String, look: Look) {
    check(profile in Profiles.list(c))
    vault(c, profile, "look.").save(look.encode())
}
