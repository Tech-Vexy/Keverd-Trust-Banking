import { verifyCredentials } from "@supabase/server/core";
import { supabaseEnv } from "./config.js";

/** Adapts verified Supabase JWT claims to the existing auth.getUser contract. */
export function createSupabaseAuth(settings, legacyAuth = null) {
  if (!settings.hasNewSecret && legacyAuth) return legacyAuth;

  const options = {
    auth: "user",
    audience: "authenticated",
    issuer: settings.issuer,
    env: supabaseEnv(settings),
  };

  return {
    async getUser(token) {
      try {
        const { data, error } = await verifyCredentials({ token, apikey: null }, options);
        if (error || !data?.userClaims?.id) {
          return {
            data: { user: null },
            error: {
              message: error?.message || "Invalid session",
              code: error?.code || "INVALID_JWT",
              status: error?.status || 401,
            },
          };
        }
        const claims = data.userClaims;
        return {
          data: {
            user: {
              id: claims.id,
              email: claims.email,
              role: claims.role,
              app_metadata: claims.appMetadata,
              user_metadata: claims.userMetadata,
            },
          },
          error: null,
        };
      } catch {
        return {
          data: { user: null },
          error: { message: "Authentication is temporarily unavailable", code: "AUTH_UNAVAILABLE", status: 503 },
        };
      }
    },
  };
}
