package messaging.android

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import messaging.client.*

internal fun Context.shareInvitation(link: String) {
    val text = getString(R.string.link_text, getString(R.string.product_name), link)
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(intent, null))
}

/** Shown beside every outgoing code, where the profile in use is otherwise out of sight. */
@Composable
internal fun SharedName(name: String) {
    Text(stringResource(R.string.shared_name, name), fontWeight = FontWeight.SemiBold)
}

/** Reads a QR code from pixels in memory. Tries inverted colors too, as in dark themes. */
internal fun readCode(width: Int, height: Int, pixels: IntArray): String? {
    val source = RGBLuminanceSource(width, height, pixels)
    for (view in listOf(source, source.invert())) {
        try {
            val hints = mapOf(DecodeHintType.TRY_HARDER to true)
            return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(view)), hints).text
        } catch (_: ReaderException) {
            /* Try the other view. */
        }
    }
    return null
}

internal fun readCode(data: ByteArray): String? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, options)
    if (options.outWidth !in 1..16000 || options.outHeight !in 1..16000) return null
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / sample > 1600) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    options.inPreferredConfig = Bitmap.Config.ARGB_8888
    val image = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
    val pixels = IntArray(image.width * image.height)
    image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
    return readCode(image.width, image.height, pixels).also { image.recycle() }
}

/** Starts a scan. The activity owns it, so the result outlives this screen. */
internal interface Scanner {
    fun camera()

    fun picture()

    /** A photo for the look of [profile], as long as it is still [identity]. */
    fun portrait(profile: String, identity: String)

    /** A photo that profile may share with its contacts. */
    fun shared(profile: String, identity: String)
}

internal val LocalScanner = staticCompositionLocalOf<Scanner?> { null }

/** The system camera takes the picture, so this app never asks for camera access. */
@Composable
internal fun ScanOption(vm: ClientModel) {
    val scanner = LocalScanner.current
    HorizontalDivider()
    Option(R.string.scan_camera) { scanner?.camera() }
    Option(R.string.scan_picture) { scanner?.picture() }
    if (vm.scanProblem != 0)
        Text(stringResource(vm.scanProblem), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun ReviewScreen(vm: ClientModel, state: InboxView) {
    Header(vm, stringResource(R.string.review_invite))
    val item =
        state.pendingInvites.firstOrNull {
            it.code == vm.reviewing?.code && it.origin == vm.reviewing?.origin
        }
    if (item == null) {
        Small(stringResource(R.string.no_reviews))
        return
    }
    val chosen = state.relays.firstOrNull { it.selected }
    val service =
        if (item.origin.isEmpty()) chosen
        else state.relays.firstOrNull { sameService(it.origin, item.origin) }
    val address = item.origin.ifEmpty { chosen?.origin.orEmpty() }
    var moving by remember { mutableStateOf(false) }
    ScrollForm {
        Text(stringResource(R.string.review_intro))
        Fact(R.string.review_service, address)
        Fact(R.string.review_profile, state.name)
        when {
            // A typed code without a service keeps the existing first-use sign-up.
            service != null && (service.status == "active" || item.origin.isEmpty()) -> {
                Small(stringResource(R.string.review_hint))
                Primary(R.string.request, !vm.busy && !service.paused) {
                    vm.accept(item, service.origin)
                }
                if (service.paused) Small(stringResource(R.string.service_paused))
            }
            else -> {
                Small(stringResource(R.string.review_join))
                Primary(R.string.review_join_action, !vm.busy) {
                    vm.relayAddress = address
                    vm.sponsorID = ""
                    vm.page(Page.RELAYS)
                }
            }
        }
        Option(R.string.review_move) {
            moving = !moving
            vm.loadProfiles()
        }
        if (moving) {
            for (row in vm.profiles) if (row.id != vm.profile)
                TextButton({ vm.switchTo(row.id, item, row.identity) }, enabled = !vm.busy) {
                    Text(if (row.locked) row.label() else row.look.beside(row.label()))
                }
            if (vm.canAdd)
                TextButton({ vm.switchTo(null, item) }, enabled = !vm.busy) {
                    Text(stringResource(R.string.profile_new))
                }
        }
        Option(R.string.review_discard, true) {
            vm.runAction({ dropInvitation(item.code, item.origin) }) {
                if (vm.state?.pendingInvites.isNullOrEmpty()) vm.home()
                else vm.page(Page.PENDING)
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun Fact(label: Int, value: String) {
    Column {
        Small(stringResource(label))
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

internal fun Context.moment(time: Long) =
    DateUtils.formatDateTime(
        this,
        time,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )

private val spanLabels =
    listOf(R.string.span_15m, R.string.span_1h, R.string.span_1d, R.string.span_7d, R.string.span_30d)

@Composable
internal fun InvitesScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.runAction({ refreshInvitations() }) }
    Header(vm, stringResource(R.string.invites))
    val item = state.invites.firstOrNull { it.id == vm.inviteShown }
    ScrollForm {
        when {
            creating ->
                NewInvite(vm, state) { id ->
                    creating = false
                    if (id != null) vm.inviteShown = id
                }
            item != null -> InviteDetails(vm, state, item) { vm.inviteShown = "" }
            else -> {
                Small(stringResource(R.string.invites_intro))
                Primary(R.string.invite_create, !vm.busy) { creating = true }
                val clock = System.currentTimeMillis()
                val (active, ended) = state.invites.partition { it.active && it.until > clock }
                Section(R.string.invites_active)
                if (active.isEmpty()) Small(stringResource(R.string.invites_none))
                for (i in active) InviteRow(ctx, i) { vm.inviteShown = i.id }
                if (ended.isNotEmpty()) {
                    Section(R.string.invites_ended)
                    for (i in ended) InviteRow(ctx, i) { vm.inviteShown = i.id }
                }
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun InviteView.status(ctx: Context): String =
    when (state) {
        "creating" -> stringResource(R.string.invite_unconfirmed)
        "open" if until <= System.currentTimeMillis() -> stringResource(R.string.invite_expired)
        "open" ->
            pluralStringResource(R.plurals.invite_used, uses, used, uses) +
                " · " +
                stringResource(R.string.invite_until, ctx.moment(until))
        "used" -> stringResource(R.string.invite_full)
        "expired" -> stringResource(R.string.invite_expired)
        else -> stringResource(R.string.invite_revoked)
    }

@Composable
private fun InviteRow(ctx: Context, item: InviteView, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 8.dp)) {
        Text(
            item.label.ifEmpty { stringResource(R.string.invite_unlabelled) },
            fontWeight = FontWeight.SemiBold,
        )
        Small(item.status(ctx))
    }
}

@Composable
private fun InviteDetails(vm: ClientModel, state: InboxView, item: InviteView, done: () -> Unit) {
    val ctx = LocalContext.current
    var confirm by remember(item.id) { mutableStateOf(false) }
    Title(item.label.ifEmpty { stringResource(R.string.invite_unlabelled) })
    Small(item.status(ctx))
    if (item.open && clockUntil(item.until) < item.until) {
        val link = inviteLink(item.origin, item.code)
        CodeImage(link, true)
        SelectionContainer {
            Text(prettyCode(item.code), fontFamily = FontFamily.Monospace, fontSize = 19.sp)
        }
        Small(item.origin)
        SharedName(state.name)
        Secondary(R.string.show_code_only) { vm.present(item) }
        Primary(R.string.invite_link) {
            vm.whileOffered(item.id, item.code, item.origin, item.until, ctx::shareInvitation)
        }
        Secondary(R.string.copy_code) {
            vm.whileOffered(item.id, item.code, item.origin, item.until) {
                ctx.copyLabel(item.code)
                Toast.makeText(ctx, R.string.copied, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val guests = state.chats.count { it.through(item.id) }
    if (guests > 0)
        TextButton({ vm.showGuests(item.id, item.label) }) {
            Text(stringResource(R.string.invite_guests, guests))
        }
    if (item.active && item.until > System.currentTimeMillis())
        Option(R.string.invite_revoke, true) { confirm = true }
    TextButton(done) { Text(stringResource(R.string.invites)) }
    if (confirm)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.invite_revoke)) },
            text = { Text(stringResource(R.string.invite_revoke_info)) },
            confirmButton = {
                TextButton({
                    confirm = false
                    vm.runAction({ revokeInvitation(item.id) }, done)
                }) {
                    Text(stringResource(R.string.invite_revoke))
                }
            },
            dismissButton = {
                TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
}

@Composable
private fun NewInvite(vm: ClientModel, state: InboxView, done: (String?) -> Unit) {
    var label by remember { mutableStateOf("") }
    var uses by remember { mutableIntStateOf(5) }
    var span by remember { mutableIntStateOf(2) }
    OutlinedTextField(
        label,
        { if (it.length <= 40) label = it },
        Modifier.fillMaxWidth(),
        singleLine = true,
        shape = shape,
        label = { Text(stringResource(R.string.invite_label)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    Section(R.string.invite_uses)
    Choices(inviteUses.map { it.toString() }, inviteUses.indexOf(uses)) { uses = inviteUses[it] }
    Section(R.string.invite_expiry)
    Choices(spanLabels.map { stringResource(it) }, span) { span = it }
    Small(stringResource(R.string.invite_create_hint))
    SharedName(state.name)
    Primary(R.string.invite_create, !vm.busy) {
        var made = ""
        vm.runAction({ made = createInvitation(label, uses, inviteSeconds[span]) }) { done(made) }
    }
    TextButton({ done(null) }) { Text(stringResource(R.string.cancel)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { n, text ->
            FilterChip(selected == n, { choose(n) }, { Text(text) })
        }
    }
}

@Composable
internal fun ProfileRow.label() =
    when {
        unavailable -> stringResource(R.string.profile_unavailable)
        locked -> stringResource(R.string.profile_locked)
        name.isEmpty() -> stringResource(R.string.profile_unnamed)
        else -> name
    }

@Composable
internal fun ProfileReturn(vm: ClientModel) {
    LaunchedEffect(vm.profile) { vm.loadProfiles() }
    for (row in vm.profiles) if (row.id != vm.profile)
        TextButton(
            { vm.switchTo(row.id, vm.state?.pendingInvites?.firstOrNull(), row.identity) },
            enabled = !vm.busy,
        ) {
            Text(stringResource(R.string.profile_back, row.look.label.ifEmpty { row.label() }))
        }
    if (vm.profiles.size < 2) return
    var confirm by remember(vm.profile) { mutableStateOf(false) }
    TextButton({ confirm = true }, enabled = !vm.busy) {
        Text(stringResource(R.string.setup_discard), color = MaterialTheme.colorScheme.error)
    }
    if (confirm)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.setup_discard)) },
            text = { Text(stringResource(R.string.setup_discard_info)) },
            confirmButton = {
                TextButton({
                    confirm = false
                    vm.removeProfile(false)
                }) {
                    Text(stringResource(R.string.setup_discard))
                }
            },
            dismissButton = {
                TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
}

/** These counts come from the last local snapshot. Opening this view never polls another service. */
@Composable
private fun ProfileOverview(vm: ClientModel, state: InboxView) {
    Section(R.string.profile_overview)
    val identity = state.identity
    val included = vm.look.showsCounts(identity)
    Row(
        Modifier.fillMaxWidth().toggleable(included, enabled = !vm.busy, role = Role.Switch) { show ->
            vm.decorate(vm.profile, identity) { it.with(countsFor = if (show) identity else "") }
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.profile_counts_enable, state.name), Modifier.weight(1f))
        Switch(included, null, enabled = !vm.busy)
    }
    Small(stringResource(R.string.profile_counts_info))
    for (row in vm.profiles) {
        val pending = row.pendingCount ?: continue
        if (row.locked || row.unavailable || !row.look.showsCounts(row.identity)) continue
        val mine = row.id == vm.profile
        if (mine && (row.identity != identity || !vm.look.showsCounts(identity))) continue
        TextButton(
            { if (mine) vm.home() else vm.switchTo(row.id, null, row.identity) },
            enabled = !vm.busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.profile_counts, row.look.beside(row.name), row.unread, pending))
        }
    }
    HorizontalDivider()
}

@Composable
internal fun ProfilesScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    LaunchedEffect(vm.profile, state.revision) { vm.loadProfiles() }
    var removing by remember(vm.profile) { mutableStateOf(false) }
    var typed by remember(vm.profile) { mutableStateOf("") }
    val editing = vm.profiles.firstOrNull { it.id == vm.styling && !it.locked && !it.unavailable }
    Header(vm, stringResource(if (editing == null) R.string.profiles else R.string.edit_look))
    if (editing != null) {
        ScrollForm { LookEditor(vm, editing) { vm.styling = "" } }
        return
    }
    ScrollForm {
        if (vm.foreground && state.access == Access.NORMAL && state.identity.isNotEmpty() && !vm.locked)
            ProfileOverview(vm, state)
        for (row in vm.profiles) ProfileCard(vm, row) { vm.styling = row.id }
        Small(stringResource(R.string.profiles_intro))
        if (vm.canAdd) Primary(R.string.profile_new, !vm.busy) { vm.switchTo(null) }
        else if (vm.profiles.isNotEmpty()) Small(stringResource(R.string.profiles_full))
        HorizontalDivider()
        Option(R.string.profile_remove, true) { removing = !removing }
        if (removing) {
            Small(stringResource(R.string.profile_remove_info))
            OutlinedTextField(
                typed,
                { typed = it.take(40) },
                Modifier.fillMaxWidth(),
                singleLine = true,
                shape = shape,
                label = { Text(state.name) },
            )
            if (vm.unrevoked.isEmpty())
                Secondary(R.string.profile_erase, !vm.busy && typed.trim() == state.name) {
                    vm.removeProfile(false)
                }
            else {
                Text(
                    pluralStringResource(
                        R.plurals.profile_unrevoked,
                        vm.unrevoked.size,
                        vm.unrevoked.size,
                        ctx.moment(vm.unrevoked.max()),
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
                Primary(R.string.profile_retry, !vm.busy) { vm.removeProfile(false) }
                Secondary(R.string.profile_erase_anyway, !vm.busy) { vm.removeProfile(true) }
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

/** This profile's own words about a contact. The client keeps them out of everything it sends. */
@Composable
internal fun PrivateNote(vm: ClientModel, c: Chat) {
    var editing by remember(c.id) { mutableStateOf(false) }
    var text by remember(c.id, c.note) { mutableStateOf(c.note) }
    if (!editing) {
        if (c.note.isNotEmpty()) {
            Small(stringResource(R.string.note))
            Text(c.note)
        }
        Option(if (c.note.isEmpty()) R.string.note_add else R.string.note_edit) { editing = true }
        return
    }
    OutlinedTextField(
        text,
        { text = it.take(2000) },
        Modifier.fillMaxWidth(),
        minLines = 3,
        shape = shape,
        label = { Text(stringResource(R.string.note)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
    Small(stringResource(R.string.note_hint))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
            {
                val value = text
                vm.runAction({ note(c.id, value) }) { editing = false }
            },
            enabled = !vm.busy,
        ) {
            Text(stringResource(R.string.save))
        }
        TextButton({
            text = c.note
            editing = false
        }) {
            Text(stringResource(R.string.cancel))
        }
    }
}
