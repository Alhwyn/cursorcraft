/**
 * Cursor Cloud Agents API v0 — list/status/conversation/artifacts/lifecycle.
 * (Streaming + run /runs remain on v1 in server.ts; see README.)
 */
const V0 = "https://api.cursor.com/v0";

function auth(apiKey: string) {
  const token = Buffer.from(`${apiKey}:`, "utf8").toString("base64");
  return { Authorization: `Basic ${token}` } as const;
}

export async function v0getMe(apiKey: string) {
  const r = await fetch(`${V0}/me`, { headers: { ...auth(apiKey) } });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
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
  const r = await fetch(u, { headers: { ...auth(apiKey) } });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as { agents: unknown[]; nextCursor?: string | null };
}

export async function v0getAgent(apiKey: string, id: string) {
  const r = await fetch(`${V0}/agents/${encodeURIComponent(id)}`, { headers: { ...auth(apiKey) } });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as unknown;
}

export async function v0getConversation(apiKey: string, id: string) {
  const r = await fetch(`${V0}/agents/${encodeURIComponent(id)}/conversation`, {
    headers: { ...auth(apiKey) },
  });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as unknown;
}

export async function v0listArtifacts(apiKey: string, id: string) {
  const r = await fetch(`${V0}/agents/${encodeURIComponent(id)}/artifacts`, {
    headers: { ...auth(apiKey) },
  });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as { artifacts: unknown[] };
}

export async function v0downloadArtifact(
  apiKey: string,
  id: string,
  absolutePath: string,
) {
  const u = new URL(`${V0}/agents/${encodeURIComponent(id)}/artifacts/download`);
  u.searchParams.set("path", absolutePath);
  const r = await fetch(u, { headers: { ...auth(apiKey) } });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as { url: string; expiresAt?: string };
}

export async function v0stopAgent(apiKey: string, id: string) {
  const r = await fetch(`${V0}/agents/${encodeURIComponent(id)}/stop`, {
    method: "POST",
    headers: { ...auth(apiKey) },
  });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as { id: string };
}

export async function v0deleteAgent(apiKey: string, id: string) {
  const r = await fetch(`${V0}/agents/${encodeURIComponent(id)}`, {
    method: "DELETE",
    headers: { ...auth(apiKey) },
  });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as { id: string };
}

export async function v0listModels(apiKey: string) {
  const r = await fetch(`${V0}/models`, { headers: { ...auth(apiKey) } });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
  return (await r.json()) as { models: string[] };
}

export async function v0listRepositories(apiKey: string) {
  const r = await fetch(`${V0}/repositories`, { headers: { ...auth(apiKey) } });
  if (!r.ok) throw new Error((await r.text()) || r.statusText);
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
