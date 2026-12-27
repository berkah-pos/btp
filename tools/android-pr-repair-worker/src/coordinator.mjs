import { decideClaim, makeRunKey, MAX_PROCESSING_ATTEMPTS } from "./lib.mjs";

const DAY_MS = 24 * 60 * 60 * 1000;
const PROCESSING_LEASE_MS = 2 * 60 * 1000;

function jsonResponse(value, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" }
  });
}

export class RunCoordinator {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this.sql = ctx.storage.sql;
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS runs (" +
      "run_key TEXT PRIMARY KEY, status TEXT NOT NULL, attempts INTEGER NOT NULL, " +
      "lease_until INTEGER NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)"
    );
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS daily_quota (" +
      "day INTEGER PRIMARY KEY, used INTEGER NOT NULL)"
    );
  }

  async fetch(request) {
    if (request.method !== "POST") return jsonResponse({ ok: false, error: "METHOD_NOT_ALLOWED" }, 405);
    const path = new URL(request.url).pathname;
    let body;
    try {
      body = await request.json();
    } catch {
      return jsonResponse({ ok: false, error: "INVALID_JSON" }, 400);
    }

    if (path === "/claim") return this.claim(body);
    if (path === "/finish") return this.finish(body);
    return jsonResponse({ ok: false, error: "NOT_FOUND" }, 404);
  }

  claim(body) {
    let key;
    try {
      key = makeRunKey(body.runId, body.runAttempt);
    } catch {
      return jsonResponse({ ok: false, error: "INVALID_RUN_KEY" }, 400);
    }

    const now = Date.now();
    const day = Math.floor(now / DAY_MS);
    const dailyLimit = Math.min(10, Math.max(1, Number(this.env.MAX_DAILY_ANALYSES) || 3));
    const result = this.ctx.storage.transactionSync(() => {
      const current = this.sql.exec(
        "SELECT status, attempts, lease_until AS leaseUntil FROM runs WHERE run_key = ?",
        key
      ).toArray()[0] || null;
      const quotaRow = this.sql.exec("SELECT used FROM daily_quota WHERE day = ?", day).toArray()[0];
      const dailyUsed = Number(quotaRow?.used || 0);
      const decision = decideClaim(current, now, dailyUsed, dailyLimit, MAX_PROCESSING_ATTEMPTS);
      if (!decision.claimed) return decision;

      this.sql.exec(
        "INSERT INTO daily_quota(day, used) VALUES(?, 1) " +
        "ON CONFLICT(day) DO UPDATE SET used = used + 1",
        day
      );
      this.sql.exec(
        "INSERT INTO runs(run_key, status, attempts, lease_until, created_at, updated_at) " +
        "VALUES(?, 'processing', ?, ?, ?, ?) " +
        "ON CONFLICT(run_key) DO UPDATE SET status='processing', attempts=excluded.attempts, " +
        "lease_until=excluded.lease_until, updated_at=excluded.updated_at",
        key,
        decision.attempts,
        now + PROCESSING_LEASE_MS,
        now,
        now
      );
      this.sql.exec("DELETE FROM runs WHERE created_at < ?", now - 30 * DAY_MS);
      this.sql.exec("DELETE FROM daily_quota WHERE day < ?", day - 7);
      return decision;
    });
    return jsonResponse({ ok: true, ...result });
  }

  finish(body) {
    let key;
    try {
      key = makeRunKey(body.runId, body.runAttempt);
    } catch {
      return jsonResponse({ ok: false, error: "INVALID_RUN_KEY" }, 400);
    }
    const allowed = new Set(["completed", "ignored", "failed"]);
    if (!allowed.has(body.status)) return jsonResponse({ ok: false, error: "INVALID_STATUS" }, 400);

    const now = Date.now();
    const leaseUntil = body.status === "failed" ? now + 30_000 : 0;
    const result = this.ctx.storage.transactionSync(() => this.sql.exec(
      "UPDATE runs SET status = ?, lease_until = ?, updated_at = ? WHERE run_key = ?",
      body.status,
      leaseUntil,
      now,
      key
    ).rowsWritten);
    return jsonResponse({ ok: true, updated: result > 0 });
  }
}
