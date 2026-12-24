package messaging.android

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import messaging.client.*

@Composable
internal fun Welcome(vm: ClientModel) {
    var name by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Brand(true)
        Spacer(Modifier.height(20.dp))
        Title(stringResource(R.string.tagline))
        Small(stringResource(R.string.setup_intro))
        if (vm.state?.pendingInvites?.isNotEmpty() == true)
            Text(stringResource(R.string.invite_after_setup), fontWeight = FontWeight.Medium)
        OutlinedTextField(
            name,
            { if (it.length <= 40) name = it },
            Modifier.fillMaxWidth(),
            singleLine = true,
            shape = shape,
            label = { Text(stringResource(R.string.your_name)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            leadingIcon =
                if (name.isBlank()) null
                else {
                    { Avatar(name, 32) }
                },
        )
        ErrorLine(vm)
        Primary(R.string.create_profile, !vm.busy && name.isNotBlank()) {
            val label = name
            vm.runAction({ profile(label) })
        }
        Small(stringResource(R.string.privacy_note))
        Restore(vm)
        ProfileReturn(vm)
    }
}

@Composable
internal fun Locked(vm: ClientModel, unlock: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Brand(true)
        ErrorLine(vm)
        Primary(R.string.unlock, action = unlock)
        EndAlerts()
    }
}

@Composable
internal fun Connect(vm: ClientModel) {
    val enter = vm.page == Page.ENTER
    Header(vm, stringResource(if (enter) R.string.redeem else R.string.new_chat))
    if (vm.state?.relays?.any { it.selected && it.paused } == true) {
        Small(stringResource(R.string.service_paused))
        Option(R.string.relays) {
            vm.sponsorID = ""
            vm.page(Page.RELAYS)
        }
        if (!enter) Option(R.string.new_group) { vm.page(Page.GROUP) }
    } else if (!enter) {
        ScrollForm {
            Option(R.string.invite) { vm.connect(null) }
            Option(R.string.invites) { vm.page(Page.INVITES) }
            Option(R.string.find_handle) { vm.page(Page.FIND_HANDLE) }
            Option(R.string.redeem) { vm.page(Page.ENTER) }
            vm.state
                ?.relays
                ?.firstOrNull { it.selected }
                ?.let { service ->
                    Small(service.origin)
                    TextButton({
                        vm.sponsorID = ""
                        vm.page(Page.RELAYS)
                    }) {
                        Text(stringResource(R.string.relays))
                    }
                }
            HorizontalDivider()
            Option(R.string.new_group) { vm.page(Page.GROUP) }
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    } else {
        ScrollForm {
            Small(stringResource(R.string.request_hint))
            OutlinedTextField(
                vm.inputCode,
                { vm.inputCode = it.take(400) },
                Modifier.fillMaxWidth(),
                singleLine = true,
                shape = shape,
                label = { Text(stringResource(R.string.enter_code)) },
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                    ),
            )
            val typed = vm.inputCode.trim()
            val found = parseInvitation(typed)
            if (typed.startsWith("sprigs://relay/")) Small(stringResource(R.string.service_code))
            else if (found == null && typed.length > 24) Small(stringResource(R.string.not_invite))
            Primary(R.string.request, !vm.busy && found != null) {
                // A typed code is an explicit request. A link names a service to review.
                if (found!!.origin.isEmpty()) vm.connect(typed)
                else {
                    vm.inputCode = ""
                    vm.review(found)
                }
            }
            ScanOption(vm)
        }
    }
}

@Composable
internal fun RequestScreen(vm: ClientModel, state: InboxView) {
    val req = state.requests.find { it.id == vm.selection }
    val ctx = LocalContext.current
    val open = req != null && clockUntil(req.expires) < req.expires
    val code = if (open) req?.invite else null
    Header(vm, stringResource(if (code != null) R.string.invite_title else R.string.verify_contact))
    if (req == null) {
        Small(stringResource(R.string.closed))
        return
    }
    ScrollForm {
        if (req.replaces != null) {
            Small(stringResource(R.string.renew_connection))
            Small(req.route)
        }
        req.via?.let {
            Small(
                if (it.isEmpty()) stringResource(R.string.via_unlabelled)
                else stringResource(R.string.via_invite, it)
            )
        }
        if (req.name.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Avatar(req.name, 54)
                Title(req.name)
            }
        }
        when {
            req.deliveryPaused -> Small(stringResource(R.string.service_paused))
            code != null -> {
                Small(stringResource(R.string.invite_hint))
                Surface(
                    Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = shape,
                ) {
                    Text(
                        prettyCode(code),
                        Modifier.padding(vertical = 24.dp),
                        textAlign = TextAlign.Center,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                CodeImage(inviteLink(req.route, code), true)
                SharedName(state.name)
                Secondary(R.string.show_code_only) {
                    vm.present(req.id, code, req.route, 1, req.expires)
                }
                Primary(R.string.invite_link) {
                    vm.whileOffered(req.id, code, req.route, req.expires, ctx::shareInvitation)
                }
                Secondary(R.string.copy_code) {
                    vm.whileOffered(req.id, code, req.route, req.expires) {
                        ctx.copyLabel(code)
                        Toast.makeText(ctx, R.string.copied, Toast.LENGTH_SHORT).show()
                    }
                }
                Small(stringResource(R.string.waiting_invite))
            }
            req.phase == Phase.CLOSED -> Small(stringResource(R.string.closed))
            req.mine && !req.answered && req.name.isEmpty() ->
                Small(stringResource(R.string.pending_expired))
            req.fingerprint != null && req.name.isNotEmpty() -> {
                Small(stringResource(R.string.compare_code))
                req.fingerprint?.let { SafetyCode(it) }
                if (req.phase == Phase.VERIFY)
                    Primary(R.string.approve, !vm.busy) { vm.runAction({ approve(req.id) }) }
                else Small(stringResource(R.string.waiting))
                if (vm.popup == Popup.BLOCK) {
                    AlertDialog(
                        onDismissRequest = { vm.popup = null },
                        title = { Text(stringResource(R.string.block)) },
                        text = { Text(stringResource(R.string.block_info)) },
                        confirmButton = {
                            TextButton({ vm.runAction({ remove(req.id, true) }) { vm.home() } }) {
                                Text(stringResource(R.string.block))
                            }
                        },
                        dismissButton = {
                            TextButton({ vm.popup = null }) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }
            }
            else -> Small(stringResource(R.string.waiting_invite))
        }
        if (req.deliveryOffline) Small(stringResource(R.string.offline))
        if (
            req.replaces == null &&
                !req.deliveryPaused &&
                req.name.isNotEmpty() &&
                req.phase != Phase.CLOSED
        )
            TextButton(onClick = { vm.popup = Popup.BLOCK }) {
                Text(stringResource(R.string.block), color = MaterialTheme.colorScheme.error)
            }
        TextButton(
            onClick = { vm.runAction({ remove(req.id) }) { vm.home() } },
            enabled = !vm.busy,
        ) {
            Text(
                stringResource(
                    when {
                        code != null -> R.string.cancel_invite
                        req.phase == Phase.CLOSED -> R.string.close
                        else -> R.string.decline
                    }
                )
            )
        }
    }
}

@Composable
internal fun SafetyCode(text: String) {
    Surface(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = shape,
    ) {
        Text(
            text.split(" ").chunked(4).joinToString("\n") { it.joinToString(" ") },
            modifier = Modifier.padding(16.dp),
            textAlign = TextAlign.Center,
            fontFamily = FontFamily.Monospace,
            fontSize = 20.sp,
            lineHeight = 32.sp,
        )
    }
}

@Composable
internal fun Settings(vm: ClientModel, state: InboxView, auth: (() -> Unit) -> Unit) {
    var name by remember(state.name) { mutableStateOf(state.name) }
    Header(vm, stringResource(R.string.settings))
    ScrollForm {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Portrait(name, vm.look, 56)
            OutlinedTextField(
                name,
                { if (it.length <= 40) name = it },
                Modifier.weight(1f),
                singleLine = true,
                shape = shape,
                label = { Text(stringResource(R.string.your_name)) },
            )
        }
        if (name.trim() != state.name)
            Primary(R.string.save, name.isNotBlank() && !vm.busy) {
                val value = name
                vm.runAction({ profile(value) })
            }
        EndAlerts()
        Option(R.string.my_handle) { vm.page(Page.MY_HANDLE) }
        Option(R.string.first_contacts) { vm.page(Page.FIRST_CONTACTS) }
        Option(R.string.relays) {
            vm.sponsorID = ""
            vm.page(Page.RELAYS)
        }
        Option(R.string.transfer) { vm.page(Page.TRANSFER) }
        Option(R.string.profiles) { vm.page(Page.PROFILES) }
        Alerts()
        Section(R.string.privacy)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_lock))
                Small(stringResource(R.string.lock_info))
            }
            Switch(
                state.deviceLock,
                { next ->
                    auth {
                        vm.perform { setDeviceLock(next) }
                        vm.unlocked()
                    }
                },
            )
        }
        HorizontalDivider()
        Option(R.string.hidden_chats) {
            vm.target = ""
            vm.pin(if (state.hasPin) PinMode.OPEN else PinMode.SET)
        }
        Option(R.string.blocked) { vm.page(Page.BLOCKED) }
        HorizontalDivider()
        Small(stringResource(R.string.security_note))
        Small(state.identity.chunked(8).joinToString(" "))
        Small(stringResource(R.string.local_notice))
        var showCredits by remember { mutableStateOf(false) }
        Option(R.string.licenses) { showCredits = true }
        if (showCredits) {
            val assets = LocalContext.current.assets
            val credits = remember {
                assets.open("credits.txt").bufferedReader().use { it.readText() }
            }
            AlertDialog(
                onDismissRequest = { showCredits = false },
                title = { Text(stringResource(R.string.licenses)) },
                text = {
                    SelectionContainer {
                        Text(
                            credits,
                            Modifier.verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                confirmButton = {
                    TextButton({ showCredits = false }) { Text(stringResource(R.string.close)) }
                },
            )
        }
    }
}

@Composable
internal fun PinScreen(vm: ClientModel) {
    val creating = vm.pinMode != PinMode.OPEN
    var first by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    Header(
        vm,
        stringResource(
            when (vm.pinMode) {
                PinMode.SET -> R.string.pin_setup
                PinMode.OPEN -> R.string.hidden_chats
                PinMode.ALTERNATE -> R.string.pin_alt
            }
        ),
    )
    ScrollForm {
        if (creating)
            Small(
                stringResource(
                    if (vm.pinMode == PinMode.SET) R.string.pin_note else R.string.alt_note
                )
            )
        OutlinedTextField(
            first,
            { first = it.filter { c -> c in '0'..'9' }.take(12) },
            Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true,
            shape = shape,
            visualTransformation = PasswordVisualTransformation(),
            label = { Text(stringResource(R.string.pin_label)) },
        )
        if (creating)
            OutlinedTextField(
                again,
                { again = it.filter { c -> c in '0'..'9' }.take(12) },
                Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true,
                shape = shape,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text(stringResource(R.string.pin_again)) },
            )
        Primary(if (creating) R.string.save else R.string.unlock, !vm.busy && first.length >= 6) {
            if (creating && first != again) vm.error = R.string.pin_mismatch
            else {
                vm.submitPin(first)
                first = ""
                again = ""
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun Blocked(vm: ClientModel, state: InboxView) {
    Header(vm, stringResource(R.string.blocked))
    val entries = state.requests.filter { it.phase == Phase.BLOCKED }
    ScrollForm {
        Small(
            stringResource(if (entries.isEmpty()) R.string.blocked_none else R.string.blocked_info)
        )
        for (person in entries) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Avatar(person.name)
                Text(person.name, Modifier.weight(1f))
                TextButton({ vm.runAction({ unblock(person.id) }) }) {
                    Text(stringResource(R.string.unblock))
                }
            }
        }
    }
}
