import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { once } from "node:events";
import { randomUUID } from "node:crypto";
import { generateKeyPair, exportJWK, SignJWT } from "jose";
import { createApp } from "../api/app.js";
import { createSupabaseAuth } from "../api/auth.js";
import { resolveSupabaseSettings } from "../api/config.js";
import { FakeRepository } from "./fakes.js";

const USER_ID = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const PROJECT_URL = "https://project.test";
const ISSUER = `${PROJECT_URL}/auth/v1`;
const KEY_ID = "local-test-key";
const { publicKey, privateKey } = await generateKeyPair("ES256");
const publicJwk = { ...await exportJWK(publicKey), kid: KEY_ID, use: "sig", alg: "ES256" };

function settings(overrides = {}) {
  return resolveSupabaseSettings({
    SUPABASE_URL: PROJECT_URL,
    SUPABASE_JWKS: JSON.stringify({ keys: [publicJwk] }),
    SUPABASE_SECRET_KEY: "sb_secret_local_test",
    ...overrides,
  });
}

async function jwt({ key = privateKey, issuer = ISSUER, audience = "authenticated", issuedAt, expiresAt } = {}) {
  const now = Math.floor(Date.now() / 1000);
  return new SignJWT({ role: "authenticated", email: "person@example.test" })
    .setProtectedHeader({ alg: "ES256", kid: KEY_ID, typ: "JWT" })
    .setSubject(USER_ID)
    .setIssuer(issuer)
    .setAudience(audience)
    .setIssuedAt(issuedAt ?? now - 10)
    .setExpirationTime(expiresAt ?? now + 300)
    .setJti(randomUUID())
    .sign(key);
}

test("JWKS auth adapter returns normalized user claims for a valid token", async () => {
  const result = await createSupabaseAuth(settings()).getUser(await jwt());
  assert.equal(result.error, null);
  assert.equal(result.data.user.id, USER_ID);
  assert.equal(result.data.user.email, "person@example.test");
  assert.equal(result.data.user.role, "authenticated");
});

test("JWKS auth adapter rejects a token signed by a different key", async () => {
  const other = await generateKeyPair("ES256");
  const result = await createSupabaseAuth(settings()).getUser(await jwt({ key: other.privateKey }));
  assert.equal(result.data.user, null);
  assert.equal(result.error.status, 401);
});

test("JWKS auth adapter rejects wrong issuer, audience, and expired tokens", async (t) => {
  const cases = [
    ["issuer", { issuer: "https://other.example/auth/v1" }],
    ["audience", { audience: "admin" }],
    ["expiry", { issuedAt: Math.floor(Date.now() / 1000) - 600, expiresAt: Math.floor(Date.now() / 1000) - 300 }],
  ];
  for (const [name, options] of cases) {
    await t.test(name, async () => {
      const result = await createSupabaseAuth(settings()).getUser(await jwt(options));
      assert.equal(result.data.user, null);
      assert.equal(result.error.status, 401);
    });
  }
});

test("JWKS fetch failures remain server availability errors", async (t) => {
  const server = createServer((req, res) => {
    res.writeHead(500, { "content-type": "application/json" });
    res.end(JSON.stringify({ error: "unavailable" }));
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => new Promise((resolve) => server.close(resolve)));
  const configured = settings({
    SUPABASE_JWKS: undefined,
    SUPABASE_JWKS_URL: `http://127.0.0.1:${server.address().port}/jwks.json`,
  });
  const result = await createSupabaseAuth(configured).getUser(await jwt());
  assert.equal(result.data.user, null);
  assert.ok(result.error.status >= 500);
});

test("Express maps auth adapter 5xx responses to 503 AUTH_UNAVAILABLE", async (t) => {
  const app = createApp({
    keverd: { async verify() { throw new Error("Should not reach Keverd"); } },
    auth: { async getUser() { return { data: { user: null }, error: { status: 500 } }; } },
    repository: new FakeRepository(() => new Date()),
    rateLimit: false,
    logger: { error() {} },
  });
  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => new Promise((resolve) => server.close(resolve)));
  const response = await fetch(`http://127.0.0.1:${server.address().port}/api/device-check`, {
    method: "POST",
    headers: { "content-type": "application/json", authorization: "Bearer token" },
    body: JSON.stringify({ eventId: randomUUID() }),
  });
  assert.equal(response.status, 503);
  assert.deepEqual(await response.json(), { error: "Authentication is temporarily unavailable", code: "AUTH_UNAVAILABLE" });
});

test("legacy-only configuration retains hosted supabase-js authentication", () => {
  const legacyAuth = { async getUser() { return { data: { user: { id: USER_ID } }, error: null }; } };
  const configured = settings({ SUPABASE_SECRET_KEY: undefined, SUPABASE_SERVICE_ROLE_KEY: "legacy-key" });
  assert.equal(createSupabaseAuth(configured, legacyAuth), legacyAuth);
});
