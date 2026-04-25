/**
 * apiKeyStore roundtrips against the real config path (~/.config/cursorcraft/apikey)
 * because apiKeyStore.ts resolves CONFIG_DIR from homedir() at import time and has no
 * env-var override. Tests back up / restore the real file so they don't clobber a
 * developer's key.
 */
import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import {
  existsSync,
  mkdirSync,
  readFileSync,
  rmSync,
  statSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import {
  clearKeyMemory,
  getKeyFromMemory,
  loadKeyFromFile,
  resolveApiKey,
  saveKeyToFile,
  setKeyInMemory,
} from "../src/apiKeyStore.js";

const REAL_CONFIG_DIR = join(homedir(), ".config", "cursorcraft");
const REAL_KEY_FILE = join(REAL_CONFIG_DIR, "apikey");

let prevEnvKey: string | undefined;
let backupExisted = false;
let backupContents: Buffer | null = null;
let backupMode: number | null = null;
let configDirCreatedByTest = false;

beforeEach(() => {
  prevEnvKey = process.env.CURSOR_API_KEY;
  delete process.env.CURSOR_API_KEY;
  clearKeyMemory();

  if (existsSync(REAL_KEY_FILE)) {
    backupExisted = true;
    backupContents = readFileSync(REAL_KEY_FILE);
    try {
      backupMode = statSync(REAL_KEY_FILE).mode & 0o777;
    } catch {
      backupMode = null;
    }
    unlinkSync(REAL_KEY_FILE);
  } else {
    backupExisted = false;
    backupContents = null;
    backupMode = null;
  }
  configDirCreatedByTest = !existsSync(REAL_CONFIG_DIR);
});

afterEach(() => {
  clearKeyMemory();
  if (existsSync(REAL_KEY_FILE)) {
    try {
      unlinkSync(REAL_KEY_FILE);
    } catch {
      // ignore
    }
  }
  if (backupExisted && backupContents) {
    try {
      mkdirSync(REAL_CONFIG_DIR, { recursive: true, mode: 0o700 });
      writeFileSync(REAL_KEY_FILE, backupContents, {
        mode: backupMode ?? 0o600,
      });
    } catch {
      // ignore — best-effort restore
    }
  } else if (configDirCreatedByTest) {
    try {
      rmSync(REAL_CONFIG_DIR, { recursive: true, force: true });
    } catch {
      // ignore
    }
  }

  if (prevEnvKey === undefined) {
    delete process.env.CURSOR_API_KEY;
  } else {
    process.env.CURSOR_API_KEY = prevEnvKey;
  }
});

describe("memory slot", () => {
  test("set/get round-trip with trim", () => {
    setKeyInMemory("  abc  ");
    expect(getKeyFromMemory()).toBe("abc");
  });

  test("empty / whitespace is treated as unset", () => {
    setKeyInMemory("   ");
    expect(getKeyFromMemory()).toBeUndefined();
  });

  test("clearKeyMemory wipes the slot", () => {
    setKeyInMemory("abc");
    clearKeyMemory();
    expect(getKeyFromMemory()).toBeUndefined();
  });
});

describe("loadKeyFromFile", () => {
  test("returns undefined when the file does not exist", async () => {
    expect(await loadKeyFromFile()).toBeUndefined();
  });

  test("reads and trims the file contents", async () => {
    mkdirSync(REAL_CONFIG_DIR, { recursive: true, mode: 0o700 });
    writeFileSync(REAL_KEY_FILE, "sekret\n", { mode: 0o600 });
    expect(await loadKeyFromFile()).toBe("sekret");
  });

  test("empty file returns undefined", async () => {
    mkdirSync(REAL_CONFIG_DIR, { recursive: true, mode: 0o700 });
    writeFileSync(REAL_KEY_FILE, "\n\n  \n", { mode: 0o600 });
    expect(await loadKeyFromFile()).toBeUndefined();
  });
});

describe("saveKeyToFile", () => {
  test("writes trimmed key plus newline to ~/.config/cursorcraft/apikey", async () => {
    await saveKeyToFile("  mykey  ");
    const contents = await Bun.file(REAL_KEY_FILE).text();
    expect(contents).toBe("mykey\n");
  });

  test("file is mode 0600 (best-effort on platforms that support it)", async () => {
    await saveKeyToFile("mykey");
    const mode = statSync(REAL_KEY_FILE).mode & 0o777;
    if (process.platform !== "win32") {
      expect(mode).toBe(0o600);
    }
  });

  test("populates in-memory slot as a side effect", async () => {
    await saveKeyToFile("mykey");
    expect(getKeyFromMemory()).toBe("mykey");
  });
});

describe("resolveApiKey precedence", () => {
  test("memory beats file and env", async () => {
    mkdirSync(REAL_CONFIG_DIR, { recursive: true, mode: 0o700 });
    writeFileSync(REAL_KEY_FILE, "file-key\n", { mode: 0o600 });
    process.env.CURSOR_API_KEY = "env-key";
    setKeyInMemory("mem-key");
    expect(await resolveApiKey()).toBe("mem-key");
  });

  test("file beats env when memory is empty", async () => {
    mkdirSync(REAL_CONFIG_DIR, { recursive: true, mode: 0o700 });
    writeFileSync(REAL_KEY_FILE, "file-key\n", { mode: 0o600 });
    process.env.CURSOR_API_KEY = "env-key";
    expect(await resolveApiKey()).toBe("file-key");
  });

  test("file read hydrates the in-memory slot when env is unset", async () => {
    mkdirSync(REAL_CONFIG_DIR, { recursive: true, mode: 0o700 });
    writeFileSync(REAL_KEY_FILE, "file-key\n", { mode: 0o600 });
    expect(getKeyFromMemory()).toBeUndefined();
    await resolveApiKey();
    expect(getKeyFromMemory()).toBe("file-key");
  });

  test("falls back to env when memory and file are empty", async () => {
    process.env.CURSOR_API_KEY = "env-key";
    expect(await resolveApiKey()).toBe("env-key");
  });

  test("returns undefined when all three sources are empty", async () => {
    expect(await resolveApiKey()).toBeUndefined();
  });

  test("whitespace-only env is treated as unset", async () => {
    process.env.CURSOR_API_KEY = "   ";
    expect(await resolveApiKey()).toBeUndefined();
  });
});
