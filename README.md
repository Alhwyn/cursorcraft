# Cursorcraft

Talk to Cursor agents from Minecraft.

Cursorcraft is a Fabric client mod backed by a small local Bun sidecar. The sidecar keeps your Cursor API key on your machine, talks to Cursor Cloud, and streams agent output back to Minecraft over a local WebSocket. The key is never stored in the mod jar or in `cursorcraft.json`.

## Requirements

- Minecraft `26.1.2`
- Fabric Loader `0.19.x`
- Fabric API `0.146.1+26.1.2`
- Java/JDK `25`
- [Bun](https://bun.sh) on your `PATH`
- A Cursor Cloud API key from the [Cursor dashboard](https://cursor.com/dashboard)

## Quick Start

1. Install Fabric and Fabric API for Minecraft `26.1.2`.
2. Build the Fabric jar:

   ```bash
   bun install
   bun run build:fabric
   ```

3. Copy `dist/cursorcraft-fabric.jar` into your Minecraft `mods` folder.
4. Launch Minecraft and open Cursorcraft with the grave/backtick key.
5. Click **Connect** and paste your Cursor API key, or set `CURSOR_API_KEY` before launching.

On macOS, the default mods folder is:

```bash
~/Library/Application Support/minecraft/mods
```

## How It Works

```text
Minecraft Fabric mod
        |
        | local WebSocket
        v
Bun sidecar on 127.0.0.1:8787
        |
        | Cursor API
        v
Cursor Cloud agents
```

The Fabric mod starts the sidecar automatically when Minecraft launches, as long as Bun is installed. If something is already listening on the configured port, the mod reuses it instead of starting another copy.

The sidecar can load your Cursor API key from:

- `CURSOR_API_KEY`
- `~/.config/cursorcraft/apikey`
- the in-game Connect flow, which validates the key with `GET /v0/me` before saving it

## Using The Mod

- **New prompt:** starts a Cursor Cloud agent run from Minecraft.
- **Follow-up:** sends another prompt to the selected agent while it is active.
- **Agent list:** shows recent cloud agents and lets you reopen conversations.
- **Repo / Ref:** controls the repository and starting ref for new cloud agents.
- **Stop run:** cancels the active streaming run.
- **End agent:** calls `POST /v0/agents/{id}/stop`.
- **Delete:** calls `DELETE /v0/agents/{id}`.

The mod also posts local chat notifications when an agent starts and when a run finishes.

## Configuration

Minecraft config lives at:

```text
.minecraft/config/cursorcraft.json
```

Common fields:

- `host`: sidecar host, usually `127.0.0.1`
- `port`: sidecar port, usually `8787`
- `mode`: `cloud` or `local`
- `model`: selected Cursor model
- `cloudRepo`: default repository URL for new cloud agents
- `cloudRef`: default branch or ref for new cloud agents
- `autoStartSidecar`: whether Fabric should start the bundled sidecar

## Development

Run the sidecar directly:

```bash
bun run dev:agent
```

Build the Fabric mod:

```bash
bun run build:fabric
```

Build everything, including the resource pack:

```bash
bun run build
```

Build the Paper plugin:

```bash
bun run build:plugin
```

Outputs:

- `dist/cursorcraft-fabric.jar`: stable Fabric jar to install in `mods/`
- `fabric/build/libs/cursorcraft-*.jar`: Gradle build output
- `plugin/build/libs/`: Paper plugin jar output

## Troubleshooting

Check the sidecar health endpoint:

```bash
curl -sS "http://127.0.0.1:8787/health"
```

Expected shape:

```json
{"ok":true,"cursorApiKeyConfigured":true}
```

`/health` confirms the local sidecar is running and whether it has a key. It does not prove the key is valid against Cursor Cloud.

Useful logs:

- Main Minecraft log: `{gameDir}/logs/latest.log`
- Cursorcraft sidecar log: `{gameDir}/logs/cursorcraft-sidecar.log`

On macOS:

```bash
tail -f "$HOME/Library/Application Support/minecraft/logs/latest.log" \
  "$HOME/Library/Application Support/minecraft/logs/cursorcraft-sidecar.log"
```

## Project Layout

- `fabric/`: Fabric client mod
- `agent/`: Bun sidecar and Cursor API bridge
- `plugin/`: Paper plugin
- `scripts/`: build and packaging scripts
- `resourcepack/`: generated/served resource pack assets

Important sidecar files:

- `agent/src/server.ts`: WebSocket server and cloud run streaming
- `agent/src/cursorCloudApi.ts`: Cursor Cloud v0 helper API
- `agent/src/apiKeyStore.ts`: local API key loading and storage

