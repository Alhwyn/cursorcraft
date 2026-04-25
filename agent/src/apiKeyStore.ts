import { existsSync } from "node:fs";
import { mkdir, readFile, writeFile, chmod, unlink } from "node:fs/promises";
import { homedir } from "node:os";
import { join } from "node:path";

const CONFIG_DIR = join(homedir(), ".config", "cursorcraft");
const KEY_FILE = join(CONFIG_DIR, "apikey");

let memoryKey: string | undefined;

export function getKeyFromMemory(): string | undefined {
  return memoryKey?.trim() ? memoryKey.trim() : undefined;
}

export function setKeyInMemory(k: string): void {
  memoryKey = k.trim() || undefined;
}

export function clearKeyMemory(): void {
  memoryKey = undefined;
}

function keyFromEnv(): string | undefined {
  const k = process.env.CURSOR_API_KEY;
  if (k === undefined || k === null) return undefined;
  const t = k.trim();
  return t.length > 0 ? t : undefined;
}

export async function loadKeyFromFile(): Promise<string | undefined> {
  if (!existsSync(KEY_FILE)) return undefined;
  const raw = (await readFile(KEY_FILE, "utf8")).trim();
  return raw.length > 0 ? raw : undefined;
}

export async function deleteKeyFile(): Promise<void> {
  if (!existsSync(KEY_FILE)) return;
  try {
    await unlink(KEY_FILE);
  } catch {
    // ignore — best-effort cleanup
  }
}

export async function saveKeyToFile(k: string): Promise<void> {
  await mkdir(CONFIG_DIR, { recursive: true, mode: 0o700 });
  await writeFile(KEY_FILE, k.trim() + "\n", { mode: 0o600 });
  try {
    await chmod(KEY_FILE, 0o600);
  } catch {
    // ignore
  }
  memoryKey = k.trim();
}

export async function resolveApiKey(): Promise<string | undefined> {
  const m = getKeyFromMemory();
  if (m) return m;
  const f = await loadKeyFromFile();
  if (f) {
    setKeyInMemory(f);
    return f;
  }
  return keyFromEnv();
}
