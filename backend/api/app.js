import express from "express";
import { BankingService } from "./service.js";
import { SupabaseRepository } from "./repository.js";
import { HttpError } from "./errors.js";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const asyncRoute = (handler) => (req, res, next) => Promise.resolve(handler(req, res, next)).catch(next);

export function parseTrustProxy(value) {
  if (value === undefined || value === null || value === "" || value === "false") return false;
  if (value === true || value === "true") return true;
  if (typeof value === "number" && Number.isInteger(value) && value >= 0) return value;
  if (typeof value === "string" && /^\d+$/.test(value)) return Number(value);
  return value;
}

function createRateLimiter({ windowMs, max, key, clock }) {
  const buckets = new Map();
  return (req, res, next) => {
    const now = Number(clock());
    const bucketKey = key(req);
    if (buckets.size > 10000) {
      for (const [candidate, bucket] of buckets) {
        if (bucket.resetAt <= now) buckets.delete(candidate);
      }
    }
    let bucket = buckets.get(bucketKey);
    if (!bucket || bucket.resetAt <= now) {
      bucket = { count: 0, resetAt: now + windowMs };
      buckets.set(bucketKey, bucket);
    }
    bucket.count += 1;
    if (bucket.count > max) {
      res.set("Retry-After", String(Math.max(1, Math.ceil((bucket.resetAt - now) / 1000))));
      return next(new HttpError(429, "RATE_LIMITED", "Too many requests"));
    }
    next();
  };
}

function requireJson(req, res, next) {
  if (req.method === "POST" && !req.is(["application/json", "application/*+json"])) {
    return next(new HttpError(415, "UNSUPPORTED_MEDIA_TYPE", "Content-Type must be application/json"));
  }
  next();
}

function bodyObject(req) {
  if (!req.body || typeof req.body !== "object" || Array.isArray(req.body)) {
    throw new HttpError(400, "INVALID_BODY", "A JSON object is required");
  }
  return req.body;
}

function eventIdFrom(body) {
  if (typeof body.eventId !== "string" || !UUID.test(body.eventId)) {
    throw new HttpError(400, "INVALID_EVENT_ID", "eventId must be a Keverd collection event UUID");
  }
  return body.eventId;
}

function challengeIdFrom(body) {
  if (typeof body.challengeId !== "string" || !UUID.test(body.challengeId)) {
    throw new HttpError(400, "INVALID_CHALLENGE_ID", "challengeId must be a UUID");
  }
  return body.challengeId;
}

function createRequireUser(auth) {
  return asyncRoute(async (req, res, next) => {
    const authorization = req.headers.authorization;
    const match = typeof authorization === "string" ? /^Bearer\s+([^\s]+)$/i.exec(authorization) : null;
    if (!match) throw new HttpError(401, "AUTH_REQUIRED", "A Bearer Supabase JWT is required");
    const token = match[1];
    if (token.length > 8192) throw new HttpError(401, "INVALID_SESSION", "Invalid session");

    let response;
    try {
      response = await auth.getUser(token);
    } catch {
      throw new HttpError(503, "AUTH_UNAVAILABLE", "Authentication is temporarily unavailable");
    }
    if (response?.error || !response?.data?.user?.id) {
      if (Number(response?.error?.status) >= 500) {
        throw new HttpError(503, "AUTH_UNAVAILABLE", "Authentication is temporarily unavailable");
      }
      throw new HttpError(401, "INVALID_SESSION", "Invalid session");
    }
    req.user = response.data.user;
    req.authToken = token;
    next();
  });
}

export function createApp({
  keverd,
  supabase,
  auth = supabase?.auth,
  repository = undefined,
  service = undefined,
  clock = () => new Date(),
  otpMaxAgeSeconds = 600,
  trustProxy = false,
  webOrigin = "",
  rateLimit = {},
  logger = console,
} = {}) {
  if (!auth || typeof auth.getUser !== "function") throw new TypeError("auth.getUser is required");
  const persistence = repository || (service ? null : new SupabaseRepository(supabase));
  const banking = service || new BankingService({ keverd, repository: persistence, clock, otpMaxAgeSeconds });
  const app = express();
  app.disable("x-powered-by");
  app.set("trust proxy", parseTrustProxy(trustProxy));

  app.use((req, res, next) => {
    res.set("X-Content-Type-Options", "nosniff");
    res.set("X-Frame-Options", "DENY");
    res.set("Referrer-Policy", "no-referrer");
    next();
  });

  // Optional exact-origin CORS for a separately hosted web client. Native Android
  // and same-origin deployments do not need CORS.
  app.use((req, res, next) => {
    const allowedOrigin = typeof webOrigin === "string" ? webOrigin.trim().replace(/\/$/, "") : "";
    const requestOrigin = req.headers.origin;
    if (allowedOrigin && requestOrigin) {
      res.vary("Origin");
      if (requestOrigin === allowedOrigin) {
        res.set("Access-Control-Allow-Origin", allowedOrigin);
        res.set("Access-Control-Allow-Headers", "Authorization, Content-Type");
        res.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        res.set("Access-Control-Max-Age", "600");
        if (req.method === "OPTIONS") return res.sendStatus(204);
      }
    }
    next();
  });

  // Unauthenticated liveness probe for containers and uptime checks. It sits before
  // the /api rate limiter so health checks cannot exhaust a client's quota.
  app.get("/healthz", (req, res) => {
    res.set("Cache-Control", "no-store");
    res.json({ status: "ok" });
  });

  const limits = {
    windowMs: rateLimit.windowMs ?? 15 * 60 * 1000,
    ipMax: rateLimit.ipMax ?? 120,
    userMax: rateLimit.userMax ?? 60,
    paymentMax: rateLimit.paymentMax ?? 30,
  };
  if (rateLimit !== false) {
    app.use("/api", createRateLimiter({
      ...limits,
      max: limits.ipMax,
      clock,
      key: (req) => `ip:${req.ip || req.socket.remoteAddress || "unknown"}`,
    }));
  }
  app.use("/api", (req, res, next) => {
    res.set("Cache-Control", "no-store");
    next();
  });
  app.use("/api", requireJson);
  app.use(express.json({ limit: "16kb", strict: true, type: ["application/json", "application/*+json"] }));

  const requireUser = createRequireUser(auth);
  const userLimiter = rateLimit === false ? (req, res, next) => next() : createRateLimiter({
    windowMs: limits.windowMs,
    max: limits.userMax,
    clock,
    key: (req) => `user:${req.user.id}`,
  });
  const paymentLimiter = rateLimit === false ? (req, res, next) => next() : createRateLimiter({
    windowMs: limits.windowMs,
    max: limits.paymentMax,
    clock,
    key: (req) => `payment:${req.user.id}`,
  });

  // Account data is returned only by a successful trusted-device check, OTP confirmation,
  // or payment. A JWT by itself must not bypass the device gate through this legacy route.
  app.get("/api/account", requireUser, userLimiter, (req, res, next) => {
    next(new HttpError(403, "DEVICE_CHECK_REQUIRED", "A trusted device check is required"));
  });

  app.post("/api/device-check", requireUser, userLimiter, asyncRoute(async (req, res) => {
    const body = bodyObject(req);
    const kind = body.kind === undefined ? "login" : body.kind;
    if (kind !== "login" && kind !== "recheck") {
      throw new HttpError(400, "INVALID_KIND", "kind must be login or recheck");
    }
    const result = await banking.deviceCheck({
      userId: req.user.id,
      eventId: eventIdFrom(body),
      kind,
      requestIp: req.ip,
      userAgent: req.headers["user-agent"],
    });
    res.json(result);
  }));

  app.post("/api/device-check/confirm", requireUser, userLimiter, asyncRoute(async (req, res) => {
    const body = bodyObject(req);
    const result = await banking.confirmChallenge({
      userId: req.user.id,
      token: req.authToken,
      challengeId: challengeIdFrom(body),
    });
    res.json(result);
  }));

  app.post("/api/demo-payment", requireUser, userLimiter, paymentLimiter, asyncRoute(async (req, res) => {
    const body = bodyObject(req);
    if (!Number.isInteger(body.amountCents) || body.amountCents < 100 || body.amountCents > 10000) {
      throw new HttpError(400, "INVALID_AMOUNT", "amountCents must be an integer from 100 to 10000");
    }
    const recipient = body.recipient === undefined ? "Amara Njeri" : body.recipient;
    if (typeof recipient !== "string" || !recipient.trim() || recipient.trim().length > 100) {
      throw new HttpError(400, "INVALID_RECIPIENT", "recipient must be a name up to 100 characters");
    }
    const result = await banking.demoPayment({
      userId: req.user.id,
      eventId: eventIdFrom(body),
      amountCents: body.amountCents,
      recipient: recipient.trim(),
      requestIp: req.ip,
    });
    res.json(result);
  }));

  app.use("/api", (req, res, next) => next(new HttpError(404, "NOT_FOUND", "API route not found")));

  app.use((error, req, res, next) => {
    if (res.headersSent) return next(error);
    if (error?.type === "entity.too.large") {
      return res.status(413).json({ error: "JSON body is too large", code: "PAYLOAD_TOO_LARGE" });
    }
    if (error instanceof SyntaxError && error?.status === 400 && Object.hasOwn(error, "body")) {
      return res.status(400).json({ error: "Malformed JSON", code: "INVALID_JSON" });
    }
    if (error instanceof HttpError) {
      return res.status(error.status).json({ error: error.message, code: error.code, ...error.details });
    }
    logger.error?.(error);
    return res.status(500).json({ error: "Server error", code: "INTERNAL_ERROR" });
  });

  return app;
}
