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

2. **In-game:** open Cursorcraft (`**` grave key by default), use **Connect** and paste the key — the sidecar validates with Cursor (`/v0/me`) first, then saves to **`~/.config/cursorcraft/apikey`**. The UI now waits for a terminal **success (`keyOk`)** or **error** and times out with a clear message instead of staying on “Sending to sidecar…”.

3. **Manual file:** put the raw key in `~/.config/cursorcraft/apikey` (same as in-game).

### 2. Sidecar (local bridge)

**Normal use — you do not need a separate terminal:** after you [install **Bun**](https://bun.sh) (so it is on your `PATH`), the **Fabric mod starts the sidecar** on launch. It runs the **bundled** `sidecar.cjs` from the mod JAR (produced by `bun run build:fabric`, which also builds that file). The game writes logs to **`.minecraft/logs/cursorcraft-sidecar.log`**.

- If a process is **already** listening on the configured port (e.g. you ran the agent from the repo in another window), the mod does **not** start a second one.
- If you **refuse to install Bun**, start the sidecar by hand: from the repo, `bun install` in `agent/`, then `bun run dev:agent`, and set **`"autoStartSidecar": false`** in `.minecraft/config/cursorcraft.json` to silence startup attempts.

Check `http://127.0.0.1:8787/health` — you want `"ok": true` and `"cursorApiKeyConfigured": true` after your key is set.

### Sidecar troubleshooting (validation hangs)

- Sidecar log path is tied to your game directory: **`{gameDir}/logs/cursorcraft-sidecar.log`**. On macOS launcher defaults this is usually **`~/Library/Application Support/minecraft/logs/cursorcraft-sidecar.log`**.
- Main Fabric log is **`{gameDir}/logs/latest.log`**.
- Tail both while testing:

  ```bash
  tail -f "$HOME/Library/Application Support/minecraft/logs/latest.log" \
    "$HOME/Library/Application Support/minecraft/logs/cursorcraft-sidecar.log"
  ```

- Health check:

  ```bash
  curl -sS "http://127.0.0.1:8787/health"
  ```

  - Expected JSON from current sidecar: `{"ok":true,"cursorApiKeyConfigured":...}`.
  - `/health` only means the local sidecar is up (and whether a key is configured locally); it does **not** prove the key validates against Cursor Cloud.

### 3. Build the mod JAR

```bash
bun run build:fabric
```

Outputs:

- **`dist/cursorcraft-fabric.jar`** — stable name, copy this into `.minecraft/mods/`
- **`fabric/build/libs/`** — versioned `cursorcraft-…jar` (not `*-sources`)

To also build the resource pack in one step: `bun run build` (pack + Fabric + `dist/` JAR).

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
