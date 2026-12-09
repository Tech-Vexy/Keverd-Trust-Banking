import { useEffect, useRef, useState } from "react";
import type { Session } from "@supabase/supabase-js";
import { Keverd } from "@keverdjs/agent";
import { supabase } from "./supabase";
import "./App.css";

type Check = {
  status: "returning" | "new_device" | "first_login";
  device_id: string; ip: string; action: string;
  risk_score?: number; trust_score?: number; country?: string; step_up?: boolean; first_seen: string; last_seen: string; logins: number;
};
type Row = { created_at: string; device_id: string; ip: string; status: string };

const KEVERD_KEY = import.meta.env.VITE_KEVERD_API_KEY as string | undefined;
if (KEVERD_KEY) Keverd.init(KEVERD_KEY);

const MSG = {
  returning: "✅ Returning device",
  new_device: "⚠️ New device for this account: step-up required",
  first_login: "🆕 First sign-in: device registered",
};
const when = (t: string) => new Date(t).toLocaleString();

export default function App() {
  const [session, setSession] = useState<Session | null>(null);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [signUp, setSignUp] = useState(false);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState("");
  const [check, setCheck] = useState<Check | null>(null);
  const [rows, setRows] = useState<Row[]>([]);
  const checkedFor = useRef<string | null>(null);

  useEffect(() => {
    supabase.auth.getSession().then(({ data }) => setSession(data.session));
    const { data } = supabase.auth.onAuthStateChange((_e, s) => setSession(s));
    return () => data.subscription.unsubscribe();
  }, []);

  async function runCheck(token: string) {
    setBusy(true);
    setMsg("");
    try {
      const v = (await Keverd.getVisitorData()) as unknown as Record<string, string | undefined>;
      const res = await fetch("/api/device-check", {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
        body: JSON.stringify({ eventId: v.event_id ?? v.requestId }),
      });
      const d = await res.json();
      if (!res.ok) throw new Error(d.detail || "Device check failed");
      setCheck(d);
      const { data } = await supabase
        .from("logins")
        .select("created_at,device_id,ip,status")
        .order("created_at", { ascending: false })
        .limit(10);
      setRows((data as Row[]) ?? []);
    } catch (e) {
      setMsg(e instanceof Error ? e.message : String(e));
    }
    setBusy(false);
  }

  useEffect(() => {
    const id = session?.user.id ?? null;
    if (!session || checkedFor.current === id) return;
    checkedFor.current = id;
    void runCheck(session.access_token);
  }, [session]);

  async function submit() {
    setBusy(true);
    setMsg("");
    const { data, error } = signUp
      ? await supabase.auth.signUp({ email, password })
      : await supabase.auth.signInWithPassword({ email, password });
    if (error) setMsg(error.message);
    else if (signUp && !data.session) setMsg("Check your email to confirm your account, then sign in.");
    setBusy(false);
  }

  async function signOut() {
    await supabase.auth.signOut();
    checkedFor.current = null;
    setCheck(null);
    setRows([]);
  }

  return (
    <>
      <header>
        <div>Keverd <span>Trust Banking</span></div>
        {session && <button onClick={signOut}>Sign out</button>}
      </header>
      <main>
        {!session ? (
          <div className="card">
            <h3>{signUp ? "Create account" : "Sign in"}</h3>
            <input placeholder="Email" type="email" autoComplete="email" value={email}
              onChange={(e) => setEmail(e.target.value)} />
            <input placeholder="Password" type="password" autoComplete="current-password" value={password}
              onChange={(e) => setPassword(e.target.value)} />
            <button disabled={busy || !email || !password} onClick={submit}>
              {signUp ? "Sign up" : "Sign in"}
            </button>
            <button className="link" onClick={() => setSignUp(!signUp)}>
              {signUp ? "Have an account? Sign in" : "New here? Create an account"}
            </button>
          </div>
        ) : (
          <>
            <div className="card">
              {busy && !check && <p>Checking this device…</p>}
              {check && (
                <>
                  <span className={`badge ${check.status}`}>{MSG[check.status]}</span>
                  <p>Device ID<br /><code>{check.device_id}</code></p>
                  <p className="m">
                    IP now: {check.ip}<br />
                    First seen: {when(check.first_seen)}<br />
                    Last seen: {when(check.last_seen)} · {check.logins} check-ins<br />
                    Risk: {check.risk_score ?? "n/a"} · Trust: {check.trust_score ?? "n/a"} · Action: {check.action}{check.step_up ? " (step-up)" : ""}
                  </p>
                </>
              )}
              <button disabled={busy} onClick={() => session && runCheck(session.access_token)}>
                Re-check this device
              </button>
            </div>
            {rows.length > 0 && (
              <div className="card">
                <h3>Recent sign-ins</h3>
                <table>
                  <thead><tr><th>Time</th><th>Device</th><th>IP</th><th>Result</th></tr></thead>
                  <tbody>
                    {rows.map((r, i) => (
                      <tr key={i}>
                        <td>{when(r.created_at)}</td><td>{r.device_id.slice(0, 8)}…</td><td>{r.ip}</td><td>{r.status}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </>
        )}
        {msg && <p className="err">{msg}</p>}
      </main>
    </>
  );
}
