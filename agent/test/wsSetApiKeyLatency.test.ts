/**
 * End-to-end check for the same WebSocket path Java {@code AgentSocket} uses:
 * {@code ws://host:port} + {@code {"type":"setApiKey","key":"..."}}.
 *
 * The server validates the key against Cursor's /v0/me before returning keyOk, so a
 * blatantly invalid key must surface an error (never keyOk). We also bound the round
 * trip so a regression that stalls the handler is still caught. This is a live network
 * test: it tolerates offline CI by accepting network/timeout error codes too.
 */
import { afterAll, beforeAll, expect, test } from "bun:test";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const agentDir = fileURLToPath(new URL("..", import.meta.url));
const serverEntry = join(agentDir, "src/server.ts");
const port = 22_000 + (Math.floor(Math.random() * 5_000) % 5_000);

type Wire = { type: string; code?: string; message?: string };

let proc: ReturnType<typeof Bun.spawn> | null = null;

function parseMessage(data: string | Buffer): Wire {
  return JSON.parse(String(data)) as Wire;
}

async function waitForMessage(
  ws: WebSocket,
  pred: (m: Wire) => boolean,
  timeoutMs: number,
): Promise<Wire> {
  return new Promise((resolve, reject) => {
    const t = setTimeout(() => {
      ws.removeEventListener("message", onMsg);
      reject(new Error(`timeout waiting for message (${timeoutMs}ms)`));
    }, timeoutMs);
    const onMsg = (ev: MessageEvent) => {
      const m = parseMessage(ev.data as string);
      if (pred(m)) {
        clearTimeout(t);
        ws.removeEventListener("message", onMsg);
        resolve(m);
      }
    };
    ws.addEventListener("message", onMsg);
  });
}

beforeAll(async () => {
  proc = Bun.spawn(["bun", serverEntry], {
    env: { ...process.env, CURSORCRAFT_AGENT_PORT: String(port) },
    cwd: agentDir,
    stdout: "pipe",
    stderr: "pipe",
  });
  for (let i = 0; i < 50; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${port}/health`, { signal: AbortSignal.timeout(200) });
      if (r.ok) return;
    } catch {
      // not up yet
    }
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error("sidecar did not become ready");
}, 10_000);

afterAll(async () => {
  if (proc) {
    try {
      proc.kill("SIGTERM");
      await proc.exited;
    } catch {
      // ignore
    }
    proc = null;
  }
});

test("Minecraft path: setApiKey with invalid key returns error (never keyOk)", async () => {
  const ws = new WebSocket(`ws://127.0.0.1:${port}`);
  await new Promise<void>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error("WebSocket open timeout")), 5_000);
    ws.onopen = () => {
      clearTimeout(t);
      resolve();
    };
    ws.onerror = () => {
      clearTimeout(t);
      reject(new Error("WebSocket failed to connect"));
    };
  });

  await waitForMessage(ws, (m) => m.type === "ready", 3_000);

  const t0 = performance.now();
  ws.send(JSON.stringify({ type: "setApiKey", key: "crsr_smoke_key_invalid" }));

  const reply = await waitForMessage(
    ws,
    (m) => m.type === "keyOk" || m.type === "error",
    20_000,
  );
  const ms = performance.now() - t0;

  expect(reply.type).toBe("error");
  // 401/403 -> invalid_key (happy path in a network-connected environment).
  // Offline / DNS failure -> cursor_api_network_error. Slow network -> cursor_api_timeout.
  // Any of these is a correct server response to a bogus key and must not be keyOk.
  expect([
    "invalid_key",
    "cursor_api_network_error",
    "cursor_api_timeout",
    "rate_limited",
  ]).toContain(reply.code);
  expect(ms).toBeLessThan(20_000);

  ws.close();
});
