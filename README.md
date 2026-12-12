# Keverd Trust Banking

A Kotlin + Jetpack Compose banking demo that recognises returning devices with **Keverd**, backed by a **Node.js** API and Supabase.

The app includes four reference-designed screens—**Welcome, Home, Transfer, and Cards**—with device trust built into the banking journey rather than presented as a separate fingerprinting dashboard.

## What the demo proves

- A first allowed device is linked to the authenticated account.
- The same device can be recognised after sign-out/in and a new auth session.
- An IP address is retained as audit evidence, not used as the device identity key.
- A new or challenged device stays untrusted until email one-time-code verification succeeds.
- A simulated transfer requires a fresh Keverd verification and a trusted device.
- Each Supabase signup provisions a personal USD demo account. Transfers debit its persistent demo balance and appear in its history.
- A consumed Keverd event cannot be replayed for another check or payment.

> **No real money moves.** Accounts start with a simulated $12,480 balance. Transfers update only the demo ledger in Supabase; there is no bank rail or payment processor. Card controls and merchant activity remain illustrative. The fingerprint artwork represents device trust; it does not claim Android BiometricPrompt authentication.

## Architecture

```mermaid
sequenceDiagram
    participant A as Android / Compose
    participant S as Supabase Auth + Postgres
    participant K as Keverd
    participant N as Node.js API

    A->>S: Email + password sign-in
    S-->>A: Supabase access token
    A->>K: verifyLogin (login context + device signals)
    K-->>A: Collection event ID
    A->>N: JWT + event ID /api/device-check
    N->>N: Verify JWT (JWKS or legacy getUser)
    N->>K: verify(event ID) with server secret
    K-->>N: Device identity + risk decision
    N->>S: Atomic event consumption + device/history update
    N-->>A: Returning / enrolled / verification required

    opt New or challenged device
        A->>S: Request + verify email OTP
        A->>N: OTP-authenticated JWT + challenge ID
        N->>S: Consume challenge and trust pending device
    end

    A->>K: Fresh collection for demo payment
    A->>N: JWT + fresh event ID + amount
    N->>K: Server verification
    N->>S: Authorise atomically only for trusted device + allow
```

### Recognition boundary

The server verifies the **collection event UUID** with `@keverdjs/node`. It does not accept a browser- or app-supplied persistent device ID as proof. The verified `visitor_id`/`fingerprint` is matched within the authenticated user's enrolled devices.

- **New Supabase session:** not part of device matching.
- **Changed IP/network:** shown in activity history; not used as the local matching key.
- **Cookies:** irrelevant to the native Android app's device match.
- **Cleared app data:** a live test scenario, not an unconditional promise. Keverd's public docs do not guarantee identifier continuity after app storage is cleared. If the identifier changes, the app should safely require step-up instead of pretending recognition succeeded.

## Project layout

| Path | Purpose |
|---|---|
| `android/` | Native Android app, Kotlin + Jetpack Compose, minimum API 24 |
| `web/` | Responsive browser client, React + TypeScript |
| `backend/` | Independent Node.js API project for local development and Vercel deployment |
| `backend/server.js` | Express production entry point |
| `backend/api/` | Express app, verification, validation, and trust services |
| `backend/test/` | Deterministic Node API and trust-flow tests |
| `supabase/schema.sql` | Tables, RLS policies, and transactional Postgres functions |

## Setup

### 1. Prerequisites

- Node.js 22 or newer
- Android Studio with Android SDK 36 and JDK 17
- A Supabase project
- Keverd test keys: public `kv_pk_test_…` and secret `kv_sk_test_…`

### 2. Supabase

1. Link the Supabase CLI to the project, then run `supabase db push --remote` to apply the versioned files in `supabase/migrations/`. `supabase/schema.sql` is the readable schema reference and SQL Editor fallback. Signup provisions the demo account through an Auth-user trigger; existing users are backfilled.
2. Enable Email under **Authentication → Providers**.
3. Configure email delivery. For a local prototype, email confirmation for initial sign-up can be disabled; the new-device step-up still needs to deliver an email OTP. The client already supports account creation, password sign-in, and OTP step-up for an existing account.
4. Use a new-format `sb_secret_…` key for the Node admin/RPC client. Keep it and any legacy service-role key on the server only—never in `local.properties` or Android code.
5. Configure Supabase JWT signing keys for local JWKS verification. The Android app uses only the public `sb_publishable_…` key.

The schema uses row-level security for user-owned history. Server-side RPCs consume each Keverd event once and update device state/history transactionally.

With a new secret configured, `@supabase/server` verifies Bearer JWTs against the project's JWKS, expected issuer, and `authenticated` audience, and creates the elevated RPC client. If only the legacy service-role configuration exists, the backend retains the previous hosted `supabase.auth.getUser()` and persistence behavior. The new verifier supports JWKS-based signing keys; legacy HS256 user tokens require that legacy fallback or a signing-key migration.

### 3. Node API

```bash
cd backend
cp .env.example .env
# Fill in SUPABASE_URL, SUPABASE_SECRET_KEY, SUPABASE_JWKS_URL, and KEVERD_SECRET_KEY
npm ci
npm test
npm run dev
```

The API listens on `http://localhost:8080` by default.

### 4. Android

Copy `android/local.properties.example` to `android/local.properties` and set:

```properties
sdk.dir=C\:\\Users\\YOUR_NAME\\AppData\\Local\\Android\\Sdk
KEVERD_PUBLIC_KEY=kv_pk_test_xxx
SUPABASE_URL=https://YOUR_PROJECT.supabase.co
SUPABASE_PUBLISHABLE_KEY=sb_publishable_xxx
# SUPABASE_ANON_KEY=legacy_public_anon_key  # fallback when the new property is blank
API_BASE_URL=http://10.0.2.2:8080
```

- `10.0.2.2` lets the Android emulator reach Node on the host machine. The included network exception is scoped to that emulator address; use HTTPS in production.
- On a physical phone, use the machine's LAN address for local development or a deployed HTTPS API URL, and adjust local network configuration accordingly.
- Open `android/` in Android Studio, sync, and run on an emulator or phone.

### 5. Web

```bash
cd web
cp .env.example .env
# Set VITE_SUPABASE_URL, VITE_SUPABASE_PUBLISHABLE_KEY, and VITE_KEVERD_API_KEY
npm ci
npm run dev
```

The web development server proxies `/api` to the Node.js backend at `http://localhost:8080` by default. Start the API from `backend/` first. Set `VITE_API_PROXY_TARGET` when the local API listens elsewhere. For deployment, configure Vercel with `backend/` as the API project's root directory and `web/` as the web project's root directory. For a deployed web client, either route `/api` through a same-origin reverse proxy or set `VITE_API_BASE_URL` to the Node API origin and configure the backend's `WEB_ORIGIN` to the exact web origin. Both clients use `/api/device-check`, `/api/device-check/confirm`, and `/api/demo-payment`. Account data is returned inside successful trusted-device checks, OTP confirmations, and authorized payment responses. The legacy `/api/account` route rejects JWT-only requests. Supabase handles client authentication and account signup; the backend verifies Keverd events and authorizes/debits transfers transactionally. Only public Supabase and Keverd keys belong in the web build.

Build the backend container from the repository root with `docker build -f backend/Dockerfile backend`.

The standard Gradle 8.13 wrapper is included (with its JAR verified against Gradle's official checksum). From `android/`, use `./gradlew assembleDebug` on macOS/Linux or `gradlew.bat assembleDebug` on Windows when a JDK and Android SDK are configured.

## Five-minute demo script

### 1. Enrol the first device

Open the app, choose **Create account**, register with an email address and password, and confirm the email if Supabase requires it. Sign in, consent to device verification, and continue. Signup creates a separate demo account with an initial simulated balance. Home shows the first-device enrolled state. Open the device-trust panel to see the device ID, first-seen timestamp, IP, and Keverd evidence.

### 2. Return in a new session

Sign out from **Profile**, then sign in again on the same emulator/phone. The app should show **Returning device recognised**. Compare the device ID and first-seen time with the previous activity; the sign-in count increases once per login, not on every screen refresh.

### 3. Change the network

Switch a physical phone between Wi-Fi and mobile data, or change the host/VPN egress used by an emulator. Sign in again and compare the previous/current IP evidence. The IP may change while the verified device identity remains the same.

### 4. Try a second device

Sign in to the same account on another emulator or phone. The app detects a new device and keeps **Send money** locked. Request the email code, enter it, and confirm the pending device. Only then can a fresh Keverd-verified demo transfer succeed. The account balance decreases and the transfer appears in recent activity.

### 5. Test cleared app data separately

Use **Android Settings → Apps → Keverd Trust Banking → Storage → Clear data**, then sign in again. Record the actual result: returning if Keverd resolves the same device, or safe step-up if it does not. Do not use this scenario as a guaranteed identity claim.

## Tests and verification

```bash
# Deterministic API/trust tests; no live Keverd calls
npm test
```

The Node suite covers recognition, pending-device rechecks, replay, OTP challenge confirmation, protected-payment decisions, invalid verification responses, auth failures, and persistence/upstream errors. Additional local ES256/JWKS tests cover valid tokens, bad signatures, issuer/audience/expiry checks, JWKS outages, environment fallbacks, and RPC-client selection without contacting a real Supabase project.

For the Android keypad unit tests and debug build, run from `android/` on a machine with a JDK and Android SDK:

```bash
# macOS/Linux
./gradlew testDebugUnitTest assembleDebug

# Windows
gradlew.bat testDebugUnitTest assembleDebug
```

Build and run the Android app through Android Studio for Compose/UI verification.

Live recognition requires valid Keverd and Supabase configuration. Mocked tests do not prove that a particular Android build retains its Keverd identity after app-data clearing or across every device/model.

## Android SDK packaging note

The published `com.keverd:fraud-sdk:1.0.0` AAR currently contains an empty `classes.jar`, so the matching official `sources` artifact is vendored under `android/app/src/main/java/com/keverd/sdk` and compiled directly into the app. The binary package is retained only for its dependencies and resources. Remove this workaround after Keverd publishes a corrected binary AAR.

The vendored sources carry a local patch for payload encryption: `network/PayloadCrypto.kt` implements the `ECDH-P256-AES256GCM` envelope that Keverd's `/v2/fingerprint` requires (ephemeral ECDH P-256 key agreement against `GET /v2/crypto/public-key`, HKDF-SHA256 with info `keverd.fp.v1`, AES-256-GCM), matching the wire format produced by `@keverdjs/agent`. Requests also include a persisted `install_token`, as the web agent does. When the crypto endpoint reports encryption disabled, the SDK falls back to the legacy plaintext body. Re-apply or drop this patch when an envelope-capable SDK release ships.

## Implementation notes and limitations

- `allow` permits the trusted flow; `soft_challenge` and `hard_challenge` require step-up; `block` denies it.
- Missing or unsupported verification results fail closed.
- Each payment collects a fresh event and verifies it server-side; Keverd verification is billable, so the app does not poll it merely to refresh the UI.
- Email OTP is a prototype step-up mechanism, not a claim of full banking-grade MFA or transaction signing.
- The Node secret/admin client (or legacy service-role fallback) bypasses RLS and must remain server-only. Publishable keys belong in Android; secret keys and JWKS settings do not.
- The Cards screen and merchant list are illustrative Compose UI. No card network or payment processor is connected.

## Keverd references

- [Quickstart](https://developer.keverd.com/quickstart)
- [Verify API](https://developer.keverd.com/api-reference/verify)
- [Node.js guide](https://developer.keverd.com/node-js)

# Android Keverd collection issue

The Android app previously used `Keverd.verifyLogin()` for device collection. On the affected device, the SDK returned:

```text
Keverd INVALID_REQUEST: Request body must be an encrypted envelope
```

The web app collects its event ID with `Keverd.getVisitorData()` and then sends that ID to the banking backend for authoritative verification. Android now follows the same documented collection flow. Login-context collection through `verifyLogin()` is optional and is not required for backend device verification. The backend continues to verify the event ID with its server-side secret key.

Both Android collection methods post to Keverd's `/v2/fingerprint`, which now rejects plaintext bodies. The vendored SDK patch described above wraps the `{ signals, login, install_token }` payload in the encrypted envelope before posting, so collection succeeds and returns an `eventId` for `/api/device-check`.
