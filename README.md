# Keverd Trust Banking

A Kotlin + Jetpack Compose banking demo that recognises returning devices with **Keverd**, backed by a **Node.js** API and Supabase.

The app includes four reference-designed screens—**Welcome, Home, Transfer, and Cards**—with device trust built into the banking journey rather than presented as a separate fingerprinting dashboard.

## What the demo proves

- A first allowed device is linked to the authenticated account.
- The same device can be recognised after sign-out/in and a new auth session.
- An IP address is retained as audit evidence, not used as the device identity key.
- A new or challenged device stays untrusted until email one-time-code verification succeeds.
- A simulated payment requires a fresh Keverd verification and a trusted device.
- A consumed Keverd event cannot be replayed for another check or payment.

> **No real money moves.** Transfers, card controls, balances, and merchant activity are clearly presented as demo data. The fingerprint artwork represents device trust; it does not claim Android BiometricPrompt authentication.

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
    N->>S: Validate Supabase JWT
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
| `server.js` | Node.js production entry point |
| `api/` | Express app, verification, validation, and trust services |
| `supabase/schema.sql` | Tables, RLS policies, and transactional Postgres functions |
| `test/` | Deterministic Node API and trust-flow tests |

## Setup

### 1. Prerequisites

- Node.js 22 or newer
- Android Studio with Android SDK 36 and JDK 17
- A Supabase project
- Keverd test keys: public `kv_pk_test_…` and secret `kv_sk_test_…`

### 2. Supabase

1. Run `supabase/schema.sql` in the Supabase SQL editor.
2. Enable Email under **Authentication → Providers**.
3. Configure email delivery. For a local prototype, email confirmation for initial sign-up can be disabled; the new-device step-up still needs to deliver an email OTP.
4. Keep the service-role key on the Node server. Never put it in `local.properties` or Android code.

The schema uses row-level security for user-owned history. Server-side RPCs consume each Keverd event once and update device state/history transactionally.

### 3. Node API

```bash
cp .env.example .env
# Fill in SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, and KEVERD_SECRET_KEY
npm ci
npm test
npm run dev
```

The API listens on `http://localhost:8080` by default.

### 4. Android

Copy `android/local.properties.example` to `android/local.properties` and set:

```properties
sdk.dir=C:\\Users\\YOUR_NAME\\AppData\\Local\\Android\\Sdk
KEVERD_PUBLIC_KEY=kv_pk_test_xxx
SUPABASE_URL=https://YOUR_PROJECT.supabase.co
SUPABASE_ANON_KEY=YOUR_PUBLIC_ANON_KEY
API_BASE_URL=http://10.0.2.2:8080
```

- `10.0.2.2` lets the Android emulator reach Node on the host machine. The included network exception is scoped to that emulator address; use HTTPS in production.
- On a physical phone, use the machine's LAN address for local development or a deployed HTTPS API URL, and adjust local network configuration accordingly.
- Open `android/` in Android Studio, sync, and run on an emulator or phone.

The standard Gradle 8.13 wrapper is included (with its JAR verified against Gradle's official checksum). From `android/`, use `./gradlew assembleDebug` on macOS/Linux or `gradlew.bat assembleDebug` on Windows when a JDK and Android SDK are configured.

## Five-minute demo script

### 1. Enrol the first device

Open the app, choose **Sign in**, enter the demo account credentials, consent to device verification, and continue. Home shows the first-device enrolled state. Open the device-trust panel to see the stable short device ID, first-seen timestamp, IP, and Keverd evidence.

### 2. Return in a new session

Sign out from **Profile**, then sign in again on the same emulator/phone. The app should show **Returning device recognised**. Compare the device ID and first-seen time with the previous activity; the sign-in count increases once per login, not on every screen refresh.

### 3. Change the network

Switch a physical phone between Wi-Fi and mobile data, or change the host/VPN egress used by an emulator. Sign in again and compare the previous/current IP evidence. The IP may change while the verified device identity remains the same.

### 4. Try a second device

Sign in to the same account on another emulator or phone. The app detects a new device and keeps **Send money** locked. Request the email code, enter it, and confirm the pending device. Only then can a fresh Keverd-verified demo payment succeed.

### 5. Test cleared app data separately

Use **Android Settings → Apps → Keverd Trust Banking → Storage → Clear data**, then sign in again. Record the actual result: returning if Keverd resolves the same device, or safe step-up if it does not. Do not use this scenario as a guaranteed identity claim.

## Tests and verification

```bash
# Deterministic API/trust tests; no live Keverd calls
npm test
```

The Node suite covers recognition, pending-device rechecks, replay, OTP challenge confirmation, protected-payment decisions, invalid verification responses, auth failures, and persistence/upstream errors.

For the Android keypad unit tests and debug build, run from `android/` on a machine with a JDK and Android SDK:

```bash
# macOS/Linux
./gradlew testDebugUnitTest assembleDebug

# Windows
gradlew.bat testDebugUnitTest assembleDebug
```

Build and run the Android app through Android Studio for Compose/UI verification.

Live recognition requires valid Keverd and Supabase configuration. Mocked tests do not prove that a particular Android build retains its Keverd identity after app-data clearing or across every device/model.

## Implementation notes and limitations

- `allow` permits the trusted flow; `soft_challenge` and `hard_challenge` require step-up; `block` denies it.
- Missing or unsupported verification results fail closed.
- Each payment collects a fresh event and verifies it server-side; Keverd verification is billable, so the app does not poll it merely to refresh the UI.
- Email OTP is a prototype step-up mechanism, not a claim of full banking-grade MFA or transaction signing.
- The Node service role bypasses RLS and must remain server-only.
- The Cards screen and merchant list are illustrative Compose UI. No card network or payment processor is connected.

## Keverd references

- [Quickstart](https://developer.keverd.com/quickstart)
- [Verify API](https://developer.keverd.com/api-reference/verify)
- [Node.js guide](https://developer.keverd.com/node-js)
