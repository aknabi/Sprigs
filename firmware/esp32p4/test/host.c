#include "mailbox.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

// The fake store only retains the index. Board tests must also reopen the
// ciphertext, validate its digest and inject failures during physical writes.
static mailbox_index stored;
static bool fail;
static bool save(void *context, const mailbox_index *next, const uint8_t *data, size_t n) {
    assert(context == &stored);
    if (fail) return false;
    if (data) assert(n == next->records[next->count-1].size);
    stored = *next;
    return true;
}
static void check_restore(void) {
    mailbox b;
    mailbox_record out;
    mailbox_index snapshot = {.count = 1, .last_time = 100};
    snapshot.records[0].until = 101;
    assert(mailbox_open(&b, &snapshot, save, &stored)); // Ack marker.
    snapshot.records[0].until = 100;
    assert(!mailbox_open(&b, &snapshot, save, &stored));
    assert(mailbox_next(&b, 101, &out) == 503);
    snapshot.records[0].until = 101;
    snapshot.last_time = 0;
    assert(!mailbox_open(&b, &snapshot, save, &stored));
    snapshot.last_time = 100;
    snapshot.count = 2;
    snapshot.records[1] = snapshot.records[0];
    assert(!mailbox_open(&b, &snapshot, save, &stored));
    snapshot.records[1].id[0]++;
    snapshot.records[1].size = MAILBOX_MAX_BYTES + 1;
    assert(!mailbox_open(&b, &snapshot, save, &stored));
    snapshot.records[1].size = 1;
    snapshot.revoked = true;
    assert(!mailbox_open(&b, &snapshot, save, &stored));
}

int main(void) {
    check_restore();
    mailbox b;
    mailbox_record out;
    uint8_t id[16] = {1}, hash[32] = {2}, data[1] = {3};
    assert(mailbox_open(&b, &stored, save, &stored));
    assert(mailbox_next(&b, 0, &out) == 503);
    assert(mailbox_put(&b, 100, 8, id, hash, data, 65537) == 413);
    assert(mailbox_put(&b, 100, UINT64_MAX, id, hash, data, 1) == 400);
    fail = true;
    assert(mailbox_put(&b, 100, 8, id, hash, data, 1) == 503);
    assert(mailbox_next(&b, 100, &out) == 204);
    fail = false;
    assert(mailbox_put(&b, 100, 8, id, hash, data, 1) == 201);
    assert(mailbox_put(&b, 101, 8, id, hash, data, 1) == 204);
    hash[0]++;
    assert(mailbox_put(&b, 101, 8, id, hash, data, 1) == 409);
    hash[0]--;
    assert(mailbox_next(&b, 99, &out) == 503);
    for (int i = 2; i <= 32; i++) {
        id[0] = (uint8_t)i;
        assert(mailbox_put(&b, 102, 20, id, hash, data, 1) == 201);
    }
    id[0] = 33;
    assert(mailbox_put(&b, 102, 8, id, hash, data, 1) == 429);
    assert(mailbox_next(&b, 102, &out) == 200 && out.id[0] == 1);
    fail = true;
    assert(mailbox_ack(&b, 103, out.id) == 503);
    assert(mailbox_open(&b, &stored, save, &stored));
    assert(mailbox_next(&b, 104, &out) == 200 && out.id[0] == 1);
    fail = false;
    assert(mailbox_ack(&b, 105, out.id) == 204);
    assert(mailbox_put(&b, 105, 8, out.id, hash, data, 1) == 204);
    assert(mailbox_next(&b, 106, &out) == 200 && out.id[0] == 2);
    assert(mailbox_put(&b, 108, 8, id, hash, data, 1) == 201);
    assert(mailbox_next(&b, 117, &out) == 200 && stored.count == 31);
    assert(mailbox_next(&b, 122, &out) == 204 && stored.count == 0);
    assert(mailbox_revoke(&b) == 204);
    assert(mailbox_open(&b, &stored, save, &stored));
    assert(mailbox_next(&b, 123, &out) == 403);
    stored.count = 255;
    assert(!mailbox_open(&b, &stored, save, &stored));
    assert(mailbox_next(&b, 124, &out) == 503);
    printf("PASS mailbox retry, restart, failed commit, capacity, TTL and revocation. %zu bytes per slot on host.\n",sizeof(b));
}
