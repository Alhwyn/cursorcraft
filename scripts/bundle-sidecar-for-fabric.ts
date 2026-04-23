/**
 * Bundle agent into a single Bun CJS and copy into the Fabric JAR resources.
 * Run from repo root. Requires: bun, agent/ deps (bun install in agent).
 */
import { copyFile, mkdir } from "node:fs/promises";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(fileURLToPath(new URL(".", import.meta.url)), "..");
const out = join(root, "agent", "dist", "sidecar.cjs");
const destDir = join(
  root,
  "fabric",
  "src",
  "main",
  "resources",
  "assets",
  "cursorcraft",
  "sidecar",
);
const dest = join(destDir, "sidecar.cjs");

const proc = Bun.spawn(
  [
    "bun",
    "build",
    "./src/server.ts",
    "--target=bun",
    "--outfile=dist/sidecar.cjs",
  ],
  {
    cwd: join(root, "agent"),
    stdout: "inherit",
    stderr: "inherit",
  },
);
const code = await proc.exited;
if (code !== 0) {
  console.error("bundle-sidecar: bun build failed (is Bun on PATH? agent deps: cd agent && bun install)");
  process.exit(code);
}
await mkdir(destDir, { recursive: true });
await copyFile(out, dest);
console.log("Bundled sidecar for Fabric ->", dest);
