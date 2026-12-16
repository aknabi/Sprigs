# Sprigs relay operator review

**Dashboard update.** [Individual passkeys and roles](../docs/ADMINISTRATION.md) are available after activation through the private console. A dedicated HTTPS dashboard is opt-in. The shared-token findings below apply before activation and to legacy deployments. The remaining pilot checks include real passkeys on Apple hardware, certificate renewal and live corporate MFA.

14 December 2026 · 0.3.1 alpha

**Use the [local launcher](OPERATIONS.md) for private trials with sample identities.** It starts an invitation-only relay and keeps management on a separate local port. An operator can run day-to-day membership and delivery checks in the browser. Installing a service, arranging trusted HTTPS, configuring external sign-in and backing up data still require access to the host.

## What changed

| Operator task | Finding | Current behavior |
| --- | --- | --- |
| Start the service | A first-time operator had to create and export a secret by hand. Management shared the client port. | The starter chooses a binary, creates a private credential and uses separate local ports for the inbox and console. Existing configurations retain their listener choice. |
| Invite a person | A relay with only open registration and contact sponsorship issued an operator ticket it could never accept. | The relay checks methods, verification and capacity before issuance. Operators can add a label, set expiry, restrict a ticket to a verified address and cancel it. A configured client address can be copied with the ticket. |
| Identify a request | A device name can be copied or shared by multiple installations. | The review view distinguishes reported names, operator labels, provider evidence and sponsor IDs. Check the full device ID over another channel before approval. |
| Stop a lost device | Permanent removal was the only practical control for an active key. | Suspension signs it out while preserving its queues. Restoring requires fresh authentication. Permanent revocation also cancels unused sponsorships and allows mailbox reclamation. |
| Change access | Refresh discarded unsaved edits. A competing update could overwrite an earlier change. Multiple routes could bypass company verification. | Edits have a discard prompt. Stale settings are rejected. Quick setup, warnings and a combined identity-plus-ticket requirement make the admission policy explicit. |
| Diagnose delays | Operators lacked a useful view of queued data, capacity and expired files. | Overview and System show pending work, attachments, limits, SMTP handoff errors and cleanup status. Cleanup is available on request. |
| Trace a change | The registry showed current values without a change history. | Activity shows the most recent 150 changes and exports a JSON log without raw tickets, sign-in codes or message bodies. |

The browser checks used the actual embedded UI and a disposable Go process. They covered English and German, compact and desktop layouts, a second browser redeeming a ticket, competing settings changes, locking and cleanup. The [verification record](../docs/TESTING.md) separates these checks from real-device and provider validation.

## What still needs work

1. **Before company use**, verify the new named owner, registrar and viewer credentials behind MFA. Test secret rotation and integrate an external audit trail. The default single-operator credential grants all operator rights. Removing a user at an identity provider does not expire their admitted devices. Revoke each affected key in Sprigs.
2. **Before depending on it for delivery**, add monitored backups, storage alerts, transactional persistence, per-member abuse controls and a way to reclaim disconnected pairs between still-active keys. The current system uses one writer. The System page cannot report host free disk space or prove that a recipient saw a message.
3. **Before public deployment**, validate each live identity provider and mail route, review the security of the client and protocol independently, and test the operator workflows on physical mobile browsers. The mail tests used local substitutes. The Mac and ARM binaries were cross-built on Linux.

The relay manages membership and transport. Contact approval, groups, topics, hidden conversations and message management remain on the devices. An operator cannot open a transcript from the console. Anyone controlling the web host can change the client code that a browser receives.
