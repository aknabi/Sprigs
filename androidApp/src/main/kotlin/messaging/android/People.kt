package messaging.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import messaging.client.*

/**
 * The time, read again when [until] passes, so an open screen stops offering a code at its end. The
 * service's last "open" can be older than that.
 */
@Composable
internal fun clockUntil(until: Long): Long {
    var now by remember(until) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(until) {
        while (now < until) {
            delay((until - now).coerceIn(50L, 60000L))
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** What needs the reader, by name where there is one. */
@Composable
internal fun Pending.names() =
    review.map { stringResource(R.string.review_invite) } +
        checks.map { it.name } +
        (groups + cards).map { it.called } +
        if (messages > 0) listOf(stringResource(R.string.first_contacts)) else emptyList()

/** One list for everything of this profile that isn't a chat yet. */
@Composable
internal fun PendingScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    val ends = state.invites.filter { it.active }.map { it.until } + state.requests.map { it.expires }
    val current = System.currentTimeMillis()
    val now = clockUntil(ends.filter { it > current }.minOrNull() ?: 0)
    val list = state.pending(maxOf(now, current))
    Header(vm, stringResource(R.string.pending_title))
    ScrollForm {
        Small(stringResource(R.string.pending_for, state.name))
        Section(R.string.pending_todo)
        if (list.todo == 0) Small(stringResource(R.string.pending_nothing))
        if (list.messages > 0)
            Entry(
                stringResource(R.string.first_contacts) + " · " + list.messages,
                stringResource(R.string.pending_handle),
            ) {
                vm.page(Page.FIRST_CONTACTS)
            }
        for (item in list.review)
            Entry(stringResource(R.string.review_invite), stringResource(R.string.pending_review)) {
                vm.page(Page.REVIEW)
                vm.reviewing = item
            }
        for (r in list.checks)
            Entry(
                r.name,
                listOfNotNull(
                        stringResource(R.string.pending_check),
                        r.via?.ifEmpty { null },
                    )
                    .joinToString(" · "),
                r.name,
            ) {
                vm.request(r.id)
            }
        for (c in list.groups)
            Entry(c.name, stringResource(R.string.group_invite), c.name) { vm.open(c) }
        for (c in list.cards)
            Entry(c.called, stringResource(R.string.pending_card), c.called, c.photo) {
                vm.reviewCard(c)
            }
        if (list.waiting.isNotEmpty() || list.waitingGroups.isNotEmpty())
            Section(R.string.pending_waiting)
        for (r in list.waiting)
            Entry(
                r.name.ifEmpty { stringResource(R.string.pending_sent) },
                stringResource(
                    if (r.name.isEmpty()) R.string.pending_answer else R.string.pending_accepted
                ),
                r.name,
            ) {
                vm.request(r.id)
            }
        for (c in list.waitingGroups)
            Entry(c.name, stringResource(R.string.mls_wait), c.name) { vm.open(c) }
        if (list.codes.isNotEmpty() || list.invites.isNotEmpty()) Section(R.string.invites_active)
        for (r in list.codes)
            Entry(
                stringResource(R.string.one_time_code),
                stringResource(R.string.invite_until, ctx.moment(r.expires)),
            ) {
                vm.request(r.id)
            }
        for (i in list.invites) InviteEntry(vm, i)
        if (list.expired.isNotEmpty() || list.ended.isNotEmpty()) Section(R.string.invites_ended)
        // Nothing to clear by hand. The client drops each one when its service has confirmed that
        // nobody used it in time.
        for (r in list.expired)
            Entry(
                r.name.ifEmpty { stringResource(R.string.one_time_code) },
                stringResource(
                    if (r.phase == Phase.CLOSED) R.string.closed else R.string.pending_expired
                ),
            ) {
                vm.request(r.id)
            }
        for (i in list.ended) InviteEntry(vm, i)
        Option(R.string.invites) { vm.page(Page.INVITES) }
    }
}

@Composable
private fun InviteEntry(vm: ClientModel, item: InviteView) {
    Entry(
        item.label.ifEmpty { stringResource(R.string.invite_unlabelled) },
        item.status(LocalContext.current),
    ) {
        vm.page(Page.INVITES)
        vm.inviteShown = item.id
    }
}

@Composable
private fun Entry(
    title: String,
    detail: String,
    face: String = "",
    photo: String = "",
    open: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (face.isNotEmpty()) Avatar(face, 40, photo)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Small(detail)
        }
    }
}

/** What this profile knows about a contact. All of it stays on this device. */
@Composable
internal fun ContactFacts(vm: ClientModel, state: InboxView, c: Chat) {
    val ctx = LocalContext.current
    if (c.nick.isNotEmpty()) Small(stringResource(R.string.contact_calls, c.name))
    if (!c.local) return
    if (c.offered != null) Option(R.string.card_review) { vm.reviewCard(c) }
    val unknown = stringResource(R.string.contact_unknown)
    Known(R.string.contact_added, if (c.added > 0) ctx.moment(c.added) else unknown)
    Known(
        R.string.contact_through,
        when (c.source) {
            Source.CODE -> stringResource(R.string.source_code)
            Source.JOINED -> stringResource(R.string.source_joined)
            Source.HANDLE -> stringResource(R.string.source_handle)
            Source.INVITE ->
                if (c.via.isNullOrEmpty()) stringResource(R.string.source_invite)
                else stringResource(R.string.source_label, c.via!!)
            Source.UNKNOWN -> unknown
        },
    )
    Known(
        R.string.safety_code,
        if (c.approvedAt > 0) stringResource(R.string.contact_accepted, ctx.moment(c.approvedAt))
        else stringResource(R.string.contact_accepted_once),
    )
    // Only chats of this same inbox count. A hidden one is never hinted at.
    val same = state.chats.count { it.through(c.inviteId) }
    if (same > 1)
        TextButton({ vm.showGuests(c.inviteId!!, c.via.orEmpty()) }) {
            Text(stringResource(R.string.contact_same, same))
        }
}

@Composable
private fun Known(label: Int, value: String) {
    Column {
        Small(stringResource(label))
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

/** Never infer an individual from a shared link, or from the label alone. */
internal fun InboxView.nicknameHint(c: Chat): String? {
    if (access != Access.NORMAL || !c.local || c.hidden || c.group ||
        c.source != Source.INVITE || c.nick.isNotEmpty()) return null
    val invite = invites.singleOrNull { it.id == c.inviteId && it.origin == c.origin } ?: return null
    return invite.label.takeIf {
        invite.uses == 1 && it.isNotBlank() && it == c.via && it.length <= MAX_NICKNAME
    }
}

@Composable
internal fun Nickname(vm: ClientModel, c: Chat) {
    var editing by remember(c.id) { mutableStateOf(false) }
    var text by remember(c.id, c.nick) { mutableStateOf(c.nick) }
    if (!editing) {
        Option(if (c.nick.isEmpty()) R.string.nick_add else R.string.nick_edit) { editing = true }
        return
    }
    OutlinedTextField(
        text,
        { text = it.clip(MAX_NICKNAME) },
        Modifier.fillMaxWidth(),
        singleLine = true,
        shape = shape,
        label = { Text(stringResource(R.string.nick)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
    )
    Small(stringResource(R.string.nick_hint))
    if (text.isEmpty()) vm.state?.nicknameHint(c)?.let { hint ->
        TextButton({ text = hint }) { Text(stringResource(R.string.nickname_hint_label, hint)) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(
            {
                val value = text
                vm.runAction({ nickname(c.id, value) }) { editing = false }
            },
            enabled = !vm.busy,
        ) {
            Text(stringResource(R.string.save))
        }
        TextButton({
            text = c.nick
            editing = false
        }) {
            Text(stringResource(R.string.cancel))
        }
    }
}
