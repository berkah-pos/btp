import { decideClaim, makeRunKey, MAX_PROCESSING_ATTEMPTS } from "./lib.mjs";
import { processRepairRun } from "./repair.mjs";

const DAY_MS = 24 * 60 * 60 * 1000;
const LEASE_MS = 15 * 60 * 1000;

function jsonResponse(value, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store"
    }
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
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS repair_jobs (" +
      "run_key TEXT PRIMARY KEY, payload_json TEXT NOT NULL, status TEXT NOT NULL, " +
      "attempts INTEGER NOT NULL DEFAULT 0, last_error TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)"
    );
  }

  async fetch(request) {
    if (request.method !== "POST") {
      return jsonResponse({ ok: false, error: "METHOD_NOT_ALLOWED" }, 405);
    }
    const path = new URL(request.url).pathname;
    if (path !== "/enqueue") return jsonResponse({ ok: false, error: "NOT_FOUND" }, 404);

    let body;
    try {
      body = await request.json();
    } catch {
      return jsonResponse({ ok: false, error: "INVALID_JSON" }, 400);
    }
    return this.enqueue(body);
  }

  async enqueue(body) {
    const runId = body?.runId;
    const runAttempt = body?.runAttempt;
    const installationId = body?.installationId;
    let runKey;
    try {
      runKey = makeRunKey(runId, runAttempt);
    } catch {
      return jsonResponse({ ok: false, error: "INVALID_RUN_KEY" }, 400);
    }
    if (!Number.isSafeInteger(installationId) || installationId <= 0) {
      return jsonResponse({ ok: false, error: "INVALID_INSTALLATION_ID" }, 400);
    }

    const now = Date.now();
    const day = Math.floor(now / DAY_MS);
    const dailyLimit = Math.min(10, Math.max(1, Number(this.env.MAX_DAILY_REPAIRS) || 3));
    const payload = JSON.stringify({ runId, runAttempt, installationId });

    const decision = this.ctx.storage.transactionSync(() => {
      const current = this.sql.exec(
        "SELECT status, attempts, lease_until AS leaseUntil FROM runs WHERE run_key = ?",
        runKey
      ).toArray()[0] || null;
      const quotaRow = this.sql.exec(
        "SELECT used FROM daily_quota WHERE day = ?",
        day
      ).toArray()[0];
      const dailyUsed = Number(quotaRow?.used || 0);
      const result = decideClaim(current, now, dailyUsed, dailyLimit, MAX_PROCESSING_ATTEMPTS);
      if (!result.claimed) return result;

      this.sql.exec(
        "INSERT INTO daily_quota(day, used) VALUES(?, 1) " +
        "ON CONFLICT(day) DO UPDATE SET used = used + 1",
        day
      );
      this.sql.exec(
        "INSERT INTO runs(run_key, status, attempts, lease_until, created_at, updated_at) " +
        "VALUES(?, 'queued', ?, ?, ?, ?) " +
        "ON CONFLICT(run_key) DO UPDATE SET status='queued', attempts=excluded.attempts, " +
        "lease_until=excluded.lease_until, updated_at=excluded.updated_at",
        runKey,
        result.attempts,
        now + LEASE_MS,
        now,
        now
      );
      this.sql.exec(
        "INSERT INTO repair_jobs(run_key, payload_json, status, attempts, last_error, created_at, updated_at) " +
        "VALUES(?, ?, 'queued', 0, NULL, ?, ?) " +
        "ON CONFLICT(run_key) DO UPDATE SET payload_json=excluded.payload_json, status='queued', " +
        "last_error=NULL, updated_at=excluded.updated_at",
        runKey,
        payload,
        now,
        now
      );
      this.sql.exec("DELETE FROM runs WHERE created_at < ?", now - 30 * DAY_MS);
      this.sql.exec("DELETE FROM repair_jobs WHERE created_at < ?", now - 30 * DAY_MS);
      this.sql.exec("DELETE FROM daily_quota WHERE day < ?", day - 7);
      return result;
    });

    if (!decision.claimed) {
      if (decision.reason === "already_processing") {
        const existingJob = this.sql.exec(
          "SELECT status FROM repair_jobs WHERE run_key = ?",
          runKey
        ).toArray()[0];
        const scheduledAlarm = await this.ctx.storage.getAlarm();

        // A first delivery can persist the queue row and then fail while
        // scheduling its alarm. A GitHub redelivery safely re-arms only a
        // still-queued job with no alarm; an active processing job is not duplicated.
        if (existingJob?.status === "queued" && scheduledAlarm === null) {
          await this.ctx.storage.setAlarm(Date.now() + 50);
          return jsonResponse({
            ok: true,
            accepted: true,
            rearmed: true,
            run_key: runKey
          }, 202);
        }
      }
      return jsonResponse({ ok: true, accepted: false, reason: decision.reason || "duplicate" }, 202);
    }

    await this.ctx.storage.setAlarm(Date.now() + 50);
    return jsonResponse({
      ok: true,
      accepted: true,
      run_key: runKey,
      attempt: decision.attempts
    }, 202);
  }

  async alarm() {
    const job = this.sql.exec(
      "SELECT run_key, payload_json, attempts FROM repair_jobs " +
      "WHERE status IN ('queued', 'processing') ORDER BY created_at ASC LIMIT 1"
    ).toArray()[0];
    if (!job) return;

    const attempt = Number(job.attempts || 0) + 1;
    const now = Date.now();
    this.sql.exec(
      "UPDATE repair_jobs SET status='processing', attempts=?, updated_at=? WHERE run_key=?",
      attempt,
      now,
      job.run_key
    );
    this.sql.exec(
      "UPDATE runs SET status='processing', lease_until=?, updated_at=? WHERE run_key=?",
      now + LEASE_MS,
      now,
      job.run_key
    );

    try {
      const payload = JSON.parse(job.payload_json);
      const result = await processRepairRun(payload, this.env);
      const status = result.status === "completed" ? "completed" : "ignored";
      this.sql.exec(
        "UPDATE repair_jobs SET status=?, payload_json='{}', last_error=?, updated_at=? WHERE run_key=?",
        status,
        result.reason || null,
        Date.now(),
        job.run_key
      );
      this.sql.exec(
        "UPDATE runs SET status=?, lease_until=0, updated_at=? WHERE run_key=?",
        status,
        Date.now(),
        job.run_key
      );
      console.log("android-pr-repair", {
        run_key: job.run_key,
        status,
        commit_sha: result.commit_sha || null,
        changed_paths: result.changed_paths || []
      });
    } catch (error) {
      const message = String(error?.message || error || "UNKNOWN").slice(0, 120);
      const failedAt = Date.now();
      if (attempt < MAX_PROCESSING_ATTEMPTS) {
        const delay = Math.min(2 ** attempt * 1000, 60_000);
        this.sql.exec(
          "UPDATE repair_jobs SET status='queued', last_error=?, updated_at=? WHERE run_key=?",
          message,
          failedAt,
          job.run_key
        );
        this.sql.exec(
          "UPDATE runs SET status='failed', attempts=?, lease_until=?, updated_at=? WHERE run_key=?",
          attempt,
          failedAt + delay,
          failedAt,
          job.run_key
        );
        console.error("android-pr-repair retry scheduled", {
          run_key: job.run_key,
          attempt,
          error: message
        });
        await this.ctx.storage.setAlarm(failedAt + delay);
        return;
      }

      this.sql.exec(
        "UPDATE repair_jobs SET status='failed', payload_json='{}', last_error=?, updated_at=? WHERE run_key=?",
        message,
        failedAt,
        job.run_key
      );
      this.sql.exec(
        "UPDATE runs SET status='failed', attempts=?, lease_until=0, updated_at=? WHERE run_key=?",
        attempt,
        failedAt,
        job.run_key
      );
      console.error("android-pr-repair stopped after retry budget", {
        run_key: job.run_key,
        attempt,
        error: message
      });
    }

    const remaining = this.sql.exec(
      "SELECT COUNT(*) AS n FROM repair_jobs WHERE status='queued'"
    ).toArray()[0];
    if (Number(remaining?.n || 0) > 0) {
      await this.ctx.storage.setAlarm(Date.now() + 50);
    }
  }
}
