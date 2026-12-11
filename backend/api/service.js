import { KeverdAPIError, KeverdError } from "@keverdjs/node";
import { HttpError, RepositoryError } from "./errors.js";

const ACTIONS = new Set(["allow", "soft_challenge", "hard_challenge", "block"]);

function replayError(error) {
  const text = `${error?.message || ""} ${error?.details || ""}`;
  return error?.code === "EVENT_REPLAYED" || text.includes("EVENT_REPLAYED") ||
    (error?.code === "23505" && text.includes("verification_events"));
}

function mapKeverdError(error) {
  if (error instanceof KeverdAPIError || error?.name === "KeverdAPIError") {
    const upstreamStatus = Number(error.statusCode);
    if ([400, 404, 422].includes(upstreamStatus)) {
      return new HttpError(400, "VERIFICATION_FAILED", "Keverd could not verify this event");
    }
    if (upstreamStatus === 429) {
      return new HttpError(503, "KEVERD_UNAVAILABLE", "Device verification is temporarily unavailable");
    }
  }
  if (error instanceof KeverdError || error?.name === "KeverdError" || error instanceof Error) {
    return new HttpError(502, "KEVERD_UNAVAILABLE", "Device verification failed");
  }
  return new HttpError(502, "KEVERD_UNAVAILABLE", "Device verification failed");
}

function finiteNumber(value) {
  return typeof value === "number" && Number.isFinite(value) ? value : null;
}

function nonNegativeInteger(value) {
  return Number.isSafeInteger(value) && value >= 0 ? value : null;
}

function timestamp(value) {
  if (typeof value !== "string" || value.length > 100) return null;
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? null : parsed.toISOString();
}

function normalizeReasons(value) {
  if (!Array.isArray(value)) return [];
  return value.slice(0, 50).map((reason) => {
    if (typeof reason === "string") return reason.slice(0, 200);
    if (reason && typeof reason === "object" && typeof reason.code === "string") {
      return reason.code.slice(0, 200);
    }
    return null;
  }).filter(Boolean);
}

function normalizeDeviceId(risk) {
  for (const candidate of [risk.visitor_id, risk.fingerprint]) {
    if (typeof candidate === "string" && candidate.trim().length > 0 && candidate.length <= 512) {
      return candidate.trim();
    }
  }
  throw new HttpError(502, "INVALID_KEVERD_RESPONSE", "Verification returned no valid device identifier");
}

function normalizeRisk(risk) {
  if (!risk || typeof risk !== "object" || Array.isArray(risk) || !ACTIONS.has(risk.action)) {
    throw new HttpError(502, "INVALID_KEVERD_RESPONSE", "Verification returned an invalid action");
  }
  return {
    deviceId: normalizeDeviceId(risk),
    action: risk.action,
    reasons: normalizeReasons(risk.reasons),
    riskScore: finiteNumber(risk.risk_score),
    trustScore: finiteNumber(risk.trust_score),
    country: typeof risk.country_name === "string" ? risk.country_name.slice(0, 200) : null,
    keverdTimesSeen: nonNegativeInteger(risk.times_seen),
    // Keverd timestamps are retained as evidence, never substituted for app registration time.
    keverdFirstSeen: timestamp(risk.first_seen),
    keverdLastSeen: timestamp(risk.last_seen),
    ip: typeof risk.location?.ip === "string" && risk.location.ip.length <= 200
      ? risk.location.ip
      : null,
  };
}

async function repositoryCall(operation) {
  try {
    return await operation();
  } catch (error) {
    if (error instanceof HttpError) throw error;
    if (replayError(error)) {
      throw new HttpError(409, "EVENT_REPLAYED", "Verification event has already been consumed");
    }
    if (error instanceof RepositoryError) {
      throw new HttpError(500, "DATABASE_ERROR", "Could not persist the request");
    }
    throw error;
  }
}

function decodeValidatedJwt(token, userId) {
  try {
    const parts = token.split(".");
    if (parts.length !== 3) throw new Error("Malformed JWT");
    const payload = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8"));
    if (payload.sub !== userId || !Array.isArray(payload.amr)) throw new Error("Invalid claims");
    return payload;
  } catch {
    throw new HttpError(403, "OTP_REQUIRED", "A recent email OTP authentication is required");
  }
}

export class BankingService {
  constructor({ keverd, repository, clock = () => new Date(), otpMaxAgeSeconds = 600 }) {
    if (!keverd || typeof keverd.verify !== "function") throw new TypeError("keverd.verify is required");
    if (!repository) throw new TypeError("repository is required");
    this.keverd = keverd;
    this.repository = repository;
    this.clock = clock;
    this.otpMaxAgeSeconds = otpMaxAgeSeconds;
  }

  async verify(eventId) {
    let raw;
    try {
      // Keverd's public API verifies the collection event UUID. It does not expose
      // supported response metadata that cryptographically binds verifyLogin context
      // to this user, so the app enforces one-time, user-bound event consumption.
      raw = await this.keverd.verify(eventId);
    } catch (error) {
      throw mapKeverdError(error);
    }
    return normalizeRisk(raw);
  }

  async deviceCheck({ userId, eventId, kind, requestIp, userAgent }) {
    const risk = await this.verify(eventId);
    const result = await repositoryCall(() => this.repository.consumeDeviceCheck({
      userId,
      eventId,
      kind,
      deviceId: risk.deviceId,
      action: risk.action,
      ip: risk.ip || requestIp || null,
      userAgent: typeof userAgent === "string" ? userAgent.slice(0, 200) : null,
      reasons: risk.reasons,
      riskScore: risk.riskScore,
      trustScore: risk.trustScore,
      country: risk.country,
      keverdTimesSeen: risk.keverdTimesSeen,
      keverdFirstSeen: risk.keverdFirstSeen,
      keverdLastSeen: risk.keverdLastSeen,
    }));

    if (risk.action === "block") {
      throw new HttpError(403, "DEVICE_BLOCKED", "Blocked", {
        device_id: risk.deviceId,
        action: risk.action,
        reasons: risk.reasons,
        trusted: false,
        step_up: false,
        challenge_id: null,
      });
    }
    if (result?.trusted && risk.action === "allow") {
      return { ...result, account: await repositoryCall(() => this.repository.getDemoAccount(userId)) };
    }
    return result;
  }

  async getDemoAccount(userId) {
    return repositoryCall(() => this.repository.getDemoAccount(userId));
  }

  assertRecentOtp(token, userId) {
    const payload = decodeValidatedJwt(token, userId);
    const now = Math.floor(Number(this.clock()) / 1000);
    const recentOtp = payload.amr.some((entry) => {
      if (!entry || entry.method !== "otp" || !Number.isFinite(entry.timestamp)) return false;
      const age = now - entry.timestamp;
      return age >= -60 && age <= this.otpMaxAgeSeconds;
    });
    if (!recentOtp) {
      throw new HttpError(403, "OTP_REQUIRED", "A recent email OTP authentication is required");
    }
  }

  async confirmChallenge({ userId, token, challengeId }) {
    // The token has already been validated by supabase.auth.getUser in middleware.
    // Only then are its claims inspected for a recent Supabase OTP method.
    this.assertRecentOtp(token, userId);
    const result = await repositoryCall(() => this.repository.confirmChallenge({ userId, challengeId }));
    if (!result?.error_code) {
      return { ...result, account: await repositoryCall(() => this.repository.getDemoAccount(userId)) };
    }

    switch (result.error_code) {
      case "CHALLENGE_EXPIRED":
        throw new HttpError(410, "CHALLENGE_EXPIRED", "Challenge has expired");
      case "CHALLENGE_CONSUMED":
        throw new HttpError(409, "CHALLENGE_CONSUMED", "Challenge has already been used");
      default:
        throw new HttpError(404, "CHALLENGE_NOT_FOUND", "Challenge was not found");
    }
  }

  async demoPayment({ userId, eventId, amountCents, recipient, requestIp }) {
    const risk = await this.verify(eventId);
    const result = await repositoryCall(() => this.repository.consumeDemoPayment({
      userId,
      eventId,
      amountCents,
      deviceId: risk.deviceId,
      action: risk.action,
      ip: risk.ip || requestIp || null,
      reasons: risk.reasons,
      riskScore: risk.riskScore,
      trustScore: risk.trustScore,
      country: risk.country,
      keverdTimesSeen: risk.keverdTimesSeen,
      keverdFirstSeen: risk.keverdFirstSeen,
      keverdLastSeen: risk.keverdLastSeen,
      recipient,
    }));

    if (!result?.ok) {
      if (result?.reason === "INSUFFICIENT_FUNDS") {
        throw new HttpError(409, "INSUFFICIENT_FUNDS", "The demo account does not have enough available funds", {
          balance_cents: result.balance_cents,
        });
      }
      throw new HttpError(403, "PAYMENT_FORBIDDEN", "A trusted device with an allow decision is required", {
        device_id: risk.deviceId,
        action: risk.action,
        reasons: risk.reasons,
      });
    }
    return { ...result, account: await repositoryCall(() => this.repository.getDemoAccount(userId)) };
  }
}
