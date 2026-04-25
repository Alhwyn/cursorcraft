import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import {
  CursorCloudTimeoutError,
  v0followUpAgent,
  normalizeAgentsForClient,
  v0deleteAgent,
  v0downloadArtifact,
  v0getAgent,
  v0getConversation,
  v0getMe,
  v0listAgents,
  v0listArtifacts,
  v0listModels,
  v0listRepositories,
  v0stopAgent,
} from "../src/cursorCloudApi.js";

type Call = { url: string; method: string; headers: Record<string, string> };

type Responder = (req: Request) => Response | Promise<Response>;

const originalFetch = globalThis.fetch;
let calls: Call[] = [];
let responder: Responder = () => new Response("{}", { status: 200 });

function jsonRes(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

function textRes(text: string, status = 200, statusText = ""): Response {
  return new Response(text, { status, statusText });
}

function headerMap(h: Headers): Record<string, string> {
  const o: Record<string, string> = {};
  h.forEach((v, k) => {
    o[k.toLowerCase()] = v;
  });
  return o;
}

beforeEach(() => {
  calls = [];
  responder = () => new Response("{}", { status: 200 });
  globalThis.fetch = (async (
    input: Request | string | URL,
    init?: RequestInit,
  ) => {
    const req =
      input instanceof Request ? input : new Request(String(input), init);
    calls.push({
      url: req.url,
      method: req.method,
      headers: headerMap(req.headers),
    });
    return responder(req);
  }) as typeof fetch;
});

afterEach(() => {
  globalThis.fetch = originalFetch;
});

const KEY = "test-key-abc";
const EXPECTED_AUTH = `Basic ${Buffer.from(`${KEY}:`, "utf8").toString("base64")}`;

describe("v0getMe", () => {
  test("returns JSON body and sends Basic auth", async () => {
    responder = () => jsonRes({ email: "u@example.com" });
    const out = await v0getMe(KEY);
    expect(out).toEqual({ email: "u@example.com" });
    expect(calls).toHaveLength(1);
    expect(calls[0]!.url).toBe("https://api.cursor.com/v0/me");
    expect(calls[0]!.method).toBe("GET");
    expect(calls[0]!.headers.authorization).toBe(EXPECTED_AUTH);
  });

  test("propagates error body on !ok", async () => {
    responder = () => textRes("bad token", 401);
    await expect(v0getMe(KEY)).rejects.toThrow("bad token");
  });

  test("falls back to statusText when error body is empty", async () => {
    responder = () => textRes("", 500, "Internal Error");
    await expect(v0getMe(KEY)).rejects.toThrow("Internal Error");
  });

  test("throws CursorCloudTimeoutError on abort", async () => {
    responder = () => {
      throw new DOMException("The operation was aborted.", "AbortError");
    };
    await expect(v0getMe(KEY, 25)).rejects.toBeInstanceOf(CursorCloudTimeoutError);
    await expect(v0getMe(KEY, 25)).rejects.toThrow(
      "Cursor API timeout after 25ms during v0getMe",
    );
  });
});

describe("v0listAgents", () => {
  test("no query params when none provided", async () => {
    responder = () => jsonRes({ agents: [] });
    await v0listAgents(KEY);
    expect(calls[0]!.url).toBe("https://api.cursor.com/v0/agents");
  });

  test("includes only provided params (no undefined leaks)", async () => {
    responder = () => jsonRes({ agents: [] });
    await v0listAgents(KEY, 25, "cur-1", "https://github.com/x/y/pull/1");
    const u = new URL(calls[0]!.url);
    expect(u.pathname).toBe("/v0/agents");
    expect(u.searchParams.get("limit")).toBe("25");
    expect(u.searchParams.get("cursor")).toBe("cur-1");
    expect(u.searchParams.get("prUrl")).toBe("https://github.com/x/y/pull/1");
  });

  test("omits limit when undefined but keeps cursor", async () => {
    responder = () => jsonRes({ agents: [] });
    await v0listAgents(KEY, undefined, "cur-2");
    const u = new URL(calls[0]!.url);
    expect(u.searchParams.has("limit")).toBe(false);
    expect(u.searchParams.get("cursor")).toBe("cur-2");
  });

  test("returns the parsed body", async () => {
    responder = () => jsonRes({ agents: [{ id: "a1" }], nextCursor: "c2" });
    const out = await v0listAgents(KEY);
    expect(out).toEqual({ agents: [{ id: "a1" }], nextCursor: "c2" });
  });
});

describe("per-id GETs encode the id", () => {
  const weird = "with space/slash?q=1";
  const enc = encodeURIComponent(weird);

  test("v0getAgent", async () => {
    responder = () => jsonRes({ id: weird });
    await v0getAgent(KEY, weird);
    expect(calls[0]!.url).toBe(`https://api.cursor.com/v0/agents/${enc}`);
    expect(calls[0]!.method).toBe("GET");
  });

  test("v0getConversation", async () => {
    responder = () => jsonRes({});
    await v0getConversation(KEY, weird);
    expect(calls[0]!.url).toBe(
      `https://api.cursor.com/v0/agents/${enc}/conversation`,
    );
  });

  test("v0listArtifacts", async () => {
    responder = () => jsonRes({ artifacts: [] });
    await v0listArtifacts(KEY, weird);
    expect(calls[0]!.url).toBe(
      `https://api.cursor.com/v0/agents/${enc}/artifacts`,
    );
  });
});

describe("v0downloadArtifact", () => {
  test("passes absolutePath as ?path= and returns body", async () => {
    responder = () => jsonRes({ url: "https://signed/download" });
    const out = await v0downloadArtifact(KEY, "abc", "/tmp/out.txt");
    const u = new URL(calls[0]!.url);
    expect(u.pathname).toBe("/v0/agents/abc/artifacts/download");
    expect(u.searchParams.get("path")).toBe("/tmp/out.txt");
    expect(out).toEqual({ url: "https://signed/download" });
  });
});

describe("lifecycle", () => {
  test("v0followUpAgent uses POST with prompt body", async () => {
    responder = async (req) => {
      expect(await req.json()).toEqual({
        prompt: { text: "Also update the docs" },
      });
      return jsonRes({ id: "abc" });
    };
    const r = await v0followUpAgent(KEY, "abc", "Also update the docs");
    expect(calls[0]!.method).toBe("POST");
    expect(calls[0]!.url).toBe("https://api.cursor.com/v0/agents/abc/followup");
    expect(r).toEqual({ id: "abc" });
  });

  test("v0stopAgent uses POST", async () => {
    responder = () => jsonRes({ id: "abc" });
    const r = await v0stopAgent(KEY, "abc");
    expect(calls[0]!.method).toBe("POST");
    expect(calls[0]!.url).toBe("https://api.cursor.com/v0/agents/abc/stop");
    expect(r).toEqual({ id: "abc" });
  });

  test("v0deleteAgent uses DELETE", async () => {
    responder = () => jsonRes({ id: "abc" });
    const r = await v0deleteAgent(KEY, "abc");
    expect(calls[0]!.method).toBe("DELETE");
    expect(calls[0]!.url).toBe("https://api.cursor.com/v0/agents/abc");
    expect(r).toEqual({ id: "abc" });
  });

  test("lifecycle error propagation", async () => {
    responder = () => textRes("not found", 404);
    await expect(v0stopAgent(KEY, "abc")).rejects.toThrow("not found");
    responder = () => textRes("nope", 403);
    await expect(v0deleteAgent(KEY, "abc")).rejects.toThrow("nope");
  });
});

describe("listings", () => {
  test("v0listModels returns { models }", async () => {
    responder = () => jsonRes({ models: ["composer-2", "gpt-5.2"] });
    const out = await v0listModels(KEY);
    expect(calls[0]!.url).toBe("https://api.cursor.com/v0/models");
    expect(out).toEqual({ models: ["composer-2", "gpt-5.2"] });
  });

  test("v0listRepositories passes through shape", async () => {
    responder = () =>
      jsonRes({
        repositories: [{ owner: "o", name: "n", repository: "o/n" }],
      });
    const out = await v0listRepositories(KEY);
    expect(calls[0]!.url).toBe("https://api.cursor.com/v0/repositories");
    expect(out.repositories[0]).toEqual({
      owner: "o",
      name: "n",
      repository: "o/n",
    });
  });
});

describe("normalizeAgentsForClient", () => {
  test("happy path: maps agents and passes nextCursor", () => {
    const out = normalizeAgentsForClient({
      agents: [
        {
          id: "a1",
          name: "demo",
          status: "RUNNING",
          source: { repository: "https://github.com/x/y" },
        },
      ],
      nextCursor: "c2",
    });
    expect(out.type).toBe("agents");
    expect(out.items).toEqual([
      {
        id: "a1",
        name: "demo",
        status: "RUNNING",
        repository: "https://github.com/x/y",
      },
    ]);
    expect(out.nextCursor).toBe("c2");
  });

  test("nextCursor null when missing", () => {
    const out = normalizeAgentsForClient({ agents: [] });
    expect(out.nextCursor).toBeNull();
  });

  test("skips non-objects and entries without id", () => {
    const out = normalizeAgentsForClient({
      agents: [
        null,
        "string",
        42,
        { name: "no-id" },
        { id: "", name: "empty-id" },
        { id: "keep" },
      ] as unknown[],
    });
    expect(out.items).toHaveLength(1);
    expect(out.items[0]!.id).toBe("keep");
  });

  test("defaults name to id and status to em-dash when missing", () => {
    const out = normalizeAgentsForClient({ agents: [{ id: "a1" }] });
    expect(out.items[0]).toEqual({
      id: "a1",
      name: "a1",
      status: "\u2014",
      repository: "\u2014",
    });
  });

  test("repository falls back to em-dash when source is missing or malformed", () => {
    const out = normalizeAgentsForClient({
      agents: [
        { id: "a1" },
        { id: "a2", source: {} },
        { id: "a3", source: { repository: 42 } },
        { id: "a4", source: { repository: "good" } },
      ] as unknown[],
    });
    expect(out.items.map((i) => i.repository)).toEqual([
      "\u2014",
      "\u2014",
      "\u2014",
      "good",
    ]);
  });
});
