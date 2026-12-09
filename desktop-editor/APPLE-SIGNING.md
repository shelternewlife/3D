# Apple certificate and provisioning-profile management

The Build Manager exposes a per-game Apple signing asset manager. It accepts an Apple-issued PKCS#12 certificate export (.p12/.pfx), its password, a matching .mobileprovision profile, the Apple Developer Team ID, and the app bundle identifier.

## Verification performed

1. Opens the PKCS#12 container and requires an accessible private signing key.
2. Checks the selected X.509 certificate validity dates and code-signing / Apple signing extended-key-usage identifiers.
3. Verifies the provisioning profile CMS signature with OpenSSL (`openssl cms -verify -inform DER -noverify`). This verifies the CMS signature/integrity but deliberately does not claim certificate-chain trust validation.
4. Parses the signed profile plist and checks its expiration date, TeamIdentifier, application-identifier entitlement and wildcard bundle-ID match.
5. Compares the selected certificate's SHA-1 fingerprint against the DER certificates embedded in DeveloperCertificates. A profile/certificate mismatch is rejected.
6. Reports profile UUID/name/type, certificate subject/expiry/fingerprint, Team ID, App ID and registered-device count.

OpenSSL must be available on PATH for profile verification. No Apple Developer credentials, private keys or certificate passwords are uploaded or sent to a service.

## Saved settings and secret handling

The Save action stores only canonical local file paths, Team ID and bundle ID in the game's `.devimpact/settings.properties`. It never stores the PKCS#12 password or private key. The password field is held in UI memory only for the verification operation. Keep the `.p12` file protected outside source control; do not commit certificates, provisioning profiles, or passwords.

## What this feature does not do

- It does not issue Apple certificates, create a CSR, access the Apple Developer portal, renew/revoke certificates, register devices, or create provisioning profiles. Those operations require the account holder and Apple's developer services.
- It does not install identities into the macOS login keychain or configure Xcode's signing team/profile automatically.
- It does not sign an app, create an archive, export an IPA, or establish App Store eligibility. On macOS, open the generated `.xcodeproj`, select the verified Team and profile in **Signing & Capabilities**, then build/archive with Xcode. Apple-issued credentials and the correct distribution profile remain required.
- CMS signature integrity is checked, but the verifier does not independently build and validate the complete Apple trust chain against the current Apple root/intermediate certificate store. Xcode/macOS remains the final signing authority.

The verifier rejects missing, expired, malformed, mismatched or non-signing assets rather than treating a file extension or entered Team ID as proof of validity.
