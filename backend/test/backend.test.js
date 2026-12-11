import test from "node:test";
import assert from "node:assert/strict";
import { once } from "node:events";
import { randomUUID } from "node:crypto";
import { createApp } from "../api/app.js";
import { BankingService } from "../api/service.js";
import { RepositoryError } from "../api/errors.js";
import { FakeAuth, FakeKeverd, FakeRepository, makeJwt, risk } from "./fakes.js";

const USER_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
const USER_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
const START = Date.parse("2026-12-09T12:00:00.000Z");

async function createHarness(t) {
  let now = START;
  const clock = () => new Date(now);
  const repository = new FakeRepository(clock);
  const keverd = new FakeKeverd();
  const auth = new FakeAuth();
  const userA = { id: USER_A, email: "a@example.test" };
  const userB = { id: USER_B, email: "b@example.test" };
  auth.add("session-a", userA);
  auth.add("session-b", userB);
  const app = createApp({
    keverd,
    auth,
    repository,
    clock,
    rateLimit: false,
    logger: { error() {} },
  });
  const server = app.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => new Promise((resolve) => server.close(resolve)));
  const base = `http://127.0.0.1:${server.address().port}`;

  async function request(path, { method = "POST", token = "session-a", body, rawBody, headers = {} } = {}) {
    const response = await fetch(`${base}${path}`, {
      method,
      headers: {
        ...(body !== undefined || rawBody !== undefined ? { "content-type": "application/json" } : {}),
        ...(token ? { authorization: `Bearer ${token}` } : {}),
        ...headers,
      },
      body: rawBody !== undefined ? rawBody : body !== undefined ? JSON.stringify(body) : undefined,
    });
    const text = await response.text();
    return { status: response.status, body: text ? JSON.parse(text) : null, headers: response.headers };
  }

  function authToken(userId, method = "otp", ageSeconds = 0) {
    const user = userId === USER_A ? userA : userB;
    const token = makeJwt(userId, [{ method, timestamp: Math.floor(now / 1000) - ageSeconds }]);
    return auth.add(token, user);
  }

  return {
    repository,
    keverd,
    request,
    base,
    clock,
    authToken,
    setNow(value) { now = value; },
    advance(milliseconds) { now += milliseconds; },
  };
}

async function check(h, { device = "device-1", action = "allow", kind = "login", eventId = randomUUID(), overrides = {} } = {}) {
  h.keverd.push(risk(device, action, overrides));
  return h.request("/api/device-check", { body: { eventId, kind } });
}

async function enroll(h, device = "device-1") {
  const response = await check(h, { device });
  assert.equal(response.status, 200);
  assert.equal(response.body.status, "first_login");
  return response.body;
}

test("first allowed login enrolls a trusted device and returns full evidence/history", async (t) => {
  const h = await createHarness(t);
  const response = await check(h, {
    overrides: {
      reasons: [{ code: "new_connection" }],
      times_seen: 3,
      risk_score: 7,
      trust_score: 93,
      country_name: "CA",
    },
  });
  assert.equal(response.status, 200);
  assert.equal(response.body.status, "first_login");
  assert.equal(response.body.device_id, "device-1");
  assert.equal(response.body.ip, "198.51.100.10");
  assert.equal(response.body.action, "allow");
  assert.deepEqual(response.body.reasons, ["new_connection"]);
  assert.equal(response.body.risk_score, 7);
  assert.equal(response.body.trust_score, 93);
  assert.equal(response.body.country, "CA");
  assert.equal(response.body.keverd_times_seen, 3);
  assert.equal(response.body.first_seen, new Date(START).toISOString());
  assert.equal(response.body.last_seen, new Date(START).toISOString());
  assert.equal(response.body.logins, 1);
  assert.equal(response.body.trusted, true);
  assert.equal(response.body.step_up, false);
  assert.equal(response.body.challenge_id, null);
  assert.deepEqual(response.body.history, [{
    created_at: new Date(START).toISOString(),
    device_id: "device-1",
    ip: "198.51.100.10",
    status: "first_login",
    action: "allow",
    kind: "login",
  }]);
  assert.equal(h.repository.events.values().next().value.keverd_first_seen, "2020-01-01T00:00:00.000Z");
});

test("authenticated account endpoint returns an isolated simulated account and rejects anonymous access", async (t) => {
  const h = await createHarness(t);
  const account = await h.request("/api/account", { method: "GET" });
  assert.equal(account.status, 200);
  assert.match(account.body.account_number, /^4080\d{8}$/);
  assert.equal(account.body.currency, "USD");
  assert.equal(account.body.balance_cents, 1_248_000);
  assert.deepEqual(account.body.transactions, []);

  const other = await h.request("/api/account", { method: "GET", token: "session-b" });
  assert.equal(other.status, 200);
  assert.notEqual(other.body.account_number, account.body.account_number);

  const anonymous = await h.request("/api/account", { method: "GET", token: null });
  assert.equal(anonymous.status, 401);
  assert.equal(anonymous.body.code, "AUTH_REQUIRED");
});

test("returning device supports changed IP/new session and recheck does not increment logins", async (t) => {
  const h = await createHarness(t);
  const enrolled = await enroll(h);
  h.advance(60_000);
  const returned = await check(h, { overrides: { location: { ip: "203.0.113.44" }, times_seen: 8 } });
  assert.equal(returned.status, 200);
  assert.equal(returned.body.status, "returning");
  assert.equal(returned.body.trusted, true);
  assert.equal(returned.body.ip, "203.0.113.44");
  assert.equal(returned.body.first_seen, enrolled.first_seen);
  assert.equal(returned.body.logins, 1 + 1);
  assert.equal(returned.body.keverd_times_seen, 8);

  h.advance(60_000);
  const recheck = await check(h, { kind: "recheck", overrides: { location: { ip: "203.0.113.45" } } });
  assert.equal(recheck.body.status, "returning");
  assert.equal(recheck.body.logins, 2);
  assert.equal(recheck.body.ip, "203.0.113.45");
  assert.equal(recheck.body.history[0].kind, "recheck");
});

test("unknown subsequent device and pending recheck require step-up without self-promotion", async (t) => {
  const h = await createHarness(t);
  await enroll(h);
  const unknown = await check(h, { device: "device-2" });
  assert.equal(unknown.status, 200);
  assert.equal(unknown.body.status, "new_device");
  assert.equal(unknown.body.trusted, false);
  assert.equal(unknown.body.step_up, true);
  assert.ok(unknown.body.challenge_id);
  assert.equal(unknown.body.logins, 1);

  const recheck = await check(h, { device: "device-2", kind: "recheck" });
  assert.equal(recheck.body.status, "verification_required");
  assert.equal(recheck.body.trusted, false);
  assert.equal(recheck.body.step_up, true);
  assert.ok(recheck.body.challenge_id);
  assert.equal(recheck.body.logins, 1);
  assert.equal(h.repository.state(USER_A).devices.get("device-2").trust_status, "pending");
  const confirmed = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_A), body: { challengeId: recheck.body.challenge_id },
  });
  assert.equal(confirmed.status, 200);
  assert.equal(confirmed.body.status, "returning");
  assert.equal(confirmed.body.logins, 1);
});

test("recent OTP confirms a challenged first device once and preserves first_seen/history", async (t) => {
  const h = await createHarness(t);
  const challenged = await check(h, { action: "soft_challenge" });
  assert.equal(challenged.body.status, "verification_required");
  assert.equal(challenged.body.trusted, false);
  const challengeId = challenged.body.challenge_id;
  h.advance(30_000);
  const token = h.authToken(USER_A);
  const confirmed = await h.request("/api/device-check/confirm", { token, body: { challengeId } });
  assert.equal(confirmed.status, 200);
  assert.equal(confirmed.body.status, "first_login");
  assert.equal(confirmed.body.action, "allow");
  assert.equal(confirmed.body.trusted, true);
  assert.equal(confirmed.body.step_up, false);
  assert.equal(confirmed.body.challenge_id, null);
  assert.equal(confirmed.body.logins, 1);
  assert.equal(confirmed.body.first_seen, challenged.body.first_seen);
  assert.equal(confirmed.body.history[0].status, "first_login");
  assert.equal(confirmed.body.history[0].action, "soft_challenge");
  assert.equal(confirmed.body.history[0].created_at, challenged.body.history[0].created_at);

  const replay = await h.request("/api/device-check/confirm", { token, body: { challengeId } });
  assert.equal(replay.status, 409);
  assert.equal(replay.body.code, "CHALLENGE_CONSUMED");
});

test("pending login attempts count once at check time and later OTP confirmation adds nothing", async (t) => {
  const h = await createHarness(t);
  const first = await check(h, { action: "soft_challenge" });
  assert.equal(first.body.logins, 1);
  h.advance(1000);
  const second = await check(h, { action: "soft_challenge" });
  assert.equal(second.body.logins, 2);
  h.advance(1000);
  const recheck = await check(h, { action: "soft_challenge", kind: "recheck" });
  assert.equal(recheck.body.logins, 2);

  // Confirm the second login challenge after later pending activity. It remains
  // the first device, preserves its original Keverd action, and adds no login.
  const confirmed = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_A), body: { challengeId: second.body.challenge_id },
  });
  assert.equal(confirmed.status, 200);
  assert.equal(confirmed.body.status, "first_login");
  assert.equal(confirmed.body.logins, 2);
  assert.equal(confirmed.body.action, "allow");
  const originalAudit = confirmed.body.history.find((row) =>
    row.created_at === second.body.history[0].created_at);
  assert.equal(originalAudit.status, "first_login");
  assert.equal(originalAudit.action, "soft_challenge");
});

test("password-only and stale OTP tokens cannot confirm; valid OTP assures an already-trusted device", async (t) => {
  const h = await createHarness(t);
  await enroll(h);
  const challenged = await check(h, { action: "hard_challenge" });
  const challengeId = challenged.body.challenge_id;
  assert.equal(challenged.body.status, "verification_required");
  assert.equal(challenged.body.trusted, false);
  assert.equal(challenged.body.logins, 2);
  assert.equal(h.repository.state(USER_A).devices.get("device-1").trust_status, "trusted");

  const password = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_A, "password"), body: { challengeId },
  });
  assert.equal(password.status, 403);
  assert.equal(password.body.code, "OTP_REQUIRED");
  const stale = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_A, "otp", 601), body: { challengeId },
  });
  assert.equal(stale.status, 403);
  assert.equal(stale.body.code, "OTP_REQUIRED");
  assert.equal(h.repository.challenges.get(challengeId).consumed_at, null);

  const confirmed = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_A), body: { challengeId },
  });
  assert.equal(confirmed.status, 200);
  assert.equal(confirmed.body.status, "returning");
  assert.equal(confirmed.body.trusted, true);
  assert.equal(confirmed.body.action, "allow");
  assert.equal(confirmed.body.logins, 2);
  assert.equal(confirmed.body.history[0].action, "hard_challenge");
});

test("cross-user OTP cannot consume another user's challenge", async (t) => {
  const h = await createHarness(t);
  const challenged = await check(h, { action: "soft_challenge" });
  const challengeId = challenged.body.challenge_id;
  const denied = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_B), body: { challengeId },
  });
  assert.equal(denied.status, 404);
  assert.equal(denied.body.code, "CHALLENGE_NOT_FOUND");
  assert.equal(h.repository.challenges.get(challengeId).consumed_at, null);
  const accepted = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_A), body: { challengeId },
  });
  assert.equal(accepted.status, 200);
});

test("an expired challenge cannot promote a device even with a fresh OTP JWT", async (t) => {
  const h = await createHarness(t);
  const challenged = await check(h, { action: "soft_challenge" });
  h.advance(10 * 60_000 + 1);
  const response = await h.request("/api/device-check/confirm", {
    token: h.authToken(USER_A), body: { challengeId: challenged.body.challenge_id },
  });
  assert.equal(response.status, 410);
  assert.equal(response.body.code, "CHALLENGE_EXPIRED");
  assert.equal(h.repository.state(USER_A).devices.get("device-1").trust_status, "pending");
});

test("trusted allow payment succeeds and its verification event cannot be replayed", async (t) => {
  const h = await createHarness(t);
  await enroll(h);
  const eventId = randomUUID();
  h.keverd.push(risk());
  const paid = await h.request("/api/demo-payment", { body: { eventId, amountCents: 500 } });
  assert.equal(paid.status, 200);
  assert.equal(paid.body.ok, true);
  assert.ok(paid.body.reference);
  assert.equal(paid.body.amount_cents, 500);
  assert.equal(paid.body.recipient, "Amara Njeri");
  assert.equal(paid.body.balance_cents, 1_247_500);
  assert.equal(paid.body.account.balance_cents, 1_247_500);
  assert.equal(paid.body.device_id, "device-1");
  assert.equal(paid.body.created_at, new Date(START).toISOString());

  h.keverd.push(risk());
  const replay = await h.request("/api/demo-payment", { body: { eventId, amountCents: 500 } });
  assert.equal(replay.status, 409);
  assert.equal(replay.body.code, "EVENT_REPLAYED");
  assert.equal(h.repository.payments.filter((payment) => payment.status === "succeeded").length, 1);
});

test("unknown, pending, challenged, and blocked payments are denied and audited", async (t) => {
  const h = await createHarness(t);
  await enroll(h);
  const pay = async (device, action = "allow") => {
    h.keverd.push(risk(device, action));
    return h.request("/api/demo-payment", { body: { eventId: randomUUID(), amountCents: 1000 } });
  };

  assert.equal((await pay("unknown-device")).status, 403);
  assert.equal(h.repository.state(USER_A).devices.has("unknown-device"), false);
  const pending = await check(h, { device: "unknown-device" });
  assert.equal(pending.body.status, "new_device");
  assert.equal((await pay("unknown-device")).status, 403);
  assert.equal((await pay("device-1", "soft_challenge")).status, 403);
  const blocked = await pay("device-1", "block");
  assert.equal(blocked.status, 403);
  assert.equal(blocked.body.code, "PAYMENT_FORBIDDEN");
  assert.equal(blocked.body.reference, undefined);
  assert.equal(h.repository.payments.filter((payment) => payment.status === "denied").length, 4);
  assert.equal(h.repository.payments.some((payment) => payment.status === "succeeded"), false);
});

test("blocked device checks audit without enrollment and replays return EVENT_REPLAYED", async (t) => {
  const h = await createHarness(t);
  const eventId = randomUUID();
  h.keverd.push(risk("blocked-device", "block", { reasons: [{ code: "deny_list" }] }));
  const blocked = await h.request("/api/device-check", { body: { eventId } });
  assert.equal(blocked.status, 403);
  assert.equal(blocked.body.code, "DEVICE_BLOCKED");
  assert.deepEqual(blocked.body.reasons, ["deny_list"]);
  assert.equal(h.repository.state(USER_A).devices.size, 0);
  assert.equal(h.repository.logins[0].status, "blocked");

  h.keverd.push(risk("blocked-device", "block"));
  const replay = await h.request("/api/device-check", { body: { eventId } });
  assert.equal(replay.status, 409);
  assert.equal(replay.body.code, "EVENT_REPLAYED");
});

test("malformed actions and missing device identifiers fail closed before persistence", async (t) => {
  const h = await createHarness(t);
  for (const raw of [
    risk("device-1", "unexpected"),
    risk(null, "allow", { fingerprint: null }),
    { ...risk(), action: null },
  ]) {
    h.keverd.push(raw);
    const response = await h.request("/api/device-check", { body: { eventId: randomUUID() } });
    assert.equal(response.status, 502);
    assert.equal(response.body.code, "INVALID_KEVERD_RESPONSE");
  }
  assert.equal(h.repository.events.size, 0);
  const calls = h.keverd.calls.length;
  const missingEvent = await h.request("/api/device-check", { body: {} });
  assert.equal(missingEvent.status, 400);
  assert.equal(missingEvent.body.code, "INVALID_EVENT_ID");
  assert.equal(h.keverd.calls.length, calls);
});

test("missing and invalid authentication is rejected on every protected endpoint", async (t) => {
  const h = await createHarness(t);
  const bodies = [
    ["/api/device-check", { eventId: randomUUID() }],
    ["/api/device-check/confirm", { challengeId: randomUUID() }],
    ["/api/demo-payment", { eventId: randomUUID(), amountCents: 100 }],
  ];
  for (const [path, body] of bodies) {
    const missing = await h.request(path, { token: null, body });
    assert.equal(missing.status, 401);
    assert.equal(missing.body.code, "AUTH_REQUIRED");
    const invalid = await h.request(path, { token: "not-a-session", body });
    assert.equal(invalid.status, 401);
    assert.equal(invalid.body.code, "INVALID_SESSION");
  }
  assert.equal(h.keverd.calls.length, 0);
});

test("health probe is open, uncached, and carries defensive headers", async (t) => {
  const h = await createHarness(t);
  const health = await fetch(`${h.base}/healthz`);
  assert.equal(health.status, 200);
  assert.deepEqual(await health.json(), { status: "ok" });
  assert.equal(health.headers.get("cache-control"), "no-store");
  assert.equal(health.headers.get("x-content-type-options"), "nosniff");
  assert.equal(health.headers.get("x-frame-options"), "DENY");
  assert.equal(health.headers.get("referrer-policy"), "no-referrer");

  const checked = await check(h);
  assert.equal(checked.headers.get("cache-control"), "no-store");
  assert.equal(checked.headers.get("x-content-type-options"), "nosniff");
});

test("unknown API routes return a JSON 404 instead of an HTML error page", async (t) => {
  const h = await createHarness(t);
  const missing = await h.request("/api/does-not-exist", { body: {} });
  assert.equal(missing.status, 404);
  assert.equal(missing.body.code, "NOT_FOUND");
  assert.equal(h.keverd.calls.length, 0);
});

test("database failures never produce a successful response", async (t) => {
  const h = await createHarness(t);
  h.repository.failNext = new RepositoryError("database unavailable", { code: "08006" });
  h.keverd.push(risk());
  const response = await h.request("/api/device-check", { body: { eventId: randomUUID() } });
  assert.equal(response.status, 500);
  assert.equal(response.body.code, "DATABASE_ERROR");
});

test("Keverd transport failures map to 502 and do not consume events", async (t) => {
  const h = await createHarness(t);
  h.keverd.push(new Error("upstream connection failed"));
  const response = await h.request("/api/device-check", { body: { eventId: randomUUID() } });
  assert.equal(response.status, 502);
  assert.equal(response.body.code, "KEVERD_UNAVAILABLE");
  assert.equal(h.repository.events.size, 0);
});

test("JSON, media type, amount, and kind inputs are validated before verification", async (t) => {
  const h = await createHarness(t);
  const malformed = await h.request("/api/device-check", { rawBody: "{" });
  assert.equal(malformed.status, 400);
  assert.equal(malformed.body.code, "INVALID_JSON");
  const media = await h.request("/api/device-check", {
    rawBody: "{}", headers: { "content-type": "text/plain" },
  });
  assert.equal(media.status, 415);
  const amount = await h.request("/api/demo-payment", { body: { eventId: randomUUID(), amountCents: 100.5 } });
  assert.equal(amount.status, 400);
  assert.equal(amount.body.code, "INVALID_AMOUNT");
  const kind = await h.request("/api/device-check", { body: { eventId: randomUUID(), kind: "other" } });
  assert.equal(kind.status, 400);
  assert.equal(kind.body.code, "INVALID_KIND");
  assert.equal(h.keverd.calls.length, 0);
});

test("concurrent first events have exactly one first enrollment and consistent pending devices", async () => {
  const clock = () => new Date(START);
  const repository = new FakeRepository(clock);
  const eventIds = Array.from({ length: 12 }, () => randomUUID());
  const keverd = {
    async verify(eventId) {
      const index = eventIds.indexOf(eventId);
      return risk(`concurrent-${index}`);
    },
  };
  const service = new BankingService({ keverd, repository, clock });
  const results = await Promise.all(eventIds.map((eventId) => service.deviceCheck({
    userId: USER_A,
    eventId,
    kind: "login",
    requestIp: "192.0.2.1",
    userAgent: "test",
  })));
  assert.equal(results.filter((result) => result.status === "first_login").length, 1);
  assert.equal(results.filter((result) => result.status === "new_device").length, 11);
  assert.equal(results.filter((result) => result.trusted).length, 1);
  assert.equal(repository.state(USER_A).devices.size, 12);
  assert.equal([...repository.state(USER_A).devices.values()].filter((device) => device.trust_status === "trusted").length, 1);
  assert.equal([...repository.state(USER_A).devices.values()].reduce((sum, device) => sum + device.logins, 0), 12);
  assert.equal(repository.events.size, 12);
});

test("concurrent consumption of one event has one winner and replay losers", async () => {
  const clock = () => new Date(START);
  const repository = new FakeRepository(clock);
  const eventId = randomUUID();
  const service = new BankingService({
    keverd: { async verify() { return risk(); } }, repository, clock,
  });
  const results = await Promise.allSettled(Array.from({ length: 10 }, () => service.deviceCheck({
    userId: USER_A, eventId, kind: "login", requestIp: "192.0.2.1", userAgent: "test",
  })));
  assert.equal(results.filter((result) => result.status === "fulfilled").length, 1);
  const rejected = results.filter((result) => result.status === "rejected");
  assert.equal(rejected.length, 9);
  for (const result of rejected) assert.equal(result.reason.code, "EVENT_REPLAYED");
  assert.equal(repository.events.size, 1);
});
