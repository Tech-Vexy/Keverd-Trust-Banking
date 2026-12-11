import { createAdminClient } from "@supabase/server/core";
import { createClient } from "@supabase/supabase-js";

function requiredUrl(value) {
  const normalized = typeof value === "string" ? value.trim().replace(/\/+$/, "") : "";
  if (!normalized) throw new Error("Missing env var SUPABASE_URL");
  const url = new URL(normalized);
  if (url.protocol !== "https:" && url.protocol !== "http:") {
    throw new Error("SUPABASE_URL must be an HTTP(S) URL");
  }
  return normalized;
}

function namedKeys(singular, plural, variableName) {
  if (plural?.trim()) {
    const parsed = JSON.parse(plural);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      throw new Error(`${variableName} must be a JSON object of named keys`);
    }
    return Object.fromEntries(Object.entries(parsed).filter(([, value]) => (
      typeof value === "string" && value.trim()
    )).map(([name, value]) => [name, value.trim()]));
  }
  return singular?.trim() ? { default: singular.trim() } : {};
}

function jwksSource(env, url) {
  if (env.SUPABASE_JWKS?.trim()) {
    const parsed = JSON.parse(env.SUPABASE_JWKS);
    return Array.isArray(parsed) ? { keys: parsed } : parsed;
  }
  return new URL(env.SUPABASE_JWKS_URL?.trim() || `${url}/auth/v1/.well-known/jwks.json`);
}

export function supabaseIssuer(url) {
  return `${requiredUrl(url)}/auth/v1`;
}

export function resolveSupabaseSettings(env = process.env) {
  const url = requiredUrl(env.SUPABASE_URL);
  const secretKeys = namedKeys(env.SUPABASE_SECRET_KEY, env.SUPABASE_SECRET_KEYS, "SUPABASE_SECRET_KEYS");
  const publishableKeys = namedKeys(
    env.SUPABASE_PUBLISHABLE_KEY,
    env.SUPABASE_PUBLISHABLE_KEYS,
    "SUPABASE_PUBLISHABLE_KEYS",
  );
  return {
    url,
    issuer: supabaseIssuer(url),
    jwks: jwksSource(env, url),
    secretKeys,
    publishableKeys,
    hasNewSecret: Object.keys(secretKeys).length > 0,
    legacyServiceRoleKey: env.SUPABASE_SERVICE_ROLE_KEY?.trim() || null,
  };
}

export function supabaseEnv(settings) {
  return {
    url: settings.url,
    jwks: settings.jwks,
    secretKeys: settings.secretKeys,
    publishableKeys: settings.publishableKeys,
  };
}

export function createPersistenceClient(settings, factories = {}) {
  const adminFactory = factories.admin ?? createAdminClient;
  const legacyFactory = factories.legacy ?? createClient;
  if (settings.hasNewSecret) return adminFactory({ env: supabaseEnv(settings) });
  if (!settings.legacyServiceRoleKey) {
    throw new Error("Missing env var SUPABASE_SECRET_KEY or SUPABASE_SERVICE_ROLE_KEY");
  }
  return legacyFactory(settings.url, settings.legacyServiceRoleKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
}
