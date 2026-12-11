import { createClient } from "@supabase/supabase-js";

const url = (import.meta.env.VITE_SUPABASE_URL as string | undefined)?.trim();
const publishable = (import.meta.env.VITE_SUPABASE_PUBLISHABLE_KEY as string | undefined)?.trim();
const legacyAnon = (import.meta.env.VITE_SUPABASE_ANON_KEY as string | undefined)?.trim();
const key = publishable || legacyAnon;

if (!url || !key) {
  throw new Error(
    "Missing Supabase configuration. Set VITE_SUPABASE_URL and " +
      "VITE_SUPABASE_PUBLISHABLE_KEY (or VITE_SUPABASE_ANON_KEY) in web/.env.",
  );
}

export const supabase = createClient(url, key);
