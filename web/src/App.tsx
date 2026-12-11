import { useEffect, useRef, useState } from "react";
import type { Session } from "@supabase/supabase-js";
import { Keverd } from "@keverdjs/agent";
import { supabase } from "./supabase";
import "./App.css";

type HistoryRow = {
  created_at: string;
  device_id: string;
  ip: string;
  status: string;
  action: string;
  kind: string;
};

type Check = {
  status: string;
  device_id: string;
  ip: string;
  action: string;
  reasons?: string[];
  step_up?: boolean;
  trusted?: boolean;
  challenge_id?: string | null;
  risk_score?: number | null;
  trust_score?: number | null;
  country?: string | null;
  keverd_times_seen?: number;
  first_seen: string;
  last_seen: string;
  logins: number;
  history?: HistoryRow[];
};

type DemoTransaction = { reference: string; recipient: string; amount_cents: number; status: string; created_at: string };
type DemoAccount = { account_number: string; currency: string; balance_cents: number; opened_at: string; transactions: DemoTransaction[] };
type DemoPayment = { ok: boolean; reference: string; recipient: string; amount_cents: number; balance_cents: number; device_id: string; created_at: string };

const KEVERD_KEY = import.meta.env.VITE_KEVERD_API_KEY as string | undefined;
const API_BASE = ((import.meta.env.VITE_API_BASE_URL as string | undefined) ?? "").trim().replace(/\/$/, "");
const apiUrl = (path: string) => `${API_BASE}${path}`;
if (KEVERD_KEY) Keverd.init(KEVERD_KEY);

const MSG: Record<string, string> = {
  returning: "✅ Returning device",
  first_login: "🆕 First sign-in: device registered",
  new_device: "⚠️ New device for this account: verification required",
  verification_required: "⚠️ Verification required",
};

const when = (t: string) => (t ? new Date(t).toLocaleString() : "—");

/** The API returns `{ error, code }`; Supabase returns `{ message }` / `{ msg }`. */
function errorMessage(body: unknown, fallback: string): string {
  if (body && typeof body === "object") {
    const record = body as Record<string, unknown>;
    const message = [record.error, record.error_description, record.msg, record.message]
      .find((value): value is string => typeof value === "string" && value.length > 0);
    const code = typeof record.code === "string" && record.code ? record.code : null;
    if (message) return code ? `${message} · ${code}` : message;
    if (code) return code;
  }
  return fallback;
}

export default function App() {
  const [session, setSession] = useState<Session | null>(null);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [signUp, setSignUp] = useState(false);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState("");
  const [check, setCheck] = useState<Check | null>(null);
  const [account, setAccount] = useState<DemoAccount | null>(null);
  const [otpEmail, setOtpEmail] = useState("");
  const [otpCode, setOtpCode] = useState("");
  const [otpBusy, setOtpBusy] = useState(false);
  const [otpMsg, setOtpMsg] = useState("");
  const [consent, setConsent] = useState(false);
  const [tab, setTab] = useState("Home");
  const [amount, setAmount] = useState("10.00");
  const [recipient, setRecipient] = useState("Amara Njeri");
  const [payment, setPayment] = useState<DemoPayment | null>(null);
  const [paymentBusy, setPaymentBusy] = useState(false);
  const [paymentMsg, setPaymentMsg] = useState("");
  const [cardFrozen, setCardFrozen] = useState(false);
  const checkedFor = useRef<string | null>(null);

  async function loadAccount(token: string) {
    const res = await fetch(apiUrl("/api/account"), {
      headers: { Authorization: `Bearer ${token}` },
    });
    const body: unknown = await res.json().catch(() => null);
    if (!res.ok) throw new Error(errorMessage(body, `Account load failed (HTTP ${res.status})`));
    setAccount(body as DemoAccount);
  }

  useEffect(() => {
    supabase.auth.getSession().then(({ data }) => setSession(data.session));
    const { data } = supabase.auth.onAuthStateChange((_event, next) => setSession(next));
    return () => data.subscription.unsubscribe();
  }, []);

  useEffect(() => {
    const accountEmail = session?.user.email;
    if (accountEmail) setOtpEmail((current) => current || accountEmail);
  }, [session]);

  async function runCheck(token: string) {
    setBusy(true);
    setMsg("");
    try {
      const visitor = (await Keverd.getVisitorData()) as {
        event_id?: string;
        requestId?: string;
      };
      const eventId = visitor.event_id ?? visitor.requestId;
      if (!eventId) throw new Error("Keverd did not return a collection event.");
      const res = await fetch(apiUrl("/api/device-check"), {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
        body: JSON.stringify({ eventId }),
      });
      const body: unknown = await res.json().catch(() => null);
      if (!res.ok) throw new Error(errorMessage(body, `Device check failed (HTTP ${res.status})`));
      const result = body as Check;
      setCheck(result);
      if (result.trusted && !result.step_up) await loadAccount(token);
      else setAccount(null);
    } catch (e) {
      setMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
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
    setAccount(null);
    setOtpCode("");
    setOtpMsg("");
  }

  async function sendOtp() {
    setOtpBusy(true);
    setMsg("");
    setOtpMsg("");
    const { error } = await supabase.auth.signInWithOtp({
      email: otpEmail,
      options: { shouldCreateUser: false },
    });
    setOtpBusy(false);
    setOtpMsg(error ? error.message : `A verification code was sent to ${otpEmail}.`);
  }

  async function confirmOtp() {
    const challengeId = check?.challenge_id;
    if (!challengeId) {
      setMsg("No challenge is available. Re-check this device first.");
      return;
    }
    setOtpBusy(true);
    setMsg("");
    setOtpMsg("");
    try {
      const { data, error } = await supabase.auth.verifyOtp({
        email: otpEmail,
        token: otpCode.trim(),
        type: "email",
      });
      if (error) throw new Error(error.message);
      const token = data.session?.access_token;
      if (!token) throw new Error("Supabase did not return an OTP session.");
      const res = await fetch(apiUrl("/api/device-check/confirm"), {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
        body: JSON.stringify({ challengeId }),
      });
      const body: unknown = await res.json().catch(() => null);
      if (!res.ok) throw new Error(errorMessage(body, `Confirmation failed (HTTP ${res.status})`));
      setCheck(body as Check);
      await loadAccount(token);
      setOtpCode("");
      setOtpMsg("Device verified and trusted.");
    } catch (e) {
      setMsg(e instanceof Error ? e.message : String(e));
    } finally {
      setOtpBusy(false);
    }
  }

  const needsStepUp = Boolean(check && (check.step_up || !check.trusted || check.challenge_id));
  const authorized = Boolean(check?.trusted && !needsStepUp && check.action !== "block");

  async function sendPayment() {
    const cents = Math.round(Number(amount) * 100);
    if (!authorized) { setPaymentMsg("Verify and trust this device before sending."); return; }
    if (!Number.isInteger(cents) || cents < 100 || cents > 10000) {
      setPaymentMsg("Enter a demo amount from $1.00 to $100.00."); return;
    }
    setPaymentBusy(true); setPaymentMsg(""); setPayment(null);
    try {
      const visitor = (await Keverd.getVisitorData()) as { event_id?: string; requestId?: string };
      const eventId = visitor.event_id ?? visitor.requestId;
      if (!eventId) throw new Error("Keverd did not return a collection event.");
      const res = await fetch(apiUrl("/api/demo-payment"), {
        method: "POST", headers: { "Content-Type": "application/json", Authorization: `Bearer ${session!.access_token}` },
        body: JSON.stringify({ eventId, amountCents: cents, recipient }),
      });
      const body: unknown = await res.json().catch(() => null);
      if (!res.ok) throw new Error(errorMessage(body, `Payment failed (HTTP ${res.status})`));
      setPayment(body as DemoPayment);
      await loadAccount(session!.access_token);
    } catch (e) { setPaymentMsg(e instanceof Error ? e.message : String(e)); }
    finally { setPaymentBusy(false); }
  }

  function leaveSession() {
    void signOut(); setTab("Home"); setPayment(null); setPaymentMsg(""); setConsent(false);
  }

  return (
    <>
      <header>
        <div>Keverd <span>Trust Banking</span></div>
        {session && <button onClick={leaveSession}>Sign out</button>}
      </header>
      <main>
        {!session ? (
          <div className="card auth-card">
            <h3>{signUp ? "Create account" : "Sign in"}</h3>
            <p className="m">Password sign-in is followed by a Keverd device check.</p>
            <input placeholder="Email" type="email" autoComplete="email" value={email}
              onChange={(e) => setEmail(e.target.value)} />
            <input placeholder="Password" type="password" autoComplete="current-password" value={password}
              onChange={(e) => setPassword(e.target.value)} />
            <label className="consent"><input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} />
              I consent to device verification for account security.</label>
            <button disabled={busy || !email || !password || !consent} onClick={submit}>
              {signUp ? "Sign up" : "Sign in"}
            </button>
            <button className="link" onClick={() => setSignUp(!signUp)}>
              {signUp ? "Have an account? Sign in" : "New here? Create an account"}
            </button>
          </div>
        ) : (
          <>
            <nav className="tabs">{["Home", "Payments", "Cards", "Profile"].map((item) =>
              <button className={tab === item ? "active" : ""} key={item} onClick={() => setTab(item)}>{item}</button>)}</nav>
            <div className="welcome"><div><small>KEVERD TRUST BANKING</small><h1>{tab === "Home" ? `Good ${new Date().getHours() < 12 ? "morning" : "afternoon"}, ${session.user.email?.split("@")[0] ?? "there"}` : tab}</h1>
              <p>Secure banking, built around device trust.</p></div><span className="shield">✦</span></div>
            {tab === "Home" && <>
            <div className="balance"><span>DEMO ACCOUNT · {account ? `•• ${account.account_number.slice(-4)}` : "OPENING"}</span><strong>{account ? new Intl.NumberFormat("en-US", { style: "currency", currency: account.currency }).format(account.balance_cents / 100) : "Loading…"}</strong><small>Simulated available balance · no real funds</small></div>
            {account && <div className="card"><h2>Recent transfers</h2>{account.transactions.length ? account.transactions.slice(0, 4).map((item) => <p className="m" key={item.reference}>To {item.recipient} · −{new Intl.NumberFormat("en-US", { style: "currency", currency: account.currency }).format(item.amount_cents / 100)} · {when(item.created_at)}</p>) : <p className="m">No transfers yet. Your demo account starts with a simulated balance.</p>}</div>}
            <div className="quick-actions"><button onClick={() => setTab("Payments")}>↗<span>Send money</span></button><button onClick={() => setTab("Cards")}>▣<span>My cards</span></button><button onClick={() => { setTab("Profile"); }}>⌘<span>Security</span></button></div>
            </>}
            {tab === "Payments" && <div className="card">
              <h2>Send money</h2><p className="m">Simulation only. Sending requires a fresh Keverd check.</p>
              <label>Recipient</label><select value={recipient} onChange={(e) => setRecipient(e.target.value)}><option value="Amara Njeri">Amara Njeri · •• 4821</option><option value="David Otieno">David Otieno · •• 1904</option><option value="Wanjiku Mwangi">Wanjiku Mwangi · •• 7310</option></select>
              <label>Amount (USD)</label><div className="amount"><span>$</span><input aria-label="Amount in dollars" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} /></div>
              <button disabled={!authorized || paymentBusy} onClick={() => void sendPayment()}>{paymentBusy ? "Verifying payment…" : "Continue securely"}</button>
              {!authorized && <p className="m">Complete device verification to unlock demo payments.</p>}
              {payment && <p className="success">Demo transfer to {payment.recipient} complete · ${ (payment.amount_cents / 100).toFixed(2) } · Ref {payment.reference}</p>}
              {paymentMsg && <p className="err">{paymentMsg}</p>}
            </div>}
            {tab === "Cards" && <div className="card"><h2>Your cards</h2><div className={`bank-card ${cardFrozen ? "frozen" : ""}`}><small>KEVERD · DEBIT</small><b>••••  ••••  ••••  4821</b><span>{session.user.email?.split("@")[0]?.toUpperCase()} <i>VISA</i></span></div>
              <button className="secondary" onClick={() => setCardFrozen(!cardFrozen)}>{cardFrozen ? "Unfreeze card" : "Freeze card"}</button><p className="m">Card controls are a visual demo and are not connected to a card network.</p></div>}
            {tab === "Profile" && <div className="card"><h2>Profile & security</h2><p>{session.user.email}</p><button className="secondary" onClick={() => setTab("Home")}>Account settings</button></div>}
            <div className="card trust-card">
              {busy && !check && <p>Checking this device…</p>}
              {check && (
                <>
                  <div className="section-title"><div><small>SECURITY CENTER</small><h2>Device trust</h2></div><span className={`status-dot ${authorized ? "good" : "pending"}`} /></div>
                  <span className={`badge ${check.status}`}>{MSG[check.status] ?? `Status: ${check.status}`}</span>
                  <p>Device ID<br /><code>{check.device_id ? `${check.device_id.slice(0, 12)}…` : "Unavailable"}</code></p>
                  <p className="m">
                    IP now: {check.ip || "Unavailable"} · First seen: {when(check.first_seen)}<br />
                    Last seen: {when(check.last_seen)} · {check.logins} sign-ins · Action: {check.action || "n/a"}
                  </p>
                  <button className="secondary" disabled={busy || otpBusy} onClick={() => session && runCheck(session.access_token)}>
                    Re-check this device
                  </button>
                </>
              )}
            </div>
            {needsStepUp && check && (
              <div className="card">
                <h3>Verify this device</h3>
                <p className="m">
                  Email OTP creates a new authenticated token. The backend owns the trusted transition;
                  a recheck alone never trusts a new device.
                </p>
                <input placeholder="Email" type="email" autoComplete="email" value={otpEmail}
                  onChange={(e) => setOtpEmail(e.target.value)} />
                <button disabled={otpBusy || busy || !otpEmail} onClick={sendOtp}>
                  Send email verification code
                </button>
                <input placeholder="Verification code" inputMode="numeric" autoComplete="one-time-code"
                  value={otpCode} onChange={(e) => setOtpCode(e.target.value)} />
                <button disabled={otpBusy || busy || !otpCode || !check.challenge_id} onClick={confirmOtp}>
                  Verify code and trust device
                </button>
                {!check.challenge_id && (
                  <p className="m">No challenge ID was returned. Re-check this device before entering a code.</p>
                )}
                {otpMsg && <p className="m">{otpMsg}</p>}
              </div>
            )}
            {check && (check.history?.length ?? 0) > 0 && (
              <div className="card">
                <h3>Recent device activity</h3>
                <table>
                  <thead><tr><th>Time</th><th>Device</th><th>IP</th><th>Result</th></tr></thead>
                  <tbody>
                    {check.history?.map((row, index) => (
                      <tr key={`${row.created_at}-${index}`}>
                        <td>{when(row.created_at)}</td>
                        <td>{row.device_id ? `${row.device_id.slice(0, 8)}…` : "—"}</td>
                        <td>{row.ip || "—"}</td>
                        <td>{row.status}{row.kind ? ` · ${row.kind}` : ""}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </>
        )}
        {msg && <p className="err">{msg}</p>}
        <p className="m footer-note">Demo only. No money moves; device trust is real Keverd verification.</p>
      </main>
    </>
  );
}
