import { randomUUID } from "node:crypto";
import { RepositoryError } from "../api/errors.js";

export const iso = (clock) => new Date(Number(clock())).toISOString();

export function makeJwt(userId, methods) {
  const encode = (value) => Buffer.from(JSON.stringify(value)).toString("base64url");
  return `${encode({ alg: "none", typ: "JWT" })}.${encode({ sub: userId, amr: methods })}.test-signature`;
}

export class FakeAuth {
  constructor() {
    this.users = new Map();
  }

  add(token, user) {
    this.users.set(token, user);
    return token;
  }

  async getUser(token) {
    if (!this.users.has(token)) return { data: { user: null }, error: { message: "Invalid JWT" } };
    return { data: { user: this.users.get(token) }, error: null };
  }
}

export class FakeKeverd {
  constructor(...results) {
    this.results = results;
    this.calls = [];
  }

  push(result) {
    this.results.push(result);
  }

  async verify(eventId) {
    this.calls.push(eventId);
    const result = this.results.length ? this.results.shift() : new Error("No fake Keverd result queued");
    if (result instanceof Error) throw result;
    return typeof result === "function" ? result(eventId) : structuredClone(result);
  }
}

export class FakeRepository {
  constructor(clock) {
    this.clock = clock;
    this.events = new Map();
    this.challenges = new Map();
    this.logins = [];
    this.payments = [];
    this.states = new Map();
    this.accounts = new Map();
    this.locks = new Map();
    this.nextLoginId = 1;
    this.failNext = null;
  }

  state(userId) {
    if (!this.states.has(userId)) this.states.set(userId, { devices: new Map() });
    return this.states.get(userId);
  }

  async getDemoAccount(userId) {
    this.maybeFail();
    if (!this.accounts.has(userId)) {
      this.accounts.set(userId, {
        account_number: `4080${String(this.accounts.size + 10_000_000).padStart(8, "0")}`,
        currency: "USD",
        balance_cents: 1_248_000,
        opened_at: iso(this.clock),
      });
    }
    const account = this.accounts.get(userId);
    const transactions = this.payments
      .filter((payment) => payment.user_id === userId && payment.status === "succeeded")
      .sort((a, b) => b.created_at.localeCompare(a.created_at) || b.id - a.id)
      .slice(0, 10)
      .map((payment) => ({
        reference: payment.reference,
        recipient: payment.recipient,
        amount_cents: payment.amount_cents,
        status: payment.status,
        created_at: payment.created_at,
      }));
    return { ...account, transactions };
  }

  async exclusive(userId, operation) {
    const previous = this.locks.get(userId) || Promise.resolve();
    const result = previous.then(operation, operation);
    this.locks.set(userId, result.then(() => undefined, () => undefined));
    return result;
  }

  maybeFail() {
    if (this.failNext) {
      const error = this.failNext;
      this.failNext = null;
      throw error;
    }
  }

  consume(args, kind) {
    const eventId = args.eventId.toLowerCase();
    if (this.events.has(eventId)) throw new RepositoryError("EVENT_REPLAYED", { code: "P0001" });
    this.events.set(eventId, {
      event_id: eventId,
      user_id: args.userId,
      device_id: args.deviceId,
      kind,
      action: args.action,
      keverd_first_seen: args.keverdFirstSeen,
      keverd_times_seen: args.keverdTimesSeen,
    });
  }

  addLogin(args, status, challengeId = null) {
    const row = {
      id: this.nextLoginId++,
      user_id: args.userId,
      device_id: args.deviceId,
      ip: args.ip,
      status,
      action: args.action,
      kind: args.kind,
      reasons: structuredClone(args.reasons),
      challenge_id: challengeId,
      confirmed_at: null,
      created_at: iso(this.clock),
    };
    this.logins.push(row);
    return row;
  }

  history(userId) {
    return this.logins.filter((row) => row.user_id === userId)
      .sort((a, b) => b.created_at.localeCompare(a.created_at) || b.id - a.id)
      .slice(0, 10)
      .map(({ created_at, device_id, ip, status, action, kind }) => ({
        created_at, device_id, ip, status, action, kind,
      }));
  }

  response(args, device, status, trusted, stepUp, challengeId = null) {
    return {
      status,
      device_id: args.deviceId,
      ip: args.ip,
      action: args.action,
      reasons: structuredClone(args.reasons),
      risk_score: args.riskScore,
      trust_score: args.trustScore,
      country: args.country,
      keverd_times_seen: args.keverdTimesSeen,
      first_seen: device.first_seen,
      last_seen: device.last_seen,
      logins: device.logins,
      trusted,
      step_up: stepUp,
      challenge_id: challengeId,
      history: this.history(args.userId),
    };
  }

  async consumeDeviceCheck(args) {
    return this.exclusive(args.userId, () => {
      this.maybeFail();
      this.consume(args, args.kind);
      const state = this.state(args.userId);
      if (args.action === "block") {
        this.addLogin(args, "blocked");
        return { blocked: true };
      }

      let device = state.devices.get(args.deviceId);
      const existed = Boolean(device);
      let status;
      let trusted = false;
      let stepUp = false;
      let challenge = null;
      const count = state.devices.size;
      const now = iso(this.clock);

      if (device) {
        device.last_seen = now;
        if (device.trust_status === "trusted" && args.action === "allow") {
          status = "returning";
          trusted = true;
          if (args.kind === "login") device.logins += 1;
        } else {
          status = "verification_required";
          stepUp = true;
          if (args.kind === "login") device.logins += 1;
        }
      } else if (count === 0 && args.action === "allow") {
        status = "first_login";
        trusted = true;
        device = {
          device_id: args.deviceId,
          first_seen: now,
          last_seen: now,
          logins: args.kind === "login" ? 1 : 0,
          trust_status: "trusted",
          verified_at: now,
        };
        state.devices.set(args.deviceId, device);
      } else {
        status = count === 0 ? "verification_required" : "new_device";
        stepUp = true;
        device = {
          device_id: args.deviceId,
          first_seen: now,
          last_seen: now,
          logins: args.kind === "login" ? 1 : 0,
          trust_status: "pending",
          verified_at: null,
        };
        state.devices.set(args.deviceId, device);
      }

      if (stepUp) {
        const id = randomUUID();
        challenge = {
          id,
          user_id: args.userId,
          device_id: args.deviceId,
          kind: args.kind,
          action: args.action,
          first_device: device.trust_status === "pending" &&
            ((!existed && count === 0) || (existed && count === 1 && !device.verified_at)),
          ip: args.ip,
          reasons: structuredClone(args.reasons),
          risk_score: args.riskScore,
          trust_score: args.trustScore,
          country: args.country,
          keverd_times_seen: args.keverdTimesSeen,
          created_at: now,
          expires_at: new Date(Number(this.clock()) + 10 * 60 * 1000).toISOString(),
          consumed_at: null,
        };
        this.challenges.set(id, challenge);
      }
      this.addLogin(args, status, challenge?.id || null);
      return this.response(args, device, status, trusted, stepUp, challenge?.id || null);
    });
  }

  async confirmChallenge({ userId, challengeId }) {
    return this.exclusive(userId, () => {
      this.maybeFail();
      const challenge = this.challenges.get(challengeId);
      if (!challenge || challenge.user_id !== userId) return { error_code: "CHALLENGE_NOT_FOUND" };
      if (challenge.consumed_at) return { error_code: "CHALLENGE_CONSUMED" };
      if (Date.parse(challenge.expires_at) <= Number(this.clock())) return { error_code: "CHALLENGE_EXPIRED" };
      const device = this.state(userId).devices.get(challenge.device_id);
      if (!device) throw new RepositoryError("CHALLENGE_DEVICE_MISSING");

      challenge.consumed_at = iso(this.clock);
      device.trust_status = "trusted";
      device.verified_at ||= challenge.consumed_at;
      device.last_seen = challenge.consumed_at;
      const status = challenge.first_device ? "first_login" : "returning";
      for (const login of this.logins) {
        if (login.challenge_id === challengeId && login.user_id === userId) {
          login.status = status;
          login.confirmed_at = challenge.consumed_at;
        }
      }
      const args = {
        userId,
        deviceId: challenge.device_id,
        ip: challenge.ip,
        action: "allow",
        reasons: challenge.reasons,
        riskScore: challenge.risk_score,
        trustScore: challenge.trust_score,
        country: challenge.country,
        keverdTimesSeen: challenge.keverd_times_seen,
      };
      return this.response(args, device, status, true, false, null);
    });
  }

  async consumeDemoPayment(args) {
    return this.exclusive(args.userId, () => {
      this.maybeFail();
      this.consume(args, "payment");
      const device = this.state(args.userId).devices.get(args.deviceId);
      const allowed = device?.trust_status === "trusted" && args.action === "allow";
      const account = this.accounts.get(args.userId);
      const funded = account ? account.balance_cents >= args.amountCents : 1_248_000 >= args.amountCents;
      const succeeded = allowed && funded;
      const payment = {
        id: this.payments.length + 1,
        user_id: args.userId,
        event_id: args.eventId.toLowerCase(),
        device_id: args.deviceId,
        amount_cents: args.amountCents,
        reference: succeeded ? randomUUID() : null,
        recipient: args.recipient || "Amara Njeri",
        status: succeeded ? "succeeded" : "denied",
        action: args.action,
        reasons: structuredClone(args.reasons),
        created_at: iso(this.clock),
      };
      this.payments.push(payment);
      if (!succeeded) return { ok: false, ...(allowed && !funded ? { reason: "INSUFFICIENT_FUNDS", balance_cents: account?.balance_cents ?? 1_248_000 } : {}) };
      const savedAccount = account || {
        account_number: "408010000000",
        currency: "USD",
        balance_cents: 1_248_000,
        opened_at: iso(this.clock),
      };
      savedAccount.balance_cents -= args.amountCents;
      this.accounts.set(args.userId, savedAccount);
      return {
        ok: true,
        reference: payment.reference,
        amount_cents: payment.amount_cents,
        recipient: payment.recipient,
        balance_cents: savedAccount.balance_cents,
        device_id: payment.device_id,
        created_at: payment.created_at,
      };
    });
  }
}

export function risk(deviceId = "device-1", action = "allow", overrides = {}) {
  return {
    visitor_id: deviceId,
    fingerprint: null,
    action,
    reasons: [{ code: "test_signal" }],
    risk_score: action === "allow" ? 4 : 90,
    trust_score: action === "allow" ? 96 : 10,
    country_name: "US",
    times_seen: 1,
    first_seen: "2020-01-01T00:00:00.000Z",
    last_seen: "2020-01-02T00:00:00.000Z",
    location: { ip: "198.51.100.10" },
    ...overrides,
  };
}
