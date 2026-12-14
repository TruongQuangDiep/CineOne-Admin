
import { DurableObject } from "cloudflare:workers";

const SECRET_KEYS = [
    // SMTP
    "SPRING_MAIL_HOST",
    "SPRING_MAIL_PORT",
    "SPRING_MAIL_USERNAME",
    "SPRING_MAIL_PASSWORD",

    // payOS
    "PAYOS_CLIENT_ID",
    "PAYOS_API_KEY",
    "PAYOS_CHECKSUM_KEY",

    // Cloudinary
    "CLOUDINARY_CLOUD_NAME",
    "CLOUDINARY_API_KEY",
    "CLOUDINARY_API_SECRET",

    // Gemini
    "GEMINI_API_KEY",
    "GEMINI_MODEL",

    // Twilio
    "ACCOUNT_SID",
    "AUTH_TOKEN",
    "VERIFY_SERVICE_SID",

    // JWT
    "JWT_SECRET",

    // Internal sync
    "INTERNAL_SYNC_SECRET",

    // TMDB
    "TMDB_ACCESS_TOKEN",

    // Railway MySQL
    "RAILWAY_DB_URL",
    "RAILWAY_DB_USERNAME",
    "RAILWAY_DB_PASSWORD",

    // Firebase
    "FIREBASE_SERVICE_ACCOUNT_BASE64"
];

const INACTIVITY_TIMEOUT = 15 * 60 * 1000;

function internalAllowed(request, env) {
    const expected = env.INTERNAL_SYNC_SECRET || "";
    const actual =
        request.headers.get("X-Internal-Sync-Secret") || "";

    if (expected.length < 32
            || expected.length !== actual.length) {
        return false;
    }

    let diff = 0;

    for (let i = 0; i < expected.length; i++) {
        diff |= expected.charCodeAt(i) ^ actual.charCodeAt(i);
    }

    return diff === 0;
}

export class CineOneContainer extends DurableObject {

    constructor(ctx, env) {
        super(ctx, env);

        if (ctx.container.running) {
            ctx.blockConcurrencyWhile(() =>
                ctx.container.setInactivityTimeout(INACTIVITY_TIMEOUT)
            );
        }
    }

    async startBackend() {
        const container = this.ctx.container;

        if (!container.running) {

            const runtimeEnv = {
                SPRING_PROFILES_ACTIVE: "railway",
                SERVER_PORT: "8080",
                SERVER_FORWARD_HEADERS_STRATEGY: "framework",
                TZ: "Asia/Ho_Chi_Minh",
                JAVA_TOOL_OPTIONS: "-Duser.timezone=Asia/Ho_Chi_Minh",
                CINEONE_CLOUD_SYNC_ENABLED: "true",
                CINEONE_SYNC_JAVA_SCHEDULER_ENABLED: "false",
                CINEONE_WORKER_URL:
                    "https://cineone-admin.diepgeminibot.workers.dev",
                PAYOS_RETURN_URL: "https://cineone-admin.diepgeminibot.workers.dev/payment/success",
                PAYOS_CANCEL_URL: "https://cineone-admin.diepgeminibot.workers.dev/payment/cancel"
            };

            for (const key of SECRET_KEYS) {
                if (!this.env[key]) {
                    throw new Error(`Missing configuration: ${key}`);
                }

                runtimeEnv[key] = this.env[key];
            }

            container.start({
                image: container.images.base,
                instance: "basic",
                enableInternet: true,
                env: runtimeEnv
            });
        }

        await container.setInactivityTimeout(INACTIVITY_TIMEOUT);

        const port = container.getTcpPort(8080);
        const deadline = Date.now() + 120000;

        while (Date.now() < deadline) {
            try {
                const response = await port.fetch(
                    "http://container/login",
                    {
                        redirect: "manual",
                        signal: AbortSignal.timeout(2000)
                    }
                );

                await response.body?.cancel();

                if (response.status >= 200 && response.status < 400) {
                    return;
                }
            } catch {
                // Backend đang khởi động
            }

            await scheduler.wait(500);
        }

        throw new Error("Backend startup timeout");
    }

    async ensureReady() {
        this.starting ??= this.startBackend().finally(() => {
            this.starting = undefined;
        });

        await this.starting;
    }

    async arm(delay = 60000) {
        const next = Date.now() + delay;
        const old = await this.ctx.storage.getAlarm();

        if (old === null || old > next) {
            await this.ctx.storage.setAlarm(next);
        }
    }

    async scheduleDaily(date) {
        const old = await this.ctx.storage.get("autoBatch");

        if (old?.date === date
                || old?.status === "RUNNING") {
            return;
        }

        await this.ctx.storage.put("autoBatch", {
            date,
            status: "RUNNING",
            index: 0,
            results: [],
            expiresAt: Date.now() + 600000
        });

        await this.arm(1000);
    }

    async api(path, body) {
        const response =
            await this.ctx.container.getTcpPort(8080).fetch(
                `http://container/api/internal/sync/${path}`,
                {
                    method:
                        body === undefined ? "GET" : "POST",
                    headers: {
                        "Content-Type": "application/json",
                        "X-Internal-Sync-Secret":
                            this.env.INTERNAL_SYNC_SECRET
                    },
                    body: body === undefined
                        ? undefined
                        : JSON.stringify(body),
                    signal: AbortSignal.timeout(10000)
                }
            );

        if (!response.ok) {
            const error = new Error(
                `Internal sync HTTP ${response.status}`
            );

            error.status = response.status;

            let detail = null;

            try {
                detail = await response.json();
            } catch {
                // Phan hoi khong phai JSON.
            }

            const allowed = new Set([
                "SYNC_DEADLINE_EXPIRED",
                "SYNC_DEADLINE_TOO_FAR",
                "SYNC_INVALID_PROVIDER",
                "SYNC_INVALID_REQUEST_KEY",
                "SYNC_AUTO_DISABLED"
            ]);

            error.code = allowed.has(detail?.code)
                ? detail.code
                : `HTTP_${response.status}`;

            throw error;
        }

        return response.json();
    }

    async watch(request) {
        if (request.method !== "POST"
                || !internalAllowed(request, this.env)) {
            return new Response(null, { status: 401 });
        }

        let body;

        try {
            body = await request.json();
        } catch {
            return new Response(null, { status: 400 });
        }

        if (!body
                || typeof body !== "object"
                || !Number.isSafeInteger(body.logId)
                || body.logId <= 0
                || !Number.isSafeInteger(body.deadlineAt)
                || body.deadlineAt > Date.now() + 3 * 3600000) {
            return new Response(null, { status: 400 });
        }

        const key = `watch:${body.logId}`;
        const old = await this.ctx.storage.get(key);

        await this.ctx.storage.put(key, {
            ...old,
            logId: body.logId,
            deadlineAt: Math.min(
                old?.deadlineAt ?? body.deadlineAt,
                body.deadlineAt
            )
        });

        await this.arm();

        return new Response(null, { status: 204 });
    }

    queueLive(job) {
        return ["QUEUED", "STARTING", "RUNNING"].includes(job.status);
    }

    async queueEdit(action) {
        const run = (this.queueTail || Promise.resolve()).then(async () => {
            const state = await this.ctx.storage.get("syncQueue") || { seq: 0, jobs: [], aliases: {} };
            const result = await action(state);
            const live = state.jobs.filter(j => this.queueLive(j));
            const done = state.jobs.filter(j => !this.queueLive(j))
                .sort((a, b) => (b.finishedAt || 0) - (a.finishedAt || 0)).slice(0, 32);
            state.jobs = [...live, ...done];
            state.aliases = Object.fromEntries(Object.entries(state.aliases)
                .filter(([, a]) => Date.now() - a.at < 7 * 86400000 && state.jobs.some(j => j.id === a.id))
                .sort((a, b) => b[1].at - a[1].at).slice(0, 256));
            if (new TextEncoder().encode(JSON.stringify(state)).length > 120000) throw new Error("Queue full");
            await this.ctx.storage.put("syncQueue", state);
            return result;
        });
        this.queueTail = run.catch(() => {});
        return run;
    }

    queueView(state) {
        let position = 0;
        const live = state.jobs.filter(j => this.queueLive(j)).sort((a, b) => a.seq - b.seq);
        const done = state.jobs.filter(j => !this.queueLive(j))
            .sort((a, b) => (b.finishedAt || 0) - (a.finishedAt || 0));
        return { enabled: true, items: [...live, ...done].map(job => ({
            ...job, position: job.status === "QUEUED" ? ++position : null
        })) };
    }

    async manualQueue(request) {
        if (!internalAllowed(request, this.env)) return new Response(null, { status: 401 });
        if (request.method === "GET") {
            return Response.json(this.queueView(await this.ctx.storage.get("syncQueue")
                || { seq: 0, jobs: [], aliases: {} }));
        }
        if (request.method !== "POST") return new Response(null, { status: 405 });
        let body;
        try { body = await request.json(); } catch { return new Response(null, { status: 400 }); }
        if (!body || !Number.isSafeInteger(body.providerId) || body.providerId <= 0
                || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(body.requestKey || "")) {
            return new Response(null, { status: 400 });
        }
        const result = await this.queueEdit(state => {
            const alias = state.aliases[body.requestKey];
            let job = state.jobs.find(j => j.id === (alias?.id || body.requestKey));
            if (job && job.providerId !== body.providerId) throw new Error("Request key reused");
            let duplicate = Boolean(job);
            if (!job) {
                job = state.jobs.find(j => j.providerId === body.providerId && this.queueLive(j));
                duplicate = Boolean(job);
            }
            if (!job) {
                if (state.jobs.filter(j => this.queueLive(j)).length >= 64) throw new Error("Queue full");
                job = { id: body.requestKey, seq: ++state.seq, kind: "MANUAL",
                    providerId: body.providerId, providerName: String(body.providerName || body.providerId).slice(0, 100),
                    requestKey: `manual:${body.requestKey}`, status: "QUEUED", enqueuedAt: Date.now() };
                state.jobs.push(job);
            }
            job.manualRequested = true;
            state.aliases[body.requestKey] = { id: job.id, at: Date.now() };
            return { queueId: job.id, status: job.status, duplicate };
        });
        await this.arm(1000);
        return Response.json(result, { status: 202 });
    }

    async prepareAutoQueue() {
        const batch = await this.ctx.storage.get("autoBatch");
        if (batch?.status !== "RUNNING" || batch.queueRefs) return;
        const plan = await this.api("plan");
        if (!plan.enabled) {
            batch.status = "SKIPPED";
            await this.ctx.storage.put("autoBatch", batch);
            return;
        }
        const ids = batch.providerIds || plan.providerIds;
        const names = new Map((plan.providers || []).map(p => [p.id, p.name]));
        const offset = batch.index || 0;
        batch.queueRefs = await this.queueEdit(state => ids.slice(offset).map((providerId, n) => {
            const id = `auto:${batch.date}:${providerId}`;
            let job = state.jobs.find(j => j.id === id)
                || state.jobs.find(j => j.providerId === providerId && this.queueLive(j));
            if (!job) {
                job = { id, seq: ++state.seq, kind: "AUTO", providerId,
                    providerName: names.get(providerId) || `Nhà cung cấp ${providerId}`,
                    requestKey: id, status: "QUEUED", enqueuedAt: Date.now() };
                if (n === 0 && batch.providerDeadline) {
                    job.deadlineAt = batch.providerDeadline;
                    job.status = batch.logId ? "RUNNING" : "STARTING";
                    if (batch.logId) job.logId = batch.logId;
                }
                state.jobs.push(job);
            }
            return job.id;
        }));
        batch.previousResults = batch.results || [];
        await this.ctx.storage.put("autoBatch", batch);
    }

    async queuePatch(id, changes) {
        return this.queueEdit(state => {
            const job = state.jobs.find(j => j.id === id);
            if (!job) throw new Error("Missing queue job");
            Object.assign(job, changes);
            return { ...job };
        });
    }

    async advanceQueue() {
        const job = await this.queueEdit(state => {
            let current = state.jobs.find(j => ["STARTING", "RUNNING"].includes(j.status));
            if (!current) {
                current = state.jobs.filter(j => j.status === "QUEUED").sort((a, b) => a.seq - b.seq)[0];
                if (current) Object.assign(current, { status: "STARTING", startedAt: Date.now(), deadlineAt: Date.now() + 7200000 });
            }
            return current ? { ...current } : null;
        });
        if (!job) return false;
        if (job.logId) {
            const log = await this.api(`logs/${job.logId}`);
            if (log.busy || log.status === "PROCESSING") return false;
            if (log.phase === "RETRYABLE" && Date.now() < job.deadlineAt) {
                await this.queuePatch(job.id, { status: "STARTING", logId: null });
                return true;
            }
            await this.queuePatch(job.id, { status: log.phase === "INTERRUPTED" ? "INTERRUPTED" : log.status,
                finishedAt: Date.now() });
            return true;
        }
        if (Date.now() >= job.deadlineAt) {
            await this.queuePatch(job.id, {
                status: "FAILED",
                finishedAt: Date.now(),
                lastErrorCode: "SYNC_START_WINDOW_EXPIRED",
                lastHttpStatus: null,
                lastErrorAt: Date.now()
            });

            return true;
        }
        const manual = job.kind === "MANUAL" || job.manualRequested;
        if (!manual && !(await this.api("plan")).enabled) {
            await this.queuePatch(job.id, { status: "SKIPPED", finishedAt: Date.now() });
            return true;
        }
        try {
            const started = await this.api(manual ? "manual-start" : "start", {
                providerId: job.providerId, requestKey: job.requestKey, deadlineAt: job.deadlineAt
            });
            await this.queuePatch(job.id, {
                status: "RUNNING",
                logId: started.id,
                startedAt: job.startedAt || Date.now(),
                lastErrorCode: null,
                lastHttpStatus: null,
                lastErrorAt: null
            });
        } catch (e) {
            const failure = {
                lastErrorCode: e.code || (
                    e.status
                        ? `HTTP_${e.status}`
                        : "SYNC_START_CONNECTION_ERROR"
                ),
                lastHttpStatus: e.status || null,
                lastErrorAt: Date.now()
            };

            console.warn(
                "Sync start rejected",
                JSON.stringify({
                    providerId: job.providerId,
                    code: failure.lastErrorCode,
                    httpStatus: failure.lastHttpStatus
                })
            );

            if (e.status === 409) {
                await this.queuePatch(job.id, {
                    ...failure,
                    status: "QUEUED",
                    deadlineAt: null,
                    startedAt: null
                });
            } else if ([400, 404].includes(e.status)) {
                await this.queuePatch(job.id, {
                    ...failure,
                    status: "FAILED",
                    finishedAt: Date.now()
                });

                return true;
            } else {
                await this.queuePatch(job.id, failure);
                throw e;
            }
        }
        return false;
    }

    async updateAutoQueueResult() {
        const batch = await this.ctx.storage.get("autoBatch");
        if (batch?.status !== "RUNNING" || !batch.queueRefs) return;
        const state = await this.ctx.storage.get("syncQueue");
        const jobs = batch.queueRefs.map(id => state.jobs.find(j => j.id === id));
        if (jobs.some(j => j && this.queueLive(j))) return;
        const statuses = [...(batch.previousResults || []).map(r => r.status), ...jobs.map(j => j?.status || "FAILED")];
        batch.status = !statuses.length ? "FAILED" : statuses.every(s => s === "SKIPPED") ? "SKIPPED" : statuses.every(s => s === "SUCCESS") ? "SUCCEEDED"
            : statuses.some(s => s === "SUCCESS") ? "PARTIAL" : "FAILED";
        await this.ctx.storage.put("autoBatch", batch);
    }

    async alarm() {
        const batch = await this.ctx.storage.get("autoBatch");
        const queue = await this.ctx.storage.get("syncQueue");
        const watches = await this.ctx.storage.list({ prefix: "watch:" });
        if (batch?.status !== "RUNNING" && !queue?.jobs.some(j => this.queueLive(j)) && !watches.size) return;
        let progressed = false;
        try {
            await this.ensureReady();
            for (const [key, entry] of watches) {
                try {
                    const log = await this.api(`logs/${entry.logId}`);
                    if (!log.busy && log.status !== "PROCESSING") await this.ctx.storage.delete(key);
                    else if (Date.now() >= entry.deadlineAt) {
                        await this.api(`logs/${entry.logId}/cancel`, {});
                        if (!entry.warned) {
                            await this.ctx.storage.put(key, { ...entry, warned: true });
                            await this.ctx.storage.put("lastSyncIssue", { logId: entry.logId, at: Date.now(), reason: "Đang chờ tác vụ quá hạn dừng." });
                        }
                    }
                } catch (e) { if (e.status === 404) await this.ctx.storage.delete(key); else throw e; }
            }
            await this.prepareAutoQueue();
            progressed = await this.advanceQueue();
            await this.updateAutoQueueResult();
        } catch {
            console.error("Queue watchdog will retry");
            if (batch?.status === "RUNNING" && !batch.queueRefs && Date.now() >= batch.expiresAt) {
                batch.status = "INTERRUPTED";
                await this.ctx.storage.put("autoBatch", batch);
            }
        } finally {
            const current = await this.ctx.storage.get("autoBatch");
            const state = await this.ctx.storage.get("syncQueue");
            const left = await this.ctx.storage.list({ prefix: "watch:" });
            if (current?.status === "RUNNING" || state?.jobs.some(j => this.queueLive(j)) || left.size)
                await this.arm(progressed ? 1000 : 60000);
        }
    }

    async fetch(request) {
        const path = new URL(request.url).pathname;
        if (path === "/__cineone/manual-queue") return this.manualQueue(request);


        if (path === "/__cineone/status") {
            if (!internalAllowed(request, this.env)) {
                return new Response(null, { status: 401 });
            }

            return Response.json({
                batch:
                    await this.ctx.storage.get("autoBatch")
                        ?? null,
                issue:
                    await this.ctx.storage.get("lastSyncIssue")
                        ?? null,
                watching: [
                    ...(await this.ctx.storage.list({
                        prefix: "watch:"
                    })).values()
                ]
            });
        }

        if (path === "/__cineone/settings") {
            if (!internalAllowed(request, this.env)) {
                return new Response(null, { status: 401 });
            }

            if (request.method === "GET") {
                return Response.json(
                    await this.ctx.storage.get("systemSettings")
                        ?? null
                );
            }

            if (request.method !== "PUT") {
                return new Response(null, { status: 405 });
            }

            const text = await request.text();

            if (text.length > 8192) {
                return new Response(null, { status: 413 });
            }

            try {
                const body = JSON.parse(text);

                if (!body
                        || typeof body !== "object"
                        || Array.isArray(body)) {
                    return new Response(null, { status: 400 });
                }

                await this.ctx.storage.put(
                    "systemSettings", body);

                return Response.json({ saved: true });

            } catch {
                return new Response(null, { status: 400 });
            }
        }

        if (path === "/__cineone/watch") {
            return this.watch(request);
        }

        try {
            await this.ensureReady();
        } catch {
            return new Response("CineOne backend unavailable", {
                status: 503
            });
        }

        const originalUrl = new URL(request.url);
        const targetUrl = new URL(request.url);

        targetUrl.protocol = "http:";
        targetUrl.host = "container";

        const headers = new Headers(request.headers);

        headers.delete("host");
        headers.delete("forwarded");
        headers.delete("x-forwarded-prefix");
        headers.delete("x-forwarded-for");

        headers.set("x-forwarded-host", originalUrl.host);
        headers.set("x-forwarded-proto", originalUrl.protocol.slice(0, -1));
        headers.set("x-forwarded-port",
            originalUrl.port ||
            (originalUrl.protocol === "https:" ? "443" : "80")
        );

        const forwarded = new Request(targetUrl, {
            method: request.method,
            headers,
            body: request.body,
            redirect: "manual"
        });

        return this.ctx.container
            .getTcpPort(8080)
            .fetch(forwarded);
    }
}

export default {
    async scheduled(event, env) {
        const date = new Date(
            event.scheduledTime + 7 * 3600000
        ).toISOString().slice(0, 10);

        await env.CINEONE_CONTAINER
            .getByName("cineone-main")
            .scheduleDaily(date);
    },

    async fetch(request, env) {
        const path = new URL(request.url).pathname;

        if ((path.startsWith("/__cineone/")
                || path.startsWith("/api/internal/sync"))
                && !internalAllowed(request, env)) {

            return new Response(null, { status: 401 });
        }

        return env.CINEONE_CONTAINER
            .getByName("cineone-main")
            .fetch(request);
    }
};
