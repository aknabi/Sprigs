package messaging.android

import android.app.TimePickerDialog
import android.graphics.BitmapFactory
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import messaging.client.*
import messaging.client.Card

// The open profile itself: quiet time, the name and photo it shares, and what is stored.

/** Says itself again to a screen reader when it changes. */
@Composable
private fun Said(text: Int) {
    Text(
        stringResource(text),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun Fact(label: Int, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Small(stringResource(label), Modifier.weight(1f))
        Text(value, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
    }
}

/** The photo a contact shared and this reader accepted. Its size was checked when it arrived. */
@Composable
internal fun rememberPhoto(photo: String) =
    remember(photo) {
        runCatching {
                android.util.Base64.decode(photo, android.util.Base64.DEFAULT).let {
                    BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap()
                }
            }
            .getOrNull()
    }

// Quiet time

private fun timed(minutes: Int): Date =
    // Any day without a clock change will do. Only the hour and minute count.
    Calendar.getInstance().apply { set(2024, 0, 1, minutes / 60, minutes % 60, 0) }.time

/** Null while it isn't quiet. */
internal fun android.content.Context.quietText(
    quiet: Quiet,
    now: Long = System.currentTimeMillis(),
): String? {
    val end = quiet.until(now)
    return when {
        end == 0L -> null
        end == Long.MAX_VALUE -> getString(R.string.quiet_open)
        else ->
            getString(
                R.string.quiet_until,
                if (end - now < 86400000) DateFormat.getTimeFormat(this).format(Date(end))
                else moment(end),
            )
    }
}

/** Asked again now and then, because quiet time begins and ends by itself. */
@Composable
internal fun quietLine(quiet: Quiet): String? {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(quiet) {
        now = System.currentTimeMillis()
        // Without any plan nothing can change by itself.
        while (quiet != Quiet()) {
            delay(20000)
            now = System.currentTimeMillis()
        }
    }
    return LocalContext.current.quietText(quiet, now)
}

private fun dayName(day: Int, style: TextStyle) =
    DayOfWeek.of(day + 1).getDisplayName(style, Locale.getDefault())

@Composable
private fun QuietPlan.whichDays() =
    if (days.size == 7) stringResource(R.string.quiet_daily)
    else days.sorted().joinToString(", ") { dayName(it, TextStyle.SHORT) }

@Composable
internal fun QuietScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    val clock = DateFormat.getTimeFormat(ctx)
    // The one being edited and what it started from, which is null for a new one.
    var editing by remember { mutableStateOf<Pair<QuietPlan?, QuietPlan>?>(null) }
    Header(vm, stringResource(R.string.quiet_title))
    fun change(done: () -> Unit = {}, next: (Quiet) -> Quiet?) =
        vm.runAction({ changeQuiet(next) }, done)
    val draft = editing
    if (draft != null) {
        val known = draft.first
        PlanEditor(
            draft.second,
            known != null,
            !vm.busy,
            edit = { editing = known to it },
            cancel = { editing = null },
        ) { plan ->
            change({ editing = null }) { quiet ->
                val plans = quiet.schedule.toMutableList()
                // One that was changed elsewhere meanwhile stays as it is.
                val at = if (known == null) plans.size else plans.indexOf(known)
                if (at < 0 || at >= QUIET_PLANS) null
                else {
                    if (known != null) plans.removeAt(at)
                    if (plan != null) plans.add(at, plan)
                    quiet.with(plans)
                }
            }
        }
        return
    }
    ScrollForm {
        val now = quietLine(state.quiet)
        Text(
            now ?: stringResource(R.string.quiet_none),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            fontWeight = FontWeight.SemiBold,
        )
        if (now != null)
            Primary(R.string.quiet_end, !vm.busy) { change { it.end(System.currentTimeMillis()) } }
        Small(stringResource(R.string.quiet_info))
        Section(R.string.quiet_now)
        for ((label, hours) in
            listOf(
                R.string.quiet_1 to 1,
                R.string.quiet_4 to 4,
                R.string.quiet_12 to 12,
                R.string.quiet_manual to null,
            )) Option(label) { change { it.start(hours, System.currentTimeMillis()) } }
        Section(R.string.quiet_weekly)
        for (plan in state.quiet.schedule)
            Column(
                Modifier.fillMaxWidth()
                    .clickable { editing = plan to plan }
                    .heightIn(min = 52.dp)
                    .padding(vertical = 6.dp)
            ) {
                Text(
                    clock.format(timed(plan.from)) + " – " + clock.format(timed(plan.to)),
                    fontWeight = FontWeight.SemiBold,
                )
                val off = if (plan.on) "" else " · " + stringResource(R.string.quiet_off)
                Small(plan.whichDays() + off)
            }
        if (state.quiet.schedule.size < QUIET_PLANS)
            Option(R.string.quiet_add) { editing = null to QuietPlan((0..6).toList()) }
        Small(stringResource(R.string.quiet_after))
    }
}

@Composable
private fun PlanEditor(
    plan: QuietPlan,
    known: Boolean,
    ready: Boolean,
    edit: (QuietPlan) -> Unit,
    cancel: () -> Unit,
    done: (QuietPlan?) -> Unit,
) {
    val ctx = LocalContext.current
    val clock = DateFormat.getTimeFormat(ctx)
    ScrollForm {
        for ((label, value) in listOf(R.string.quiet_from to plan.from, R.string.quiet_to to plan.to))
            Row(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button) {
                        TimePickerDialog(
                                ctx,
                                { _, hour, minute ->
                                    val at = hour * 60 + minute
                                    edit(
                                        if (label == R.string.quiet_from) plan.copy(from = at)
                                        else plan.copy(to = at)
                                    )
                                },
                                value / 60,
                                value % 60,
                                DateFormat.is24HourFormat(ctx),
                            )
                            .show()
                    }
                    .heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(label), Modifier.weight(1f))
                Text(clock.format(timed(value)), fontWeight = FontWeight.SemiBold)
            }
        if (plan.to == plan.from) Small(stringResource(R.string.quiet_day_long))
        else if (plan.to < plan.from) Small(stringResource(R.string.quiet_next_day))
        Section(R.string.quiet_days)
        for (day in 0..6) {
            Choice(dayName(day, TextStyle.FULL), day in plan.days) { on ->
                edit(plan.copy(days = if (on) plan.days + day else plan.days - day))
            }
        }
        Choice(stringResource(R.string.quiet_on), plan.on) { edit(plan.copy(on = it)) }
        Primary(R.string.save, ready && plan.valid) { done(plan) }
        if (known) Option(R.string.quiet_delete, true) { if (ready) done(null) }
        TextButton(cancel) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun Choice(label: String, on: Boolean, detail: String = "", change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(on, role = Role.Checkbox, onValueChange = change)
            .heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(on, null)
        Column(Modifier.weight(1f)) {
            Text(label)
            if (detail.isNotEmpty()) Small(detail)
        }
    }
}

// Name and photo

/** What is being edited. It outlives the lock that choosing a photo can cause, in memory only. */
internal class CardDraft(val profile: String, val identity: String, val was: Card) {
    var name by mutableStateOf(was.name)
    var photo by mutableStateOf(was.photo)
    var reading by mutableStateOf(false)
    var broken by mutableStateOf(false)
    /** Another choice was saved since an earlier draft. That one stands. */
    var changed by mutableStateOf(false)

    val valid
        get() = Card.validName(name.trim())
}

internal val InboxView.card
    get() = Card(name, photo)

@Composable
internal fun IdentityScreen(vm: ClientModel, state: InboxView) {
    val scanner = LocalScanner.current
    Header(vm, stringResource(R.string.identity_title))
    LaunchedEffect(vm.profile, state.identity) { vm.editCard() }
    val draft = vm.card ?: return
    ScrollForm {
        if (draft.changed) Said(R.string.identity_changed)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Avatar(draft.name.trim(), 72, photo = draft.photo)
            Title(draft.name.trim())
        }
        OutlinedTextField(
            draft.name,
            { draft.name = it.clip(40) },
            Modifier.fillMaxWidth(),
            singleLine = true,
            shape = shape,
            label = { Text(stringResource(R.string.your_name)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
        )
        if (draft.name.isNotBlank() && !draft.valid) Small(stringResource(R.string.identity_bad))
        Option(R.string.identity_photo) {
            if (!vm.busy) scanner?.shared(draft.profile, draft.identity)
        }
        if (draft.photo.isNotEmpty() || draft.reading)
            Option(R.string.identity_photo_remove) { vm.dropCardPhoto() }
        if (draft.broken)
            Text(stringResource(R.string.look_photo_bad), color = MaterialTheme.colorScheme.error)
        if (draft.reading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Small(stringResource(R.string.identity_info))
        Primary(R.string.save, !vm.busy && draft.valid && !draft.reading) { vm.saveCard(draft) }
        HorizontalDivider()
        Option(R.string.identity_send) { vm.page(Page.SEND_CARD) }
        Option(R.string.identity_history) { vm.page(Page.NAME_HISTORY) }
    }
}

/** Everyone decides separately. Nobody is chosen beforehand. */
@Composable
internal fun SendCardScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    // What is on the screen. If it no longer is what would be sent, its reader looks again.
    var shown by remember(vm.profile) { mutableStateOf(state.card) }
    var chosen by remember(vm.profile) { mutableStateOf(setOf<String>()) }
    var changed by remember(vm.profile) { mutableStateOf(false) }
    val target = vm.cardTarget
    val people = state.chats.filter {
        !it.group && !it.closed && !it.replacing &&
            (target == null || (it.id == target && !it.deliveryPaused))
    }
    Header(vm, stringResource(R.string.identity_send))
    ScrollForm {
        if (changed) Said(R.string.send_changed)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Avatar(shown.name, 56, photo = shown.photo)
            Column {
                Text(shown.name, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                Small(
                    stringResource(
                        if (shown.photo.isEmpty()) R.string.send_no_photo else R.string.send_photo
                    )
                )
            }
        }
        Small(stringResource(R.string.send_info))
        if (people.isEmpty()) Small(stringResource(R.string.send_nobody))
        for (c in people) {
            val told = c.told
            val what =
                when {
                    told == null -> ""
                    told.photo -> stringResource(R.string.send_with_photo, told.name)
                    else -> told.name
                }
            Choice(
                c.called,
                c.id in chosen,
                when {
                    told == null -> stringResource(R.string.send_known, c.knows)
                    told.waits -> stringResource(R.string.send_waits, what)
                    else -> stringResource(R.string.send_sent, ctx.moment(told.at), what)
                },
            ) { on ->
                chosen = if (on) chosen + c.id else chosen - c.id
            }
        }
        Button(
            {
                val card = shown
                val ids = chosen
                var sent = false
                vm.runAction({ sent = shareCard(ids, card) }) {
                    changed = !sent
                    chosen = emptySet()
                    vm.state?.let { shown = it.card }
                }
            },
            Modifier.fillMaxWidth().heightIn(min = 52.dp),
            enabled = chosen.isNotEmpty() && !vm.busy && chosen.all { id -> people.any { it.id == id } },
            shape = shape,
            colors = ButtonDefaults.buttonColors(containerColor = citrus, contentColor = ink),
        ) {
            Text(stringResource(R.string.send_to, chosen.size), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun ContactHistory(contact: Chat) {
    if (contact.acceptedHistory.isEmpty()) return
    var showing by remember(contact.id) { mutableStateOf(false) }
    val ctx = LocalContext.current
    Option(R.string.contact_changes) { showing = !showing }
    if (showing) {
        Small(stringResource(R.string.history_info))
        for (item in contact.acceptedHistory) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(item.words(contact.called))
                Small(ctx.moment(item.at))
            }
        }
    }
}

@Composable
internal fun NameHistoryScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    Header(vm, stringResource(R.string.identity_history))
    ScrollForm {
        Small(stringResource(R.string.history_info))
        if (state.history.isEmpty()) Small(stringResource(R.string.history_empty))
        for ((who, item) in state.history)
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(item.words(who.orEmpty()))
                Small(ctx.moment(item.at))
            }
        if (state.history.isNotEmpty())
            Option(R.string.history_clear, true) { if (!vm.busy) vm.runAction({ clearNames() }) }
    }
}

@Composable
private fun NameChange.words(who: String) =
    when (kind) {
        NameChange.NAME -> stringResource(R.string.history_name, from, to)
        NameChange.PHOTO ->
            stringResource(if (photo) R.string.history_photo else R.string.history_no_photo)
        NameChange.SENT ->
            stringResource(
                if (photo) R.string.history_sent_photo else R.string.history_sent,
                to,
                count,
            )
        NameChange.CONTACT -> "$who: $from → $to"
        else ->
            "$who: " +
                stringResource(
                    if (photo) R.string.history_their_photo else R.string.history_their_no_photo
                )
    }

/** A new name or photo shows only after its reader agrees. Neither proves anything. */
@Composable
internal fun CardScreen(vm: ClientModel, state: InboxView) {
    Header(vm, stringResource(R.string.card_title))
    val c = vm.current
    val card = vm.offered
    if (c == null || card == null) {
        Small(stringResource(R.string.pending_nothing))
        return
    }
    val photo = if (card.nameOnly) c.photo else card.photo
    val same =
        state.chats.firstOrNull { other ->
            !other.group &&
                other.id != c.id &&
                listOf(other.nick, other.name).any { it.isNotEmpty() && Card.same(it, card.name) }
        }
    ScrollForm {
        if (vm.newerCard) Said(R.string.card_newer)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Avatar(card.name, 72, photo = photo)
            Column {
                Title(card.name)
                Small(
                    if (card.name == c.name) stringResource(R.string.card_same)
                    else stringResource(R.string.card_until_now, c.name)
                )
            }
        }
        if (photo != c.photo)
            Text(
                stringResource(
                    if (photo.isEmpty()) R.string.card_photo_gone else R.string.card_photo_new
                )
            )
        if (same != null)
            Text(
                stringResource(R.string.card_taken, same.called),
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.SemiBold,
            )
        Small(stringResource(R.string.card_info))
        Primary(R.string.card_use, !vm.busy) { vm.answerCard(c.id, card, true) }
        Secondary(R.string.card_keep, !vm.busy) { vm.answerCard(c.id, card, false) }
    }
}

// Privacy and storage. Read from this profile. Nothing is asked elsewhere.

@Composable
internal fun PrivacyScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    var storage by remember(vm.profile) { mutableStateOf<Storage?>(null) }
    var clearing by remember(vm.profile) { mutableStateOf<Chat?>(null) }
    var changed by remember(vm.profile) { mutableStateOf(false) }
    LaunchedEffect(vm.profile, state.revision) { storage = vm.storage() }
    val people = state.chats.filter { !it.group && !it.closed }
    Header(vm, stringResource(R.string.privacy_title))
    ScrollForm {
        Small(stringResource(R.string.pending_for, state.name))
        Section(R.string.privacy_contacts)
        Fact(R.string.your_name, state.name)
        val told = people.filter { it.told?.photo == true }
        val waits = told.count { it.told?.waits == true }
        Fact(
            R.string.privacy_photo,
            when {
                state.photo.isEmpty() -> stringResource(R.string.privacy_photo_none)
                told.isEmpty() -> stringResource(R.string.privacy_photo_unsent)
                else ->
                    listOfNotNull(
                            (told.size - waits).takeIf { it > 0 }?.let {
                                stringResource(R.string.privacy_photo_sent, it)
                            },
                            waits.takeIf { it > 0 }?.let {
                                stringResource(R.string.privacy_photo_waits, it)
                            },
                        )
                        .joinToString(" · ")
            },
        )
        Fact(R.string.privacy_receipts, stringResource(R.string.privacy_never))
        Option(R.string.identity_edit) { vm.page(Page.IDENTITY) }
        Section(R.string.privacy_service)
        Small(
            stringResource(
                R.string.privacy_service_info,
                state.relays.firstOrNull { it.selected }?.origin.orEmpty(),
            )
        )
        Fact(
            R.string.privacy_alerts,
            stringResource(
                if (Delivery.enabled(ctx)) R.string.fact_alerts_on else R.string.fact_alerts_off
            ),
        )
        Fact(R.string.privacy_open_invites, state.activeInvites().toString())
        Option(R.string.relays) {
            vm.sponsorID = ""
            vm.page(Page.RELAYS)
        }
        Section(R.string.privacy_here)
        Small(stringResource(R.string.privacy_here_info))
        Fact(
            R.string.privacy_picture,
            stringResource(
                if (vm.look.photo == null) R.string.privacy_picture_none else R.string.privacy_picture_own
            ),
        )
        Option(R.string.identity_history) { vm.page(Page.NAME_HISTORY) }
        Section(R.string.privacy_storage)
        if (changed) Said(R.string.privacy_changed)
        val sizes = storage
        if (sizes == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            // Hidden chats are left out without a word, as everywhere in this inbox.
            Fact(R.string.privacy_total, Formatter.formatShortFileSize(ctx, sizes.total.toLong()))
            Fact(R.string.privacy_people, people.size.toString())
            for (item in sizes.chats.filter { it.messages > 0 }.take(8)) {
                val c = state.chats.firstOrNull { it.id == item.id } ?: continue
                Column(
                    Modifier.fillMaxWidth()
                        .clickable {
                            changed = false
                            clearing = c
                        }
                        .heightIn(min = 52.dp)
                        .padding(vertical = 6.dp)
                ) {
                    Text(c.called, fontWeight = FontWeight.SemiBold)
                    Small(
                        stringResource(
                            R.string.privacy_chat,
                            item.messages,
                            Formatter.formatShortFileSize(ctx, item.bytes.toLong()),
                        )
                    )
                }
            }
        }
        if (sizes != null && (sizes.kept > 0 || sizes.written > 0)) {
            Fact(
                R.string.voice_kept_here,
                "${sizes.kept} · " + Formatter.formatShortFileSize(ctx, sizes.keptBytes),
            )
            Fact(R.string.voice_written, sizes.written.toString())
            if (sizes.written > 0)
                Option(R.string.voice_forget_all, true) {
                    if (!vm.busy) vm.runAction({ forgetWords() })
                }
        }
        VoiceCleanup(vm, state)
        Small(stringResource(R.string.privacy_files))
    }
    clearing?.let { c ->
        // Exactly what this dialog counts. A message that came since isn't one of these.
        val seen = remember(c) { c.topics.flatMap { it.posts }.map { it.id }.toSet() }
        AlertDialog(
            onDismissRequest = { clearing = null },
            title = { Text(c.called) },
            text = { Text(stringResource(R.string.privacy_clear_info, seen.size)) },
            confirmButton = {
                TextButton(
                    {
                        clearing = null
                        var done = false
                        vm.runAction({ done = clearChat(c.id, seen) }) { changed = !done }
                    },
                    enabled = !vm.busy,
                ) {
                    Text(stringResource(R.string.privacy_clear), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton({ clearing = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
