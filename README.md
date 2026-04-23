# cursorcraft

Talk to **Cursor agents** from Minecraft (**Fabric** client mod). A small **Bun sidecar** on your PC holds the **Cursor API key** and talks to Cursor’s APIs; the mod uses a **WebSocket** to the sidecar only (no key in the mod JAR or in `cursorcraft.json`).

**Game version:** Minecraft **26.1.2** + **Fabric** + **Fabric API**. **JDK 25** if you build the mod yourself.

---

## API layout (Cursor 2.0)

| Area | Stack |
|------|--------|
| **Cloud control plane** | [Cloud Agents HTTP API **v0**](https://cursor.com/docs/cloud-agent/api/endpoints) — list agents, status, conversation, artifacts, stop, delete, `/v0/me`, models, repositories (proxied through the sidecar). |
| **Cloud chat streaming** | **v1** `POST /v1/agents`, `POST …/runs`, SSE `…/runs/{runId}/stream` (same as before; v0 OpenAPI does not document the run stream). |
| **Local workspace agent** | [`@cursor/february`](https://www.npmjs.com/package/@cursor/february) SDK on the sidecar. |

The sidecar validates keys with **`GET /v0/me`**, can store a key you paste in-game under **`~/.config/cursorcraft/apikey`** (file mode `0600`), and still reads **`CURSOR_API_KEY`** from the environment.

---

## Try the mod (agent first)

Order: **sidecar running → then Minecraft.**

### 1. API key (only on this machine)

Pick one:

1. **Env (recommended for dev):** [Cursor Dashboard](https://cursor.com/dashboard) → **Cloud Agents** → **API key**, then in the repo root:

   ```bash
   cp .env.example .env
   ```

   Set `CURSOR_API_KEY=...` (see [Cursor API / CLI auth](https://cursor.com/docs/cli/reference/authentication)).

2. **In-game:** open Cursorcraft (`**` grave key by default), use **Connect** and paste the key — the sidecar saves it to **`~/.config/cursorcraft/apikey`** after validation.

3. **Manual file:** put the raw key in `~/.config/cursorcraft/apikey` (same as in-game).

### 2. Run the agent

```bash
bun install
bun run dev:agent
```

Leave this terminal open. Check `http://127.0.0.1:8787/health` — you want `"cursorApiKeyConfigured": true`.

### 3. Build the mod JAR

```bash
bun run build:fabric
```

Output: **`fabric/build/libs/`** (the `cursorcraft-…jar`, not `*-sources`).

### 4. Install in Minecraft

- **Fabric** for **26.1.2**, **Fabric API** in `mods/`, **cursorcraft** jar in `mods/`.
- Launch, press **`** (grave)** to open Cursorcraft (rebind under **Controls** if you want).

### 5. In the UI

- **No key on sidecar:** you’ll see **Connect** — paste the key, then the main shell (agents list, transcript, composer).
- **Cloud mode** (button): set **Repo** / **Ref** for **new** agents; pick a row in **Agents** to attach follow-ups and load conversation/artifacts.
- **Stop run** cancels the active SSE run; **End agent** calls **`POST /v0/agents/{id}/stop`**; **Delete** calls **`DELETE /v0/agents/{id}`**.

Config: **`.minecraft/config/cursorcraft.json`** — `host`, `port`, `mode` (`local` \| `cloud`), `model`, `cloudRepo`, `cloudRef` (defaults for new cloud launches).

---

## Also in this repo

- **Paper plugin:** `bun run build:plugin` → `plugin/build/libs/` (Paper **26.1.2**).
- **Resource pack:** `bun run build:pack` (served from the agent when it’s running).

Sidecar: [`agent/src/server.ts`](agent/src/server.ts) · v0 helpers: [`agent/src/cursorCloudApi.ts`](agent/src/cursorCloudApi.ts) · key file: [`agent/src/apiKeyStore.ts`](agent/src/apiKeyStore.ts).
