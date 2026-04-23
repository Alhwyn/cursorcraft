/**
 * Cursorcraft bridge: WebSocket to Bun; local SDK + Cloud v1 (send/stream) + v0 (list/lifecycle).
 */
import type { SDKAgent, SDKMessage } from "@cursor/february";
import type { Run } from "@cursor/february";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { resolveApiKey, saveKeyToFile, setKeyInMemory } from "./apiKeyStore.js";
import {
  CursorCloudTimeoutError,
  normalizeAgentsForClient,
  v0deleteAgent,
  v0downloadArtifact,
  v0getAgent,
  v0getConversation,
  v0listAgents,
  v0listArtifacts,
  v0listModels,
  v0listRepositories,
  v0getMe,
  v0stopAgent,
} from "./cursorCloudApi.js";

const __dirname = fileURLToPath(new URL(".", import.meta.url));

const PORT = Number(process.env.CURSORCRAFT_AGENT_PORT ?? "8787");
/** v1: launch body with repos[], run + SSE stream (not in v0 OpenAPI for stream). */
const API_V1 = "https://api.cursor.com/v1";
const PACK_ROOT = process.env.CURSORCRAFT_PACK_ROOT?.trim()
  ? process.env.CURSORCRAFT_PACK_ROOT
  : join(__dirname, "..", "..", "pack");

type WireMsg =
  | { type: "ready"; version: string; apiKeyConfigured?: boolean }
  | { type: "keyOk" }
  | { type: "me"; data: unknown }
  | ReturnType<typeof normalizeAgentsForClient>
  | { type: "agentProfile"; data: unknown }
  | { type: "conversation"; data: unknown }
  | { type: "artifacts"; data: unknown }
  | { type: "artifactUrl"; data: unknown }
  | { type: "models"; models: string[] }
  | { type: "repositories"; data: unknown }
  | { type: "v0stopOk"; id: string }
  | { type: "v0deleteOk"; id: string }
  | { type: "meta"; agentId: string; runId: string }
  | { type: "error"; message: string; code?: string }
  | { type: "text"; delta: string; runId?: string }
  | { type: "thinking"; delta: string; runId?: string }
  | {
      type: "tool";
      name: string;
      status: string;
      argsSummary?: string;
      runId?: string;
    }
  | { type: "status"; status: string; runId?: string }
  | {
      type: "done";
      status: string;
      runId?: string;
      durationMs?: number;
      usage?: { inputTokens?: number; outputTokens?: number };
    };

type ClientMsg =
  | { type: "ping" }
  | { type: "setApiKey"; key: string }
  | { type: "me" }
  | { type: "listAgents"; limit?: number; cursor?: string; prUrl?: string }
  | { type: "getAgent"; id: string }
  | { type: "getConversation"; id: string }
  | { type: "getArtifacts"; id: string }
  | { type: "getArtifactUrl"; id: string; path: string }
  | { type: "listModels" }
  | { type: "listRepositories" }
  | { type: "stopV0"; id: string }
  | { type: "deleteV0"; id: string }
  | {
      type: "send";
      uuid: string;
      prompt: string;
      mode?: "local" | "cloud";
      model?: string;
      repos?: Array<{ url: string; startingRef?: string; prUrl?: string }>;
      autoCreatePR?: boolean;
      /** use this as existing cloud agent (v1 follow-up path) */
      targetAgentId?: string;
    }
  | { type: "cancel"; uuid: string; agentId: string; runId: string; mode?: "local" | "cloud" };

const localAgents = new Map<string, SDKAgent>();
const activeLocalRunByPlayer = new Map<string, Run>();
const cloudAgentByPlayer = new Map<string, string>();
let februaryModulePromise: Promise<typeof import("@cursor/february")> | null = null;

function getFebruaryModule(): Promise<typeof import("@cursor/february")> {
  if (!februaryModulePromise) {
    februaryModulePromise = import("@cursor/february");
  }
  return februaryModulePromise;
}

function basicAuthHeader(apiKey: string): string {
  const token = Buffer.from(`${apiKey}:`, "utf8").toString("base64");
  return `Basic ${token}`;
}

function send(ws: Bun.ServerWebSocket<{ uuid?: string }>, msg: WireMsg) {
  ws.send(JSON.stringify(msg));
}

function toErrorMessage(e: unknown, fallback: string): string {
  return e instanceof Error ? e.message : fallback;
}

function isLikelyNetworkError(e: unknown): boolean {
  return e instanceof TypeError;
}

function summarizeArgs(args: unknown): string | undefined {
  if (args === undefined) return undefined;
  try {
    const s = JSON.stringify(args);
    return s.length > 200 ? `${s.slice(0, 200)}…` : s;
  } catch {
    return String(args);
  }
}

function sdkMessageToWire(ev: SDKMessage, assistantPrevByRun: Map<string, string>): WireMsg | null {
  switch (ev.type) {
    case "assistant": {
      const text = ev.message.content
        .filter((b): b is { type: "text"; text: string } => b.type === "text")
        .map((b) => b.text)
        .join("");
      const prev = assistantPrevByRun.get(ev.run_id) ?? "";
      const delta = text.startsWith(prev) ? text.slice(prev.length) : text;
      assistantPrevByRun.set(ev.run_id, text);
      if (!delta) return null;
      return { type: "text", delta, runId: ev.run_id };
    }
    case "thinking":
      return { type: "thinking", delta: ev.text, runId: ev.run_id };
    case "tool_call":
      return {
        type: "tool",
        name: ev.name,
        status: ev.status,
        argsSummary: summarizeArgs(ev.args),
        runId: ev.run_id,
      };
    case "status":
      return { type: "status", status: ev.status, runId: ev.run_id };
    default:
      return null;
  }
}

async function handleLocalSend(
  ws: Bun.ServerWebSocket<{ uuid?: string }>,
  apiKey: string,
  uuid: string,
  prompt: string,
  modelId: string,
) {
  let Agent: (typeof import("@cursor/february"))["Agent"];
  try {
    ({ Agent } = await getFebruaryModule());
  } catch (e) {
    send(ws, {
      type: "error",
      code: "local_sdk_unavailable",
      message: `Local mode is unavailable in this sidecar runtime: ${toErrorMessage(e, "could not load @cursor/february")}`,
    });
    return;
  }
  const cwd = process.env.CURSORCRAFT_LOCAL_CWD ?? join(__dirname, "..", "..");
  let agent = localAgents.get(uuid);
  if (!agent) {
    agent = Agent.create({
      apiKey,
      model: { id: modelId },
      local: { cwd },
    });
    localAgents.set(uuid, agent);
  }
  const assistantPrevByRun = new Map<string, string>();
  const run = await agent.send(prompt);
  activeLocalRunByPlayer.set(uuid, run);
  try {
    for await (const ev of run.stream()) {
      const out = sdkMessageToWire(ev, assistantPrevByRun);
      if (out) send(ws, out);
    }
    const r = await run.wait();
    send(ws, {
      type: "done",
      status: r.status,
      runId: run.id,
      durationMs: r.durationMs,
      usage: undefined,
    });
  } finally {
    activeLocalRunByPlayer.delete(uuid);
  }
}

async function streamCloudRun(
  ws: Bun.ServerWebSocket<{ uuid?: string }>,
  apiKey: string,
  agentId: string,
  runId: string,
  assistantPrevByRun: Map<string, string>,
) {
  const headers: Record<string, string> = {
    Accept: "text/event-stream",
    Authorization: basicAuthHeader(apiKey),
  };

  const res = await fetch(
    `${API_V1}/agents/${encodeURIComponent(agentId)}/runs/${encodeURIComponent(runId)}/stream`,
    { headers },
  );
  if (!res.ok || !res.body) {
    const t = await res.text();
    send(ws, { type: "error", message: t || res.statusText, code: String(res.status) });
    return;
  }

  const reader = res.body.getReader();
  const dec = new TextDecoder();
  let buf = "";
  let eventName = "";
  let dataLines: string[] = [];

  const flush = () => {
    if (!dataLines.length) return;
    const rawJson = dataLines.join("\n");
    dataLines = [];
    let payload: Record<string, unknown>;
    try {
      payload = JSON.parse(rawJson) as Record<string, unknown>;
    } catch {
      eventName = "";
      return;
    }
    const rid = (payload.runId as string) ?? runId;
    switch (eventName) {
      case "assistant": {
        const text = String(payload.text ?? "");
        const prev = assistantPrevByRun.get(rid) ?? "";
        const delta = text.startsWith(prev) ? text.slice(prev.length) : text;
        assistantPrevByRun.set(rid, text);
        if (delta) send(ws, { type: "text", delta, runId: rid });
        break;
      }
      case "thinking":
        send(ws, { type: "thinking", delta: String(payload.text ?? ""), runId: rid });
        break;
      case "tool_call":
        send(ws, {
          type: "tool",
          name: String(payload.name ?? "tool"),
          status: String(payload.status ?? ""),
          argsSummary: summarizeArgs(payload.args),
          runId: rid,
        });
        break;
      case "status":
        send(ws, { type: "status", status: String(payload.status ?? ""), runId: rid });
        break;
      case "result":
        send(ws, {
          type: "done",
          status: String(payload.status ?? "FINISHED"),
          runId: rid,
        });
        break;
      case "error":
        send(ws, {
          type: "error",
          message: String(payload.message ?? "stream error"),
        });
        break;
      default:
        break;
    }
    eventName = "";
  };

  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    buf += dec.decode(value, { stream: true });
    const lines = buf.split("\n");
    buf = lines.pop() ?? "";
    for (const line of lines) {
      if (line.startsWith("event:")) {
        flush();
        eventName = line.slice(6).trim();
      } else if (line.startsWith("data:")) {
        dataLines.push(line.slice(5).trim());
      } else if (line === "") {
        flush();
      }
    }
  }
  flush();
}

function parseReposFromEnv(): Array<{ url: string; startingRef?: string }> | undefined {
  const raw = process.env.CURSOR_CLOUD_REPOS?.trim();
  if (!raw) return undefined;
  return raw.split(",").map((u) => ({ url: u.trim() }));
}

async function handleCloudSend(
  ws: Bun.ServerWebSocket<{ uuid?: string }>,
  apiKey: string,
  uuid: string,
  prompt: string,
  modelId: string | undefined,
  repos: Array<{ url: string; startingRef?: string; prUrl?: string }> | undefined,
  autoCreatePR: boolean | undefined,
  existingAgentId: string | undefined,
) {
  const assistantPrevByRun = new Map<string, string>();
  const headers = {
    "Content-Type": "application/json",
    Authorization: basicAuthHeader(apiKey),
  };

  let agentId = existingAgentId;
  let runId: string;
  const effectiveRepos = repos?.length ? repos : parseReposFromEnv();

  if (!agentId) {
    if (!effectiveRepos?.length) {
      send(ws, {
        type: "error",
        message: "cloud mode requires repos on first send or CURSOR_CLOUD_REPOS",
        code: "no_repos",
      });
      return;
    }
    const body: Record<string, unknown> = {
      prompt: { text: prompt },
      ...(modelId && modelId !== "auto" ? { model: { id: modelId } } : {}),
      repos: effectiveRepos,
      autoCreatePR: autoCreatePR ?? false,
    };
    const res = await fetch(`${API_V1}/agents`, {
      method: "POST",
      headers,
      body: JSON.stringify(body),
    });
    if (!res.ok) {
      send(ws, { type: "error", message: await res.text(), code: String(res.status) });
      return;
    }
    const data = (await res.json()) as {
      agent: { id: string };
      run: { id: string };
    };
    agentId = data.agent.id;
    runId = data.run.id;
    cloudAgentByPlayer.set(uuid, agentId);
    send(ws, { type: "meta", agentId, runId });
  } else {
    const res = await fetch(`${API_V1}/agents/${encodeURIComponent(agentId)}/runs`, {
      method: "POST",
      headers,
      body: JSON.stringify({ prompt: { text: prompt } }),
    });
    if (!res.ok) {
      send(ws, { type: "error", message: await res.text(), code: String(res.status) });
      return;
    }
    const data = (await res.json()) as { run: { id: string } };
    runId = data.run.id;
    send(ws, { type: "meta", agentId, runId });
  }

  await streamCloudRun(ws, apiKey, agentId!, runId, assistantPrevByRun);
}

async function handleCancel(
  ws: Bun.ServerWebSocket<{ uuid?: string }>,
  apiKey: string,
  msg: Extract<ClientMsg, { type: "cancel" }>,
) {
  const mode = msg.mode ?? "local";
  if (mode === "cloud") {
    const res = await fetch(
      `${API_V1}/agents/${encodeURIComponent(msg.agentId)}/runs/${encodeURIComponent(msg.runId)}/cancel`,
      {
        method: "POST",
        headers: { Authorization: basicAuthHeader(apiKey) },
      },
    );
    if (!res.ok) send(ws, { type: "error", message: await res.text(), code: String(res.status) });
    return;
  }
  const run = activeLocalRunByPlayer.get(msg.uuid);
  if (run?.supports("cancel")) {
    await run.cancel();
    return;
  }
  send(ws, { type: "error", message: "no active local run to cancel" });
}

function isRecord(x: unknown): x is Record<string, unknown> {
  return typeof x === "object" && x !== null;
}

Bun.serve<{ uuid?: string }>({
  port: PORT,
  async fetch(req, srv) {
    const url = new URL(req.url);
    if (url.pathname === "/health") {
      const k = await resolveApiKey();
      return Response.json({ ok: true, cursorApiKeyConfigured: k != null });
    }

    if (url.pathname === "/resourcepack.zip" || url.pathname === "/pack.zip") {
      const zipPath = join(PACK_ROOT, "..", "dist", "resourcepack.zip");
      const f = Bun.file(zipPath);
      if (await f.exists()) {
        return new Response(f, {
          headers: {
            "Content-Type": "application/zip",
            "Content-Disposition": 'attachment; filename="cursorcraft.zip"',
          },
        });
      }
      return new Response("Pack not built. Run: bun run build:pack", { status: 404 });
    }

    if (url.pathname.startsWith("/pack/")) {
      const rel = url.pathname.slice("/pack/".length).replace(/\.\./g, "");
      const filePath = join(PACK_ROOT, rel);
      const file = Bun.file(filePath);
      if (await file.exists()) return new Response(file);
      return new Response("Not found", { status: 404 });
    }

    if (req.headers.get("upgrade") === "websocket") {
      const upgraded = srv.upgrade(req, { data: {} });
      if (upgraded) return undefined;
    }

    return new Response("cursorcraft agent — WebSocket upgrade on same port", { status: 200 });
  },
  websocket: {
    open(ws) {
      void (async () => {
        const ok = (await resolveApiKey()) != null;
        send(ws, { type: "ready", version: "2", apiKeyConfigured: ok });
      })();
    },
    async message(ws, raw) {
      let msg: ClientMsg;
      try {
        msg = JSON.parse(String(raw)) as ClientMsg;
      } catch {
        send(ws, { type: "error", message: "invalid JSON" });
        return;
      }
      if (!isRecord(msg) || typeof msg.type !== "string") {
        send(ws, { type: "error", message: "invalid message" });
        return;
      }

      if (msg.type === "ping") {
        const ok = (await resolveApiKey()) != null;
        send(ws, { type: "ready", version: "2", apiKeyConfigured: ok });
        return;
      }

      if (msg.type === "setApiKey") {
        const key = typeof (msg as { key?: string }).key === "string" ? (msg as { key: string }).key.trim() : "";
        if (!key) {
          send(ws, { type: "error", code: "bad_key", message: "empty key" });
          return;
        }
        const validationStartMs = Date.now();
        console.log("cursorcraft: validating API key with Cursor /v0/me");
        try {
          await v0getMe(key);
        } catch (e) {
          const elapsedMs = Date.now() - validationStartMs;
          if (e instanceof CursorCloudTimeoutError) {
            console.warn(`cursorcraft: API key validation timed out after ${elapsedMs}ms`);
            send(ws, {
              type: "error",
              code: "cursor_api_timeout",
              message: "Timed out validating key with Cursor. Check network/proxy and try again.",
            });
            return;
          }
          if (isLikelyNetworkError(e)) {
            console.warn(`cursorcraft: API key validation network error after ${elapsedMs}ms: ${toErrorMessage(e, "network error")}`);
            send(ws, {
              type: "error",
              code: "cursor_api_network_error",
              message: "Could not reach Cursor API. Check internet/proxy and sidecar logs.",
            });
            return;
          }
          console.warn(
            `cursorcraft: API key validation rejected after ${elapsedMs}ms: ${toErrorMessage(e, "invalid key")}`,
          );
          send(ws, {
            type: "error",
            code: "invalid_key",
            message: toErrorMessage(e, "Invalid Cursor API key"),
          });
          return;
        }
        console.log(`cursorcraft: API key validated in ${Date.now() - validationStartMs}ms`);
        setKeyInMemory(key);
        try {
          await saveKeyToFile(key);
        } catch (e) {
          console.warn(`cursorcraft: validated key could not be saved to file: ${toErrorMessage(e, "save failed")}`);
          send(ws, { type: "error", message: toErrorMessage(e, "could not save key file") });
          return;
        }
        send(ws, { type: "keyOk" });
        return;
      }

      const apiKey = await resolveApiKey();
      if (!apiKey) {
        send(ws, {
          type: "error",
          code: "missing_api_key",
          message:
            "No API key: paste in-game (Connect) or set CURSOR_API_KEY in .env, or add ~/.config/cursorcraft/apikey",
        });
        return;
      }

      try {
        switch (msg.type) {
          case "me": {
            const me = await v0getMe(apiKey);
            send(ws, { type: "me", data: me });
            return;
          }
          case "listAgents": {
            const m = msg as { limit?: number; cursor?: string; prUrl?: string };
            const j = await v0listAgents(apiKey, m.limit, m.cursor, m.prUrl);
            send(ws, normalizeAgentsForClient(j));
            return;
          }
          case "getAgent": {
            const m = msg as { id: string };
            if (!m.id) {
              send(ws, { type: "error", message: "getAgent: missing id" });
              return;
            }
            const data = await v0getAgent(apiKey, m.id);
            send(ws, { type: "agentProfile", data });
            return;
          }
          case "getConversation": {
            const m = msg as { id: string };
            if (!m.id) {
              send(ws, { type: "error", message: "getConversation: missing id" });
              return;
            }
            const data = await v0getConversation(apiKey, m.id);
            send(ws, { type: "conversation", data });
            return;
          }
          case "getArtifacts": {
            const m = msg as { id: string };
            if (!m.id) {
              send(ws, { type: "error", message: "getArtifacts: missing id" });
              return;
            }
            const data = await v0listArtifacts(apiKey, m.id);
            send(ws, { type: "artifacts", data });
            return;
          }
          case "getArtifactUrl": {
            const m = msg as { id: string; path: string };
            if (!m.id || !m.path) {
              send(ws, { type: "error", message: "getArtifactUrl: missing id or path" });
              return;
            }
            const data = await v0downloadArtifact(apiKey, m.id, m.path);
            send(ws, { type: "artifactUrl", data });
            return;
          }
          case "listModels": {
            const { models } = await v0listModels(apiKey);
            send(ws, { type: "models", models });
            return;
          }
          case "listRepositories": {
            const data = await v0listRepositories(apiKey);
            send(ws, { type: "repositories", data });
            return;
          }
          case "stopV0": {
            const m = msg as { id: string };
            if (!m.id) {
              send(ws, { type: "error", message: "stopV0: missing id" });
              return;
            }
            const r = await v0stopAgent(apiKey, m.id);
            send(ws, { type: "v0stopOk", id: r.id });
            return;
          }
          case "deleteV0": {
            const m = msg as { id: string };
            if (!m.id) {
              send(ws, { type: "error", message: "deleteV0: missing id" });
              return;
            }
            const r = await v0deleteAgent(apiKey, m.id);
            send(ws, { type: "v0deleteOk", id: r.id });
            return;
          }
          case "cancel": {
            await handleCancel(ws, apiKey, msg as Extract<ClientMsg, { type: "cancel" }>);
            return;
          }
          case "send": {
            const s = msg as {
              type: "send";
              uuid: string;
              prompt: string;
              mode?: "local" | "cloud";
              model?: string;
              repos?: Array<{ url: string; startingRef?: string; prUrl?: string }>;
              autoCreatePR?: boolean;
              targetAgentId?: string;
            };
            const mode = s.mode ?? "local";
            const model = s.model ?? "composer-2";
            const fromMap = cloudAgentByPlayer.get(s.uuid);
            const existing = s.targetAgentId || fromMap;
            if (mode === "cloud") {
              await handleCloudSend(
                ws,
                apiKey,
                s.uuid,
                s.prompt,
                model,
                s.repos,
                s.autoCreatePR,
                existing,
              );
            } else {
              await handleLocalSend(ws, apiKey, s.uuid, s.prompt, model);
            }
            return;
          }
          default: {
            const t = (msg as Record<string, unknown>)["type"];
            send(ws, {
              type: "error",
              message: "unknown message type: " + String(t ?? "?"),
            });
            return;
          }
        }
      } catch (e) {
        send(ws, {
          type: "error",
          message: e instanceof Error ? e.message : String(e),
        });
      }
    },
  },
});

void (async () => {
  const k = await resolveApiKey();
  console.log(`cursorcraft agent listening on ws://127.0.0.1:${PORT}`);
  if (k) {
    console.log("cursorcraft: API key is configured (env, file, or in-memory).");
  } else {
    console.warn(
      "cursorcraft: no API key — paste in-game (Connect) or set CURSOR_API_KEY / ~/.config/cursorcraft/apikey",
    );
  }
})();
