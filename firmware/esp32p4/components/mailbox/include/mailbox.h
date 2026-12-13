#ifndef SPRIGS_MAILBOX_H
#define SPRIGS_MAILBOX_H

#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>

// One serialized writer per authorized slot. Call only after checking the
// caller's device and slot capability. This component opens no network port.
#define MAILBOX_CAPACITY 32
#define MAILBOX_MAX_BYTES 65536

typedef struct {
    uint8_t id[16];
    uint8_t sha256[32];
    uint64_t until;
    uint32_t size; // Zero represents an acknowledged retry marker.
} mailbox_record;

typedef struct {
    uint64_t last_time;
    uint8_t count;
    bool revoked;
    mailbox_record records[MAILBOX_CAPACITY]; // Ordered oldest first.
} mailbox_index;

// The board adapter must commit metadata and supplied ciphertext together.
// For a metadata-only commit, data is NULL. Drop references to removed and
// acknowledged payloads. A failure must leave the previous generation intact.
// Do not persist the raw C representation. Serialize a versioned schema.
typedef bool (*mailbox_commit)(void *context, const mailbox_index *next,
                              const uint8_t *data, size_t length);
typedef struct {
    mailbox_index current;
    mailbox_index staging;
    mailbox_commit commit;
    void *context;
} mailbox;

bool mailbox_open(mailbox *box, const mailbox_index *restored, mailbox_commit commit, void *context);
// Caller computes the digest over the exact bytes being submitted.
int mailbox_put(mailbox *box, uint64_t now, uint64_t ttl, const uint8_t id[16],
                const uint8_t sha256[32], const uint8_t *data, size_t size);
int mailbox_next(mailbox *box, uint64_t now, mailbox_record *out);
int mailbox_ack(mailbox *box, uint64_t now, const uint8_t id[16]);
int mailbox_revoke(mailbox *box);
#endif
