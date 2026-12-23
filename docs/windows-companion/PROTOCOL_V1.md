# Wallet Offline BLE Protocol Specification — v1 (`WALLET-V1`)

This document defines the exact wire protocol implemented on Android in `WalletBleProtocol.kt` and `WalletCryptoEngine.kt` for communicating with a custom **Windows 11 Companion Service**.

> **Honesty Note:** `WALLET-V1` is a custom, offline-first BLE GATT protocol designed for a companion desktop service + Windows Credential Provider. It is **not** native FIDO2/CTAP2 over raw BLE (which Windows 11 does not expose to third-party Android apps) and does **not** use the deprecated Windows Hello Companion Device Framework (CDF).

---

## 1. GATT Service & Characteristics

| Role | UUID | Direction | Properties |
| :--- | :--- | :--- | :--- |
| Service (`WALLET-V1`) | `8e2f0001-4a7b-4f10-9c31-6d4b7a2c1001` | — | Primary |
| `CHAR_TX` | `8e2f0002-4a7b-4f10-9c31-6d4b7a2c1001` | Phone → PC | Write / Write Without Response |
| `CHAR_RX` | `8e2f0003-4a7b-4f10-9c31-6d4b7a2c1001` | PC → Phone | Notify / Indicate |

---

## 2. MTU-Safe Frame Layout

Windows 11 BLE links can fall back to the default **23-byte ATT MTU (20-byte usable payload)**. Every message is split into deterministic frames:

```
Byte 0:   MAGIC   = 0x57 ('W')
Byte 1:   VERSION = 0x01
Byte 2:   TYPE    (see Message Types below)
Byte 3:   FLAGS   = 0x00 (reserved)
Byte 4:   SEQ     (0 .. TOTAL - 1)
Byte 5:   TOTAL   (1 .. 64)
Byte 6:   LEN     (0 .. 255, payload slice length in this frame)
Bytes 7..(7+LEN-1): PAYLOAD slice
Last Byte: CRC-8 (polynomial 0x07, init 0x00) computed over bytes 0..(6+LEN)
```

- Frame overhead: **8 bytes** (at MTU 23 / 20 bytes usable → **12 payload bytes per frame**).
- Maximum message size: **8,192 bytes**, max **64 frames**.
- CRC-8 detects transport corruption only; confidentiality and authenticity come from **AES-256-GCM** and **ECDSA P-256**.

---

## 3. Message Types

| Code | Name | Direction | Description |
| :--- | :--- | :--- | :--- |
| `0x01` | `PAIR_HELLO` | Phone → PC | Phone sends ephemeral ECDH P-256 public key + its Keystore ECDSA P-256 SPKI + `deviceId`. |
| `0x02` | `PAIR_ACK` | PC → Phone | Encrypted confirmation returning PC identity pin + pairing completion status. |
| `0x10` | `AUTH_CHALLENGE` | PC → Phone | Fresh 32-byte CSPRNG challenge, `sessionId`, `issuedAtMs`, `expiresAtMs`, `rpOrigin`. |
| `0x11` | `AUTH_RESPONSE` | Phone → PC | AES-256-GCM encrypted DER-encoded `SHA256withECDSA` signature over the canonical transcript. |
| `0x12` | `AUTH_RESULT` | PC → Phone | Encrypted status reported **only after** Windows verifies the signature and logon outcome. |
| `0x7E` | `ERROR` | Either | Structured error code (expired, replay, invalid signature, cancelled). |
| `0x7F` | `CLOSE` | Either | Explicit session termination. |

---

## 4. Out-of-Band Pairing Code (`wallet-pair://v1`)

To prevent BLE man-in-the-middle attacks, pairing starts by displaying/pasting a signed or short-lived QR URI from the Windows 11 companion:

```
wallet-pair://v1?id=<peerId>&name=<urlEncoded>&pk=<base64urlSpki>&fp=<sha256HexPrefix>&ble=<serviceUuid>&ts=<epochSec>&exp=<epochSec>
```

Android validation rules (`WalletPairingPayload.parse`):
1. Scheme must equal `wallet-pair` and host must equal `v1`.
2. `id` (1..64 chars), `name` (1..48 chars), and valid UUID `ble` required.
3. `exp > ts` and `nowEpochSec <= exp` (reject expired codes).
4. `pk` must decode as a valid X.509 SPKI EC P-256 public key.
5. `fp` (≥ 8 hex chars) must match the prefix of `SHA-256(spkiDer)`.
6. Display the 8-character short code (`XXXX-XXXX`) on both screens for visual confirmation.

---

## 5. Session Channel Encryption

- **Key Agreement:** Ephemeral **ECDH P-256** (`secp256r1`).
- **Key Derivation:** **HKDF-SHA256** (RFC 5869) with separate directional info strings:
  - Phone → PC: `"WALLET-V1-P2C-AES256GCM"`
  - PC → Phone: `"WALLET-V1-C2P-AES256GCM"`
- **Cipher:** **AES-256-GCM**, 12-byte CSPRNG IV per message, 128-bit authentication tag.
- **Wire format:** `[12-byte IV][ciphertext || 16-byte GCM tag]`.
- Zero custom cryptography primitives.

---

## 6. Canonical Signing Transcript & Replay Protection

Before signing with the non-exportable `AndroidKeyStore` ECDSA P-256 key (`BIOMETRIC_STRONG` `CryptoObject`), Wallet constructs a deterministic, length-prefixed, big-endian transcript:

```
uint32_be(len) || utf8("WALLET-V1-AUTH")
uint32_be(len) || utf8(deviceId)
uint32_be(len) || utf8(keyId)
uint32_be(len) || bytes(sessionId)
uint32_be(len) || bytes(challenge >= 32 bytes)
int64_be(issuedAtMs)
int64_be(expiresAtMs)
uint32_be(len) || utf8(rpOrigin)
```

Replay & freshness rules enforced on **both** Android and Windows:
- Reject challenges shorter than 32 bytes.
- Reject `expiresAtMs <= issuedAtMs` or lifetimes exceeding 120 seconds (recommended TTL: **30 seconds**).
- Reject timestamps outside ±5 seconds clock skew.
- Reject any previously consumed `SHA-256(challenge)` nonce.
- Windows **must** generate a brand-new single-use challenge for every unlock attempt and **must** delete it immediately upon verification or timeout.
