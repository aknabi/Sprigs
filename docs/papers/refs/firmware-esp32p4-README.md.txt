# ESP32-P4 firmware target

The ESP-IDF component in `components/mailbox` implements a bounded single-slot queue index in portable C. It has no heap allocation. It stages updates before a storage callback commits them and retains acknowledged digests during the retry window. Run `bash scripts/firmware-test.sh` from the repository root. The host test covers interrupted commits, replay, restart, duplicate IDs, size and slot limits, expiration and revocation. No firmware binary is included. The Go Linux ARM builds cannot run on the P4 microcontroller.

The component uses 4,144 bytes per slot on the Linux host, excluding payload storage. Measure the actual size on the board. Allocate it statically or in suitable PSRAM. Serialize access. The network adapter must verify device and mailbox permissions, validate raw message IDs, compute SHA-256 over the uploaded bytes and check the digest again before serving stored bytes. Supply trusted nondecreasing seconds. A nonempty index must have a positive last commit time and unique IDs. Every record, including an acknowledgement marker, must expire strictly after that commit time. A later expiry during downtime is handled on the next operation. A missing or corrupt saved index must fail closed. Only initialize an empty index during explicit provisioning.

A commit must persist a complete generation of the new index with its referenced bytes before returning success. Acknowledge and revoke must durably remove obsolete references. The portable test stores the index only. Physical persistence, live HTTP endpoints, key management and board integration remain unimplemented. This is the v1 queue layer and cannot operate as a standalone managed relay.

Start with a board whose companion Wi-Fi chip is already connected. Check the board support package for the companion model, firmware, bus and pin assignments. Support Ethernet as a second transport on equipped boards. See [Espressif’s P4 overview](https://www.espressif.com/en/products/socs/esp32-p4) and [ESP-IDF Ethernet guide](https://docs.espressif.com/projects/esp-idf/en/stable/esp32p4/api-reference/network/esp_eth.html).

1. Bring up networking, trusted time and TLS. Measure heap and PSRAM during reconnects. Fail closed if authenticated time or storage is unavailable.
2. Implement the [mailbox API](../../protocol/README.md) over the board network interface. Bound slots and payloads explicitly. Before lowering the 64 KiB limit, negotiate supported size with clients. Reject unsupported operations clearly.
3. Use a bounded append journal and durable slot revocation. Prefer tested wear-levelled storage or SD for the spool. Keep media on a separate authorized host. Never fall back to the public provider.
4. Run protocol/check.py against a dedicated test instance and trusted test certificate. Test power loss before and after acknowledgment, reconnects, expired messages, full storage, invalid clock and multi-day load. Record firmware version and board model.

Do not deploy the board with real data until secure boot, encrypted storage, key provisioning, signed updates and revocation have been reviewed.


## Optional LoRa accessory

A board with a Wi-Fi companion still requires a compatible LoRa transceiver, antenna and suitable firmware. See the [radio feasibility study](../../docs/papers/lora.html) before choosing hardware. This mailbox component includes no radio driver or internet bridge.
