/**
 * After `./gradlew build`, copy the main mod JAR (not -sources) to dist/ for a stable path.
 */
import { copyFile, mkdir, readdir } from "node:fs/promises";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(fileURLToPath(new URL(".", import.meta.url)), "..");
const libsDir = join(root, "fabric", "build", "libs");
const outDir = join(root, "dist");
const outName = "cursorcraft-fabric.jar";

const files = await readdir(libsDir).catch(() => [] as string[]);
const main = files.find(
  (f) => f.endsWith(".jar") && !f.includes("sources") && !f.includes("-dev"),
);
if (!main) {
  console.error(
    `copy-fabric-jar: no mod JAR in ${libsDir} (run: bun run build:fabric)`,
  );
  process.exit(1);
}

await mkdir(outDir, { recursive: true });
const from = join(libsDir, main);
const to = join(outDir, outName);
await copyFile(from, to);
console.log(`Wrote dist/${outName}  (${main})`);
