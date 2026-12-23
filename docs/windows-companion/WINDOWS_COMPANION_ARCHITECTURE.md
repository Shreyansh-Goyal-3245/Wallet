# Windows 11 Companion Architecture & Hardware Test Plan

> **Important Environment Note:** This Windows companion package is a **specification and starter reference** only. The AI Studio cloud environment runs Linux without Visual Studio, the Windows SDK, MSVC, or a physical Windows 11 PC—so the C++ DLL and companion service **cannot be compiled or tested here**. Build and verify it locally on a Windows 11 machine following the steps below.

---

## 1. Account Compatibility Reality Check

| Windows Account Type | Native FIDO2 Lock-Screen | Custom `WALLET-V1` Credential Provider |
| :--- | :--- | :--- |
| **Local Windows Account** (Offline) | No | **Primary target** |
| **Microsoft Personal Account (MSA)** | No (web/apps only) | Technically fragile; test carefully |
| **Microsoft Entra ID / Hybrid** | Yes (USB/NFC FIDO2 key + policy) | Often blocked by Intune / GPO baselines |

---

## 2. Two-Component Windows Architecture

1. **Wallet Companion Windows Service (SYSTEM / LocalService)**
   - Advertises GATT Service `8e2f0001-4a7b-4f10-9c31-6d4b7a2c1001` via WinRT `GattServiceProvider`.
   - Implements the `WALLET-V1` CRC-8 frame assembler, ECDH P-256 + HKDF-SHA256 + AES-256-GCM session channel, and Windows CNG (`BCryptVerifySignature`) ECDSA P-256 verification.
   - Generates fresh 32-byte challenges via `BCryptGenRandom` with a strict 30-second TTL and single-use replay table.
   - Communicates with the Credential Provider solely over a **locked-down local Named Pipe** (`\\.\pipe\WalletCompanionAuthV1`) restricted with an ACL permitting only `SYSTEM` / `Winlogon` / `LogonUI`.

2. **V2 Windows Credential Provider (`ICredentialProviderCredential2` C++ COM DLL)**
   - Compiled explicitly as **x64** (or **ARM64** on Snapdragon PCs)—never "Any CPU".
   - Implements `ICredentialProviderCredential2::GetUserSid` so the **Wallet** sign-in option appears directly beneath the linked Windows user tile.
   - Calls the Companion Service over the Named Pipe to request a phone challenge-response check.
   - **Never stores plaintext passwords.** To satisfy `LsaLogonUser` on a local account, the companion must seal the logon secret using **Machine-context DPAPI** (`CryptProtectData` with `CRYPTPROTECT_LOCAL_MACHINE`, backed by TPM 2.0 on Windows 11) and unseal it **only inside the isolated verified response path**, clearing buffers via `SecureZeroMemory`.
   - **Always preserve standard Windows Password / PIN sign-in** as an active tile so you cannot lock yourself out.

---

## 3. Code Signing & Safe Development Setup

- Production Windows 11 builds require signing the Credential Provider DLL with a trusted code-signing certificate.
- During local testing in a disposable VM or backed-up PC only:
  ```powershell
  bcdedit /set testsigning on
  ```
- Registration paths (Administrator PowerShell):
  - `HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\Authentication\Credential Providers\{YOUR-GUID}`
  - Copy signed/test-signed x64 DLL to `C:\Windows\System32\WalletCredentialProvider.dll`

### Mandatory Lockout Recovery Plan (Prepare BEFORE Installing)
1. **Create a Windows System Restore Point** and verify your local admin password works.
2. Confirm you can boot into **Windows Safe Mode** (Shift + Restart → Troubleshoot → Advanced → Startup Settings → F4).
3. If `LogonUI.exe` fails or crashes, boot Safe Mode (or Recovery Command Prompt) and remove the provider registry key:
   ```cmd
   reg delete "HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\Authentication\Credential Providers\{YOUR-GUID}" /f
   del "C:\Windows\System32\WalletCredentialProvider.dll"
   ```
4. Never disable Microsoft's built-in Password or PIN credential providers during development.

---

## 4. Physical Hardware Verification Checklist (Redmi Note 13 Pro+ ↔ Windows 11)

Run these tests directly on your real devices:

1. **Keystore Tier Check (Redmi Note 13 Pro+):**
   - Install Wallet v0.3.0, add a device card, open **Security** and **Device Info**.
   - Verify Wallet reports **`TEE backed`** (MediaTek Dimensity 7200-Ultra uses ARM TrustZone TEE rather than a discrete StrongBox chip) and shows a valid 8-char key check code (`XXXX-XXXX`).
2. **Action-Based Biometrics (No Launch Lock):**
   - Close and reopen Wallet — confirm **no** biometric prompt appears on app launch, card browsing, or theme settings.
   - Toggle **Settings → Action-based biometrics** ON.
   - Confirm biometric prompt appears on **Add Device** and **Remove Device** (and cancel leaves data unchanged).
   - Toggle **Action-based biometrics** OFF — confirm Add/Remove succeed cleanly without prompting.
3. **Biometric Enrollment Invalidation Test (Key-bound keys):**
   - Verify enrolling a new fingerprint causes Wallet to report key invalidation clearly rather than crashing or silently bypassing protection.
4. **Offline BLE Permissions & Discovery:**
   - Open **Add → Bluetooth → Scan for companion**.
   - Confirm Android 12+ requests **Nearby devices** (`BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` / `BLUETOOTH_ADVERTISE`) with **no Location permission prompt**.
   - Confirm with no companion running, Wallet honestly reports *"No nearby Windows 11 Wallet companion was found"*.
   - Confirm turning Bluetooth OFF reports *"Bluetooth off"* honestly.
5. **QR URI Validation Test:**
   - Open **Add → QR → Verify code**.
   - Paste an expired or tampered `wallet-pair://v1?...` URI — confirm Wallet rejects it with an explicit error.
   - Paste a valid fresh URI matching the EC P-256 public key fingerprint — confirm Wallet displays **`Code verified (XXXX-XXXX)`**.
6. **Glance Widget Test:**
   - Add the Wallet home-screen widget; verify it reflects Dark Titanium / Light Metallic theme and shows honest pairing status.
   - Tap **Authenticate** on the widget — confirm `WidgetAuthActivity` opens standalone (no removal button, no fake success).
7. **End-to-End Companion Test (After Building Windows Companion):**
   - Pair via QR fingerprint match + `PAIR_HELLO` / `PAIR_ACK`.
   - Lock Windows 11 (`Win + L`), choose the Wallet sign-in tile, approve the biometric prompt on Redmi Note 13 Pro+, and verify:
     - Stale/replayed challenges are rejected.
     - Cancelling biometric keeps Windows locked.
     - Turning off Bluetooth keeps normal Password/PIN login working.
