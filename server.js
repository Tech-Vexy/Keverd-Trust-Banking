import "dotenv/config";
import { Keverd } from "@keverdjs/node";
import { createClient } from "@supabase/supabase-js";
import { createApp } from "./api/app.js";

const {
  SUPABASE_URL,
  SUPABASE_SERVICE_ROLE_KEY,
  KEVERD_SECRET_KEY,
  PORT = "8080",
  TRUST_PROXY = "false",
  OTP_MAX_AGE_SECONDS = "600",
} = process.env;

for (const [name, value] of Object.entries({ SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, KEVERD_SECRET_KEY })) {
  if (!value) throw new Error(`Missing env var ${name}`);
}
const port = Number(PORT);
const otpMaxAgeSeconds = Number(OTP_MAX_AGE_SECONDS);
if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("PORT must be a valid TCP port");
if (!Number.isInteger(otpMaxAgeSeconds) || otpMaxAgeSeconds < 60 || otpMaxAgeSeconds > 3600) {
  throw new Error("OTP_MAX_AGE_SECONDS must be an integer from 60 to 3600");
}

const keverd = new Keverd({ secretKey: KEVERD_SECRET_KEY });
const supabase = createClient(SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, {
  auth: { persistSession: false, autoRefreshToken: false },
});

export const app = createApp({
  keverd,
  supabase,
  trustProxy: TRUST_PROXY,
  otpMaxAgeSeconds,
});

app.listen(port, () => console.log(`Keverd Trust Banking API on :${port}`));
