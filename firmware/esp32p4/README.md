# ESP32-P4 firmware target

This is a separate ESP-IDF project plan. No firmware binary is included. The Go Linux ARM builds cannot run on the P4 microcontroller.

Start with a board whose companion Wi-Fi chip is already connected. Check the board support package for the companion model, firmware, bus and pin assignments. Support Ethernet as a second transport on equipped boards. See [Espressif’s P4 overview](https://www.espressif.com/en/products/socs/esp32-p4) and [ESP-IDF Ethernet guide](https://docs.espressif.com/projects/esp-idf/en/stable/esp32p4/api-reference/network/esp_eth.html).

1. Bring up networking, trusted time and TLS. Measure heap and PSRAM during reconnects. Fail closed if authenticated time or storage is unavailable.
2. Implement the [mailbox API](../../protocol/README.md) over the board network interface. Bound slots and payloads explicitly. Before lowering the 64 KiB limit, negotiate supported size with clients. Reject unsupported operations clearly.
3. Use a bounded append journal and durable slot revocation. Prefer tested wear-levelled storage or SD for the spool. Keep media on a separate authorized host. Never fall back to the public provider.
4. Run protocol/check.py against a dedicated test instance and trusted test certificate. Test power loss before and after acknowledgment, reconnects, expired messages, full storage, invalid clock and multi-day load. Record firmware version and board model.

Do not deploy the board with real data until secure boot, encrypted storage, key provisioning, signed updates and revocation have been reviewed.
