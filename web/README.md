# Keverd Trust Banking — browser demo

An optional React + TypeScript companion to the Android app. It exercises the same
Node API and Supabase-backed trust flow. It includes the Android app's home,
payments, cards, and profile areas, plus device recognition, email-OTP step-up,
and the protected demo-payment flow. No money moves.

## Setup

```bash
cp .env.example .env
# Fill in VITE_SUPABASE_URL, VITE_SUPABASE_PUBLISHABLE_KEY, and VITE_KEVERD_API_KEY.
npm ci
npm run dev
```

The dev server proxies `/api` to the Node API. The target defaults to
`http://localhost:8080`; override it with `VITE_API_PROXY_TARGET` if the API uses a
different port. In another terminal, start the API from the sibling `backend/`
directory with `cd ../backend && npm run dev`.
For deployment, route `/api` through a same-origin reverse proxy, or set
`VITE_API_BASE_URL` and configure the Node server's `WEB_ORIGIN` to the exact web
origin for CORS.

Use the public `sb_publishable_…` Supabase key and the `kv_pk_…` Keverd public key
only. Secret keys (`sb_secret_…`, `kv_sk_…`) belong on the Node server and must never
appear in this app or in `.env` files that ship to the browser.

## Scripts

| Command | Purpose |
|---|---|
| `npm run dev` | Vite dev server with the `/api` proxy |
| `npm run build` | Type-check and production build |
| `npm run lint` | Oxlint checks |

The project uses the Vite+ (`vite-plus`) toolchain. If your npm version does not
match `devEngines`, npm only warns; installation still proceeds.

## Scope

This remains a demo client. Supabase provisions a separate simulated account per
signup. The Node API serves its balance and recent transfers, and atomically debits
the demo balance only after a fresh Keverd check from a trusted device. No funds
move outside the demo database. Card controls remain illustrative. Supabase
manages browser authentication and stores the session in browser storage.
