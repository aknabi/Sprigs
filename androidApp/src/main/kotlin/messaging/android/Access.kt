package messaging.android

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.google.zxing.*
import java.util.Base64
import messaging.client.*

@Composable
internal fun CodeImage(value: String, open: Boolean = false) {
    var show by remember(value) { mutableStateOf(open) }
    TextButton({ show = !show }) { Text(stringResource(R.string.qr)) }
    if (show) {
        val image =
            remember(value) {
                val m = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 420, 420)
                val data =
                    IntArray(420 * 420) {
                        if (m[it % 420, it / 420]) android.graphics.Color.BLACK
                        else android.graphics.Color.WHITE
                    }
                android.graphics.Bitmap.createBitmap(
                        data,
                        420,
                        420,
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                    .asImageBitmap()
            }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(image, stringResource(R.string.qr), Modifier.size(220.dp))
        }
    }
}

@Composable
private fun Entry(value: String, label: Int, password: Boolean = false, onEdit: (String) -> Unit) {
    OutlinedTextField(
        value,
        { onEdit(it.take(500)) },
        label = { Text(stringResource(label)) },
        singleLine = true,
        shape = shape,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions =
            KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
            ),
        visualTransformation =
            if (password) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
internal fun Restore(vm: ClientModel) {
    val ctx = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf("") }
    val open =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                val key = recovery
                vm.runAction({
                    val data =
                        ctx.contentResolver.openInputStream(uri)!!.use {
                            it.bounded(64 * 1024 * 1024)
                        }
                    restoreDevice(data, key)
                }) {
                    vm.home()
                }
            }
        }
    TextButton({ expanded = !expanded }) { Text(stringResource(R.string.restore)) }
    if (expanded) {
        Small(stringResource(R.string.move_warning))
        Entry(recovery, R.string.recovery, true) { recovery = it }
        Secondary(R.string.choose_backup, recovery.trim().length == 43 && !vm.busy) {
            open.launch(arrayOf("*/*"))
        }
    }
}

@Composable
internal fun TransferScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    var recovery by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    val save =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null) {
                val code = pin
                pin = ""
                var result = ""
                vm.runAction({
                    val archive = if (state.hasPin) exportProtectedDevice(code) else exportDevice()
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(archive.file) }
                    result = archive.recovery
                }) {
                    recovery = result
                }
            }
        }
    Header(vm, stringResource(R.string.transfer))
    ScrollForm {
        if (!state.canTransfer) {
            Small(stringResource(R.string.transfer_unavailable))
            return@ScrollForm
        }
        Small(stringResource(R.string.move_warning))
        if (recovery.isNotEmpty()) {
            Section(R.string.recovery)
            Text(recovery)
            CodeImage(recovery)
            Small(stringResource(R.string.recovery_hint))
        } else {
            if (state.hasPin) Entry(pin, R.string.pin_label, true) { pin = it }
            Primary(R.string.export_device, !vm.busy && (!state.hasPin || pin.length >= 6)) {
                save.launch("transfer.sprigs")
            }
        }
    }
}

@Composable
private fun PendingRequest(code: String) {
    val context = LocalContext.current
    val groups = code.uppercase().chunked(4)
    var expanded by remember(code) { mutableStateOf(false) }
    var copied by remember(code) { mutableStateOf(false) }
    Text(stringResource(R.string.request_ref, groups.take(2).joinToString(" ")))
    Small(stringResource(R.string.awaiting))
    OutlinedButton({
        context.copyLabel(code)
        copied = true
    }) {
        Text(stringResource(if (copied) R.string.request_copied else R.string.copy_request))
    }
    TextButton({ expanded = !expanded }) {
        Text(stringResource(if (expanded) R.string.hide_full_request else R.string.show_full_request))
    }
    if (expanded) {
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(
                groups.joinToString(" "),
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
        }
    }
}

@Composable
internal fun RelaysScreen(vm: ClientModel, state: InboxView) {
    val ctx = LocalContext.current
    val sponsor = vm.sponsorID.isNotBlank()
    val invite = remember {
        vm.inputCode
            .takeIf { it.startsWith("sprigs://relay/") }
            ?.removePrefix("sprigs://relay/")
            ?.split('/')
    }
    var origin by remember {
        mutableStateOf(
            runCatching { String(Base64.getUrlDecoder().decode(invite!![0])) }
                .getOrDefault(vm.relayAddress)
        )
    }
    var ticket by remember { mutableStateOf(invite?.getOrNull(1).orEmpty()) }
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<Enrollment?>(null) }
    var info by remember { mutableStateOf<Enrollment?>(null) }
    var adding by remember { mutableStateOf(invite != null || vm.relayAddress.isNotEmpty()) }
    // The address was only a suggestion. Joining still needs the steps below.
    LaunchedEffect(Unit) { vm.relayAddress = "" }
    var mode by remember { mutableStateOf(if (invite != null) "trusted" else "") }
    fun checkService(target: String) {
        var received: Enrollment? = null
        vm.runAction({ received = discover(target) }) { if (target == origin) info = received }
    }
    Header(vm, stringResource(if (sponsor) R.string.sponsor else R.string.relays))
    ScrollForm {
        Small(stringResource(if (sponsor) R.string.sponsor_hint else R.string.relay_hint))
        for (r in state.relays) {
            if (sponsor && (r.status != "active" || r.paused)) continue
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    if (r.name.startsWith("http://127.0.0.1:"))
                        stringResource(R.string.personal_relay)
                    else r.name,
                    style = MaterialTheme.typography.titleMedium,
                )
                Small(r.origin)
                if (r.status == "pending") {
                    PendingRequest(r.device)
                }
                if (sponsor) {
                    TextButton({
                        val id = vm.sponsorID
                        vm.runAction({ sponsor(id, r.origin) }) { vm.page(Page.CHAT) }
                    }) {
                        Text(stringResource(R.string.invite))
                    }
                } else {
                    if (r.selected) Small(stringResource(R.string.default_relay))
                    if (!r.paused && r.status == "active") RelayFeatures(vm, r.origin, true)
                    if (r.paused) Small(stringResource(R.string.service_paused_short))
                    else if (!r.selected && r.status == "active")
                        TextButton({ vm.runAction({ selectRelay(r.origin) }) }) {
                            Text(stringResource(R.string.use_relay))
                        }
                    else if (r.status == "pending")
                        TextButton(
                            { vm.runAction({ enroll(r.origin, "resume") }) },
                            enabled = !vm.busy,
                        ) {
                            Text(stringResource(R.string.check_approval))
                        }
                    else if (r.status != "active")
                        TextButton(
                            {
                                origin = r.origin
                                ticket = ""
                                email = ""
                                code = ""
                                adding = true
                                mode = ""
                                info = null
                                result = null
                                checkService(r.origin)
                            },
                            enabled = !vm.busy,
                        ) {
                            Text(stringResource(R.string.check_relay))
                        }
                    DeliveryToggle(r, !vm.busy) {
                        vm.runAction({ pauseRelay(r.origin, !r.paused) }) {
                            adding = false
                            ticket = ""
                            code = ""
                            result = null
                            info = null
                        }
                    }
                }
            }
        }
        if (!sponsor) {
            HorizontalDivider()
            if (!adding) Option(R.string.add_relay) { adding = true }
            else {
                Entry(origin, R.string.address) {
                    origin = it
                    ticket = ""
                    email = ""
                    code = ""
                    info = null
                    mode = ""
                    result = null
                }
                if (info == null)
                    Primary(R.string.check_relay, origin.isNotBlank() && !vm.busy) {
                        checkService(origin)
                    }
                info?.let { relay ->
                    Text(relay.name, style = MaterialTheme.typography.titleMedium)
                    RelayFeatures(vm, origin, false)
                    for (method in
                        relay.methods.orEmpty() +
                            listOf("resume").filter {
                                state.relays.any { r ->
                                    r.origin == origin.trimEnd('/') && r.status != "new"
                                }
                            }) {
                        val label =
                            when (method) {
                                "manual" -> stringResource(R.string.manual)
                                "open" -> stringResource(R.string.no_signup)
                                "email" -> stringResource(R.string.verify_email)
                                "invite" -> stringResource(R.string.by_code)
                                "trusted" -> stringResource(R.string.trusted)
                                "resume" -> stringResource(R.string.refresh)
                                else -> method.removePrefix("oidc-")
                            }
                        Row(
                            Modifier.clickable {
                                mode = method
                                code = ""
                                result = null
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                mode == method,
                                {
                                    mode = method
                                    code = ""
                                    result = null
                                },
                            )
                            Text(label)
                        }
                    }
                    if (
                        mode == "trusted" ||
                            mode == "invite" ||
                            mode == "email" ||
                            mode.startsWith("oidc-")
                    )
                        Entry(ticket, R.string.admission_code) { ticket = it }
                    if (mode == "email") {
                        Entry(email, R.string.email) { email = it }
                        Entry(code, R.string.mail_code) { code = it }
                    }
                    if (mode.startsWith("oidc-")) Entry(code, R.string.provider_code) { code = it }
                    val ticketRequired =
                        mode in (relay.ticketMethods ?: listOf("invite", "trusted"))
                    if (ticketRequired && ticket.isBlank())
                        Small(stringResource(R.string.ticket_required))
                    if (mode.isNotEmpty())
                        Primary(
                            R.string.enroll,
                            !vm.busy && (!ticketRequired || ticket.isNotBlank()),
                        ) {
                            val args =
                                listOf(
                                    origin,
                                    mode,
                                    if (mode in listOf("manual", "open", "resume")) "" else ticket,
                                    if (mode == "email") email else "",
                                    code,
                                )
                            var received: Enrollment? = null
                            vm.runAction({
                                received = enroll(args[0], args[1], args[2], args[3], args[4])
                            }) {
                                result = received
                                if (received?.status in listOf("active", "pending")) {
                                    adding = false
                                    vm.inputCode = ""
                                }
                                if (received?.status == "signin")
                                    ctx.startActivity(
                                        Intent(Intent.ACTION_VIEW, received!!.url.toUri())
                                    )
                            }
                        }
                    when (result?.status) {
                        "email" -> Small(stringResource(R.string.enter_email_code))
                        "signin" -> Small(stringResource(R.string.finish_login))
                    }
                }
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun DeliveryToggle(relay: RelayView, enabled: Boolean, onConfirm: () -> Unit) {
    var confirming by remember(relay.origin, relay.paused) { mutableStateOf(false) }
    val action =
        stringResource(if (relay.paused) R.string.resume_service else R.string.pause_service)
    TextButton(onClick = { confirming = true }, enabled = enabled) { Text(action) }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(action) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(relay.origin)
                    Text(
                        stringResource(
                            if (relay.paused) R.string.resume_service_info
                            else R.string.pause_service_info
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onConfirm()
                    },
                    enabled = enabled,
                ) {
                    Text(action)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
internal fun BrowserLink(vm: ClientModel, state: InboxView, peer: Chat) {
    if (peer.linkedLabel.isNotEmpty()) {
        Section(R.string.linked_topic)
        Text(peer.linkedLabel)
        Option(R.string.unlink, true) { vm.runAction({ unlink(peer.id) }) }
    } else if (peer.canLink) {
        var show by remember(peer.id) { mutableStateOf(false) }
        var code by remember(peer.id) { mutableStateOf("") }
        var selected by remember(peer.id) { mutableStateOf<Pair<String, String>?>(null) }
        Option(R.string.link_browser) { show = !show }
        if (show) {
            Small(stringResource(R.string.link_warning))
            Entry(code, R.string.browser_pair) { code = it }
            val candidates =
                state.chats.filter {
                    !it.group && it.id != peer.id && !it.closed && it.origin == peer.origin
                }
            if (candidates.isEmpty()) Small(stringResource(R.string.link_none))
            for (c in candidates) {
                for (t in c.topics) {
                    val pair = c.id to t.id
                    Row(
                        Modifier.fillMaxWidth().clickable { selected = pair },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected == pair, { selected = pair })
                        Text(c.name + " · " + t.label())
                    }
                }
            }
            Primary(
                R.string.link_confirm,
                !vm.busy && validCode(cleanCode(code)) && selected != null,
            ) {
                val target = selected ?: return@Primary
                val value = cleanCode(code)
                vm.runAction({ linkTopic(peer.id, target.first, target.second, value) }) {
                    show = false
                    code = ""
                }
            }
        }
    }
}
