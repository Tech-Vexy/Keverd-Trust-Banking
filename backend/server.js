import "dotenv/config";
// Vercel detects the Express framework from a direct import in the project entrypoint.
import express from "express";
import { Keverd } from "@keverdjs/node";
import { createApp } from "./api/app.js";
import { createSupabaseAuth } from "./api/auth.js";
import { createPersistenceClient, resolveSupabaseSettings } from "./api/config.js";

const { KEVERD_SECRET_KEY, PORT = "8080", TRUST_PROXY = "false", OTP_MAX_AGE_SECONDS = "600", WEB_ORIGIN = "" } = process.env;
if (!KEVERD_SECRET_KEY) throw new Error("Missing env var KEVERD_SECRET_KEY");

const supabaseSettings = resolveSupabaseSettings();
if (!supabaseSettings.hasNewSecret && !supabaseSettings.legacyServiceRoleKey) {
  throw new Error("Missing env var SUPABASE_SECRET_KEY or SUPABASE_SERVICE_ROLE_KEY");
}

const port = Number(PORT);
const otpMaxAgeSeconds = Number(OTP_MAX_AGE_SECONDS);
if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("PORT must be a valid TCP port");
if (!Number.isInteger(otpMaxAgeSeconds) || otpMaxAgeSeconds < 60 || otpMaxAgeSeconds > 3600) {
  throw new Error("OTP_MAX_AGE_SECONDS must be an integer from 60 to 3600");
}

const keverd = new Keverd({ secretKey: KEVERD_SECRET_KEY });
const supabase = createPersistenceClient(supabaseSettings);
const auth = createSupabaseAuth(supabaseSettings, supabase.auth);

export const app = createApp({
  keverd,
  supabase,
  auth,
  trustProxy: TRUST_PROXY,
  webOrigin: WEB_ORIGIN,
  otpMaxAgeSeconds,
});

export default app;

// Vercel invokes the exported app as a function; local development uses the port listener.
if (process.env.VERCEL !== "1") {
  const server = app.listen(port, () => console.log(`Keverd Trust Banking API on :${port}`));

  let shuttingDown = false;
  function shutdown(signal) {
    if (shuttingDown) return;
    shuttingDown = true;
    console.log(`${signal} received; draining in-flight requests`);
    const forceExit = setTimeout(() => {
      console.error("Shutdown timed out after 10s; forcing exit");
      process.exit(1);
    }, 10_000);
    forceExit.unref();
    server.close((error) => {
      clearTimeout(forceExit);
      if (error) {
        console.error("HTTP server failed to close cleanly", error);
        process.exitCode = 1;
      }
    });
  }
  process.on("SIGTERM", () => shutdown("SIGTERM"));
  process.on("SIGINT", () => shutdown("SIGINT"));
}
