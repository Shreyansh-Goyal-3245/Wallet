// ============================================================================
// Wallet v1 — Windows 11 V2 Credential Provider Reference Skeleton (C++ COM DLL)
// ============================================================================
// STATUS: Uncompiled reference architecture ONLY.
// Requires Visual Studio 2022+ with Windows 11 SDK (x64 or ARM64 target).
// Cannot be compiled inside the Linux Android build environment.
//
// WARNING:
// - Never store plaintext passwords in files or the registry.
// - Never disable built-in Windows Password/PIN credential providers.
// - Always prepare a System Restore Point and Safe Mode recovery procedure
//   before registering any DLL under HKLM\...\Authentication\Credential Providers.
// ============================================================================

#pragma once

#include <windows.h>
#include <credentialprovider.h>
#include <wincrypt.h>
#include <bcrypt.h>

// Replace with your own generated CLSID before building.
// {00000000-0000-0000-0000-000000000000}
static const GUID CLSID_WalletCredentialProvider =
    { 0x00000000, 0x0000, 0x0000, { 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 } };

static const wchar_t* kWalletCompanionPipeName = L"\\\\.\\pipe\\WalletCompanionAuthV1";

// Minimal structural outline of the V2 user-bound credential object.
// Implementing ICredentialProviderCredential2::GetUserSid anchors the tile
// beneath the linked local Windows user account in LogonUI.exe.
class WalletCredentialV2 : public ICredentialProviderCredential2 {
public:
    // TODO(Windows build): Implement IUnknown (QueryInterface, AddRef, Release)
    // TODO(Windows build): Implement ICredentialProviderCredential methods:
    //   Advise, UnAdvise, SetSelected, SetDeselected, GetFieldState,
    //   GetStringValue, GetBitmapValue, GetCheckboxValue, GetSubmitButtonValue,
    //   GetComboBoxValueCount, GetComboBoxValueAt, SetStringValue,
    //   SetCheckboxValue, SetComboBoxSelectedValue, CommandLinkClicked,
    //   GetSerialization, ReportResult.

    // ICredentialProviderCredential2: binds tile to specific Windows user SID.
    IFACEMETHODIMP GetUserSid(_Outptr_result_nullonfailure_ PWSTR* ppszSid) override {
        if (!ppszSid) return E_POINTER;
        *ppszSid = nullptr;
        if (!m_userSid) return E_UNEXPECTED;
        return SHStrDupW(m_userSid, ppszSid);
    }

    // Security pattern for GetSerialization:
    // 1. Open restricted Named Pipe (kWalletCompanionPipeName) owned by SYSTEM.
    // 2. Request a WALLET-V1 challenge-response session targeting m_userSid.
    // 3. Companion Service sends fresh 32-byte BCryptGenRandom nonce over BLE.
    // 4. Companion Service verifies DER ECDSA P-256 signature via BCryptVerifySignature
    //    against the pinned Android Keystore public key using the canonical transcript.
    // 5. ONLY upon verified signature + TTL + non-replay match, unseal the
    //    machine-context DPAPI/TPM blob (CryptUnprotectData) inside the service,
    //    pack KERB_INTERACTIVE_UNLOCK_LOGON, and wipe temporary buffers via SecureZeroMemory.
    // 6. On timeout, cancel, or verification failure, return CPGSR_NO_CREDENTIAL_NOT_FINISHED
    //    with an honest status message; built-in Password/PIN remains immediately usable.

private:
    PWSTR m_userSid = nullptr;
};
