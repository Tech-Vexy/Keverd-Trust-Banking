import { RepositoryError } from "./errors.js";

export class SupabaseRepository {
  constructor(supabase) {
    if (!supabase || typeof supabase.rpc !== "function") throw new TypeError("supabase.rpc is required");
    this.supabase = supabase;
  }

  async call(functionName, parameters) {
    let response;
    try {
      response = await this.supabase.rpc(functionName, parameters);
    } catch (error) {
      throw new RepositoryError("Supabase RPC request failed", { cause: error });
    }
    if (response.error) {
      throw new RepositoryError(response.error.message || "Supabase RPC failed", {
        code: response.error.code,
        details: response.error.details,
      });
    }
    if (!response.data || typeof response.data !== "object" || Array.isArray(response.data)) {
      throw new RepositoryError("Supabase RPC returned no result", { code: "EMPTY_RPC_RESPONSE" });
    }
    return response.data;
  }

  consumeDeviceCheck(args) {
    return this.call("consume_device_check", {
      p_user_id: args.userId,
      p_event_id: args.eventId,
      p_device_id: args.deviceId,
      p_kind: args.kind,
      p_action: args.action,
      p_ip: args.ip,
      p_user_agent: args.userAgent,
      p_reasons: args.reasons,
      p_risk_score: args.riskScore,
      p_trust_score: args.trustScore,
      p_country: args.country,
      p_keverd_times_seen: args.keverdTimesSeen,
      p_keverd_first_seen: args.keverdFirstSeen,
      p_keverd_last_seen: args.keverdLastSeen,
    });
  }

  confirmChallenge({ userId, challengeId }) {
    return this.call("confirm_device_challenge", {
      p_user_id: userId,
      p_challenge_id: challengeId,
    });
  }

  getDemoAccount(userId) {
    return this.call("get_demo_account", { p_user_id: userId });
  }

  consumeDemoPayment(args) {
    return this.call("consume_demo_payment", {
      p_user_id: args.userId,
      p_event_id: args.eventId,
      p_amount_cents: args.amountCents,
      p_device_id: args.deviceId,
      p_action: args.action,
      p_ip: args.ip,
      p_reasons: args.reasons,
      p_risk_score: args.riskScore,
      p_trust_score: args.trustScore,
      p_country: args.country,
      p_keverd_times_seen: args.keverdTimesSeen,
      p_keverd_first_seen: args.keverdFirstSeen,
      p_keverd_last_seen: args.keverdLastSeen,
      p_recipient: args.recipient,
    });
  }
}
