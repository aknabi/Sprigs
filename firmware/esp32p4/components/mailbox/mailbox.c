#include "mailbox.h"
#include <string.h>

static bool same(const uint8_t *a, const uint8_t *b) {
    return memcmp(a, b, 16) == 0;
}

// A committed index contains only records live at its last successful write.
// A zero-length record is a valid acknowledgement marker until that deadline.
static bool valid_index(const mailbox_index *index) {
    if (!index || index->count > MAILBOX_CAPACITY) return false;
    if (index->count && (index->revoked || !index->last_time)) return false;
    for (unsigned i = 0; i < index->count; i++) {
        const mailbox_record *r = &index->records[i];
        if (r->until <= index->last_time || r->size > MAILBOX_MAX_BYTES) return false;
        for (unsigned j = 0; j < i; j++)
            if (same(r->id, index->records[j].id)) return false;
    }
    return true;
}

bool mailbox_open(mailbox *b, const mailbox_index *index, mailbox_commit commit, void *ctx) {
    if (!b) return false;
    b->commit = NULL;
    if (!commit || !valid_index(index)) return false;
    b->current = *index;
    b->commit = commit;
    b->context = ctx;
    return true;
}

static int stage(mailbox *b, uint64_t now) {
    if (!b || !b->commit) return 503;
    if (b->current.revoked) return 403;
    if (!now || now < b->current.last_time) return 503;
    memset(&b->staging, 0, sizeof(b->staging));
    b->staging.last_time = now;
    for (unsigned i = 0; i < b->current.count; i++) {
        const mailbox_record *r = &b->current.records[i];
        if (r->until > now) b->staging.records[b->staging.count++] = *r;
    }
    return 0;
}

static int persist(mailbox *b, const uint8_t *data, size_t n, int status) {
    if (!b->commit(b->context, &b->staging, data, n)) return 503;
    b->current = b->staging;
    return status;
}

int mailbox_put(mailbox *b, uint64_t now, uint64_t ttl, const uint8_t id[16],
                const uint8_t sha256[32], const uint8_t *data, size_t size) {
    int err = stage(b, now);
    if (err) return err;
    if (!id || !sha256 || !data || !size || !ttl || ttl > UINT64_MAX - now) return 400;
    if (size > MAILBOX_MAX_BYTES) return 413;
    for (unsigned i = 0; i < b->staging.count; i++) {
        const mailbox_record *r = &b->staging.records[i];
        if (same(id, r->id)) return memcmp(sha256, r->sha256, 32) == 0 ? 204 : 409;
    }
    if (b->staging.count == MAILBOX_CAPACITY) return 429;
    mailbox_record *r = &b->staging.records[b->staging.count++];
    memcpy(r->id, id, 16);
    memcpy(r->sha256, sha256, 32);
    r->until = now + ttl;
    r->size = (uint32_t)size;
    return persist(b, data, size, 201);
}

int mailbox_next(mailbox *b, uint64_t now, mailbox_record *out) {
    int err = stage(b, now);
    if (err) return err;
    if (!out) return 400;
    if (b->staging.count != b->current.count) {
        err = persist(b, NULL, 0, 0);
        if (err) return err;
    }
    for (unsigned i = 0; i < b->current.count; i++) {
        if (b->current.records[i].size) {
            *out = b->current.records[i];
            return 200;
        }
    }
    return 204;
}

int mailbox_ack(mailbox *b, uint64_t now, const uint8_t id[16]) {
    int err = stage(b, now);
    if (err) return err;
    if (!id) return 400;
    for (unsigned i = 0; i < b->staging.count; i++) {
        mailbox_record *r = &b->staging.records[i];
        if (same(id, r->id) && r->size) {
            r->size = 0;
            return persist(b, NULL, 0, 204);
        }
    }
    return 204;
}

int mailbox_revoke(mailbox *b) {
    if (!b || !b->commit) return 503;
    if (b->current.revoked) return 204;
    memset(&b->staging, 0, sizeof(b->staging));
    b->staging.revoked = true;
    return persist(b, NULL, 0, 204);
}
