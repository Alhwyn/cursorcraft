/**
 * Zips pack/ into dist/resourcepack.zip for Minecraft client download.
 */
import { mkdir } from "node:fs/promises";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(fileURLToPath(new URL(".", import.meta.url)), "..");
const packDir = join(root, "pack");
const outDir = join(root, "dist");
const outZip = join(outDir, "resourcepack.zip");

await mkdir(outDir, { recursive: true });

const proc = Bun.spawn(["zip", "-r", "-q", outZip, "."], {
  cwd: packDir,
  stdout: "inherit",
  stderr: "inherit",
});
const code = await proc.exited;
if (code !== 0) {
  console.error("zip failed — install zip CLI or zip pack/ manually");
  process.exit(code);
}
console.log(`Wrote ${outZip}`);
