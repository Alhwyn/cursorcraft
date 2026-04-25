/**
 * Cursor Cloud Agents API v0 — list/status/conversation/artifacts/lifecycle.
 * (Streaming + run /runs remain on v1 in server.ts; see README.)
 */
const V0 = "https://api.cursor.com/v0";
const DEFAULT_TIMEOUT_MS = 15_000;
/** Per docs: /v0/repositories "can take tens of seconds to respond". */
const REPOSITORIES_TIMEOUT_MS = 60_000;
/** Background key check after paste; does not block Connect. */
export const KEY_PASTE_VALIDATE_TIMEOUT_MS = 8_000;

/** Exponential backoff on 429, per https://cursor.com/docs/api#1-implement-exponential-backoff */
const BACKOFF_MAX_RETRIES = 4;
const BACKOFF_BASE_MS = 1_000;
const BACKOFF_CAP_MS = 16_000;

function auth(apiKey: string) {
  const token = Buffer.from(`${apiKey}:`, "utf8").toString("base64");
  return { Authorization: `Basic ${token}` } as const;
}

export class CursorCloudTimeoutError extends Error {
  readonly code = "cursor_api_timeout";
  constructor(operation: string, timeoutMs: number) {
    super(`Cursor API timeout after ${timeoutMs}ms during ${operation}`);
    this.name = "CursorCloudTimeoutError";
  }
}

/** 429 after exhausting retries — surfaced separately so the UI can tell the user to back off. */
export class CursorCloudRateLimitError extends Error {
  readonly code = "cursor_api_rate_limited";
  readonly operation: string;
  readonly retryAfterMs?: number;
  constructor(operation: string, retryAfterMs?: number) {
    super(
      retryAfterMs != null
        ? `Cursor API rate limited during ${operation}; retry in ${Math.ceil(retryAfterMs / 1000)}s`
        : `Cursor API rate limited during ${operation}`,
    );
    this.name = "CursorCloudRateLimitError";
    this.operation = operation;
    this.retryAfterMs = retryAfterMs;
  }
}

/** Non-2xx from Cursor API. Carries status so the caller can distinguish 401/403 from other failures. */
export class CursorCloudHttpError extends Error {
  readonly status: number;
  readonly operation: string;
  constructor(status: number, operation: string, body: string) {
    super(body || `HTTP ${status} during ${operation}`);
    this.name = "CursorCloudHttpError";
    this.status = status;
    this.operation = operation;
  }
}

async function fetchWithTimeout(
  url: string | URL,
  init: RequestInit,
  operation: string,
  timeoutMs = DEFAULT_TIMEOUT_MS,
) {
  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } catch (e) {
    if (e instanceof DOMException && e.name === "AbortError") {
      throw new CursorCloudTimeoutError(operation, timeoutMs);
    }
    throw e;
  } finally {
    clearTimeout(timeoutId);
  }
}

/** Parse Retry-After (seconds or HTTP-date) into ms; undefined if absent/unparseable. */
function parseRetryAfterMs(r: Response): number | undefined {
  const h = r.headers.get("retry-after");
  if (!h) return undefined;
  const secs = Number(h);
  if (Number.isFinite(secs) && secs >= 0) return Math.floor(secs * 1000);
  const date = Date.parse(h);
  if (Number.isFinite(date)) return Math.max(0, date - Date.now());
  return undefined;
}

function sleep(ms: number): Promise<void> {
  return new Promise((res) => setTimeout(res, ms));
}

/**
 * Exponential backoff on 429 only (per https://cursor.com/docs/api#1-implement-exponential-backoff).
 * Server-provided Retry-After honored when present; other status codes returned unchanged.
 */
async function fetchWithRetry(
  url: string | URL,
  init: RequestInit,
  operation: string,
  timeoutMs = DEFAULT_TIMEOUT_MS,
): Promise<Response> {
  let lastRetryAfter: number | undefined;
  for (let attempt = 0; attempt <= BACKOFF_MAX_RETRIES; attempt++) {
    const r = await fetchWithTimeout(url, init, operation, timeoutMs);
    if (r.status !== 429) return r;
    const retryAfter = parseRetryAfterMs(r);
    lastRetryAfter = retryAfter;
    if (attempt === BACKOFF_MAX_RETRIES) {
      throw new CursorCloudRateLimitError(operation, retryAfter);
    }
    const backoff = Math.min(BACKOFF_CAP_MS, BACKOFF_BASE_MS * 2 ** attempt);
    const jitter = Math.floor(Math.random() * 250);
    // drain body so keep-alive sockets are reusable on the next attempt
    try {
      await r.text();
    } catch {
      // ignore
    }
    await sleep((retryAfter ?? backoff) + jitter);
  }
  throw new CursorCloudRateLimitError(operation, lastRetryAfter);
}

async function throwIfNotOk(r: Response, operation: string): Promise<void> {
  if (r.ok) return;
  if (r.status === 429) {
    throw new CursorCloudRateLimitError(operation, parseRetryAfterMs(r));
  }
  const body = (await r.text()) || r.statusText;
  throw new CursorCloudHttpError(r.status, operation, body);
}

export async function v0getMe(apiKey: string, timeoutMs = DEFAULT_TIMEOUT_MS) {
  const r = await fetchWithRetry(
    `${V0}/me`,
    { headers: { ...auth(apiKey) } },
    "v0getMe",
    timeoutMs,
  );
  await throwIfNotOk(r, "v0getMe");
  return (await r.json()) as unknown;
}

export async function v0listAgents(
  apiKey: string,
  limit?: number,
  cursor?: string,
  prUrl?: string,
) {
  const u = new URL(`${V0}/agents`);
  if (limit != null) u.searchParams.set("limit", String(limit));
  if (cursor) u.searchParams.set("cursor", cursor);
  if (prUrl) u.searchParams.set("prUrl", prUrl);
  const r = await fetchWithRetry(u, { headers: { ...auth(apiKey) } }, "v0listAgents");
  await throwIfNotOk(r, "v0listAgents");
  return (await r.json()) as { agents: unknown[]; nextCursor?: string | null };
}

export async function v0getAgent(apiKey: string, id: string) {
  const r = await fetchWithRetry(
    `${V0}/agents/${encodeURIComponent(id)}`,
    { headers: { ...auth(apiKey) } },
    "v0getAgent",
  );
  await throwIfNotOk(r, "v0getAgent");
  return (await r.json()) as unknown;
}

export async function v0getConversation(apiKey: string, id: string) {
  const r = await fetchWithRetry(
    `${V0}/agents/${encodeURIComponent(id)}/conversation`,
    {
      headers: { ...auth(apiKey) },
    },
    "v0getConversation",
  );
  await throwIfNotOk(r, "v0getConversation");
  return (await r.json()) as unknown;
}

export async function v0listArtifacts(apiKey: string, id: string) {
  const r = await fetchWithRetry(
    `${V0}/agents/${encodeURIComponent(id)}/artifacts`,
    {
      headers: { ...auth(apiKey) },
    },
    "v0listArtifacts",
  );
  await throwIfNotOk(r, "v0listArtifacts");
  return (await r.json()) as { artifacts: unknown[] };
}

export async function v0downloadArtifact(
  apiKey: string,
  id: string,
  absolutePath: string,
) {
  const u = new URL(`${V0}/agents/${encodeURIComponent(id)}/artifacts/download`);
  u.searchParams.set("path", absolutePath);
  const r = await fetchWithRetry(
    u,
    { headers: { ...auth(apiKey) } },
    "v0downloadArtifact",
  );
  await throwIfNotOk(r, "v0downloadArtifact");
  return (await r.json()) as { url: string; expiresAt?: string };
}

export async function v0stopAgent(apiKey: string, id: string) {
  const r = await fetchWithRetry(
    `${V0}/agents/${encodeURIComponent(id)}/stop`,
    {
      method: "POST",
      headers: { ...auth(apiKey) },
    },
    "v0stopAgent",
  );
  await throwIfNotOk(r, "v0stopAgent");
  return (await r.json()) as { id: string };
}

export async function v0followUpAgent(apiKey: string, id: string, prompt: string) {
  const r = await fetchWithRetry(
    `${V0}/agents/${encodeURIComponent(id)}/followup`,
    {
      method: "POST",
      headers: {
        ...auth(apiKey),
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ prompt: { text: prompt } }),
    },
    "v0followUpAgent",
  );
  await throwIfNotOk(r, "v0followUpAgent");
  return (await r.json()) as { id: string };
}

export async function v0deleteAgent(apiKey: string, id: string) {
  const r = await fetchWithRetry(
    `${V0}/agents/${encodeURIComponent(id)}`,
    {
      method: "DELETE",
      headers: { ...auth(apiKey) },
    },
    "v0deleteAgent",
  );
  await throwIfNotOk(r, "v0deleteAgent");
  return (await r.json()) as { id: string };
}

export async function v0listModels(apiKey: string) {
  const r = await fetchWithRetry(
    `${V0}/models`,
    { headers: { ...auth(apiKey) } },
    "v0listModels",
  );
  await throwIfNotOk(r, "v0listModels");
  return (await r.json()) as { models: string[] };
}

/**
 * /v0/repositories: rate-limited to 1/user/minute and 30/user/hour; can take tens of seconds.
 * Callers must also gate on the client side — backoff retries alone won't satisfy 1/min.
 */
export async function v0listRepositories(apiKey: string) {
  const r = await fetchWithRetry(
    `${V0}/repositories`,
    { headers: { ...auth(apiKey) } },
    "v0listRepositories",
    REPOSITORIES_TIMEOUT_MS,
  );
  await throwIfNotOk(r, "v0listRepositories");
  return (await r.json()) as { repositories: Array<{ owner: string; name: string; repository: string }> };
}

function repoFromSource(s: { repository?: string } | undefined): string {
  if (!s) return "—";
  return typeof s.repository === "string" ? s.repository : "—";
}

export function normalizeAgentsForClient(j: { agents: unknown[]; nextCursor?: string | null }): {
  type: "agents";
  items: { id: string; name: string; status: string; repository: string }[];
  nextCursor: string | null;
} {
  const items: { id: string; name: string; status: string; repository: string }[] = [];
  for (const a of j.agents) {
    if (typeof a !== "object" || a === null) continue;
    const o = a as Record<string, unknown>;
    const source = o.source as { repository?: string } | undefined;
    const id = typeof o.id === "string" ? o.id : "";
    if (!id) continue;
    items.push({
      id,
      name: typeof o.name === "string" ? o.name : id,
      status: typeof o.status === "string" ? o.status : "—",
      repository: repoFromSource(source),
    });
  }
  return { type: "agents", items, nextCursor: j.nextCursor ?? null };
}
