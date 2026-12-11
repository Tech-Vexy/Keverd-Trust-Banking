import test from "node:test";
import assert from "node:assert/strict";
import { createPersistenceClient, resolveSupabaseSettings, supabaseIssuer } from "../api/config.js";

const URL = "https://project.test/";

test("new Supabase settings resolve singular keys and derived issuer/JWKS", () => {
  const settings = resolveSupabaseSettings({
    SUPABASE_URL: URL,
    SUPABASE_PUBLISHABLE_KEY: "sb_publishable_single",
    SUPABASE_SECRET_KEY: "sb_secret_single",
    SUPABASE_SERVICE_ROLE_KEY: "legacy-service-role",
  });
  assert.equal(settings.url, "https://project.test");
  assert.equal(settings.issuer, "https://project.test/auth/v1");
  assert.equal(settings.jwks.href, "https://project.test/auth/v1/.well-known/jwks.json");
  assert.deepEqual(settings.secretKeys, { default: "sb_secret_single" });
  assert.deepEqual(settings.publishableKeys, { default: "sb_publishable_single" });
  assert.equal(settings.hasNewSecret, true);
  assert.equal(settings.legacyServiceRoleKey, "legacy-service-role");
  assert.equal(supabaseIssuer(URL), settings.issuer);
});

test("named key sets take priority and inline JWKS arrays are normalized", () => {
  const settings = resolveSupabaseSettings({
    SUPABASE_URL: URL,
    SUPABASE_SECRET_KEY: "sb_secret_single",
    SUPABASE_SECRET_KEYS: '{"mobile":"sb_secret_mobile"}',
    SUPABASE_PUBLISHABLE_KEY: "sb_publishable_single",
    SUPABASE_PUBLISHABLE_KEYS: '{"mobile":"sb_publishable_mobile"}',
    SUPABASE_JWKS: '[{"kty":"EC","kid":"local"}]',
  });
  assert.deepEqual(settings.secretKeys, { mobile: "sb_secret_mobile" });
  assert.deepEqual(settings.publishableKeys, { mobile: "sb_publishable_mobile" });
  assert.deepEqual(settings.jwks, { keys: [{ kty: "EC", kid: "local" }] });
});

test("persistence uses the new admin client when a new secret exists", () => {
  const settings = resolveSupabaseSettings({ SUPABASE_URL: URL, SUPABASE_SECRET_KEY: "sb_secret_new" });
  let adminArgs;
  const client = createPersistenceClient(settings, {
    admin: (args) => { adminArgs = args; return { kind: "admin" }; },
    legacy: () => { throw new Error("legacy should not be used"); },
  });
  assert.equal(client.kind, "admin");
  assert.equal(adminArgs.env.url, "https://project.test");
  assert.deepEqual(adminArgs.env.secretKeys, { default: "sb_secret_new" });
});

test("persistence retains the legacy client as a fallback", () => {
  const settings = resolveSupabaseSettings({ SUPABASE_URL: URL, SUPABASE_SERVICE_ROLE_KEY: "legacy-key" });
  let legacyArgs;
  const client = createPersistenceClient(settings, {
    admin: () => { throw new Error("admin should not be used"); },
    legacy: (...args) => { legacyArgs = args; return { kind: "legacy" }; },
  });
  assert.equal(client.kind, "legacy");
  assert.equal(legacyArgs[0], "https://project.test");
  assert.equal(legacyArgs[1], "legacy-key");
  assert.deepEqual(legacyArgs[2].auth, { persistSession: false, autoRefreshToken: false });
});

test("configuration errors fail before starting the API", () => {
  assert.throws(() => resolveSupabaseSettings({}), /SUPABASE_URL/);
  assert.throws(() => resolveSupabaseSettings({ SUPABASE_URL: URL, SUPABASE_SECRET_KEYS: "[]" }), /JSON object/);
  const noPersistence = resolveSupabaseSettings({ SUPABASE_URL: URL });
  assert.throws(() => createPersistenceClient(noPersistence), /SUPABASE_SECRET_KEY or SUPABASE_SERVICE_ROLE_KEY/);
});
