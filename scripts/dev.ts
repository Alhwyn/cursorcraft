/**
 * Runs the agent sidecar and optionally the Paper dev server.
 * Usage: `bun run dev` (agent only) or `CURSORCRAFT_RUN_PAPER=1 bun run dev`
 */
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const runPaper = process.env.CURSORCRAFT_RUN_PAPER === "1";

const agent = Bun.spawn({
  cmd: ["bun", "--hot", "agent/src/server.ts"],
  cwd: root,
  stdout: "inherit",
  stderr: "inherit",
});

const children = [agent];

if (runPaper) {
  const paper = Bun.spawn({
    cmd: ["./gradlew", "runServer", "--no-daemon"],
    cwd: join(root, "plugin"),
    stdout: "inherit",
    stderr: "inherit",
  });
  children.push(paper);
}

function shutdown() {
  for (const c of children) c.kill();
  process.exit(0);
}

process.on("SIGINT", shutdown);
process.on("SIGTERM", shutdown);

await Promise.race(children.map((c) => c.exited));
