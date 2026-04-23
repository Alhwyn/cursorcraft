import { afterEach, beforeEach, describe, expect, test } from "bun:test";
import { mkdtempSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  clearKeyMemory,
  getKeyFromMemory,
  loadKeyFromFile,
  resolveApiKey,
  saveKeyToFile,
  setKeyInMemory,
} from "../src/apiKeyStore.js";

let tmp: string;
let prevConfigDir: string | undefined;
let prevEnvKey: string | undefined;

beforeEach(() => {
  tmp = mkdtempSync(join(tmpdir(), "cursorcraft-test-"));
  prevConfigDir = process.env.CURSORCRAFT_CONFIG_DIR;
  prevEnvKey = process.env.CURSOR_API_KEY;
  process.env.CURSORCRAFT_CONFIG_DIR = tmp;
  delete process.env.CURSOR_API_KEY;
  clearKeyMemory();
});

afterEach(() => {
  clearKeyMemory();
  if (prevConfigDir === undefined) {
    delete process.env.CURSORCRAFT_CONFIG_DIR;
  } else {
    process.env.CURSORCRAFT_CONFIG_DIR = prevConfigDir;
  }
  if (prevEnvKey === undefined) {
    delete process.env.CURSOR_API_KEY;
  } else {
    process.env.CURSOR_API_KEY = prevEnvKey;
  }
  try {
    rmSync(tmp, { recursive: true, force: true });
  } catch {
    // ignore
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
    writeFileSync(join(tmp, "apikey"), "sekret\n");
    expect(await loadKeyFromFile()).toBe("sekret");
  });

  test("empty file returns undefined", async () => {
    writeFileSync(join(tmp, "apikey"), "\n\n  \n");
    expect(await loadKeyFromFile()).toBeUndefined();
  });
});

describe("saveKeyToFile", () => {
  test("writes trimmed key plus newline to <CONFIG_DIR>/apikey", async () => {
    await saveKeyToFile("  mykey  ");
    const f = join(tmp, "apikey");
    const contents = await Bun.file(f).text();
    expect(contents).toBe("mykey\n");
  });

  test("file is mode 0600 (best-effort on platforms that support it)", async () => {
    await saveKeyToFile("mykey");
    const f = join(tmp, "apikey");
    const mode = statSync(f).mode & 0o777;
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
    writeFileSync(join(tmp, "apikey"), "file-key\n");
    process.env.CURSOR_API_KEY = "env-key";
    setKeyInMemory("mem-key");
    expect(await resolveApiKey()).toBe("mem-key");
  });

  test("env beats file when memory is empty", async () => {
    writeFileSync(join(tmp, "apikey"), "file-key\n");
    process.env.CURSOR_API_KEY = "env-key";
    expect(await resolveApiKey()).toBe("env-key");
  });

  test("file read hydrates the in-memory slot when env is unset", async () => {
    writeFileSync(join(tmp, "apikey"), "file-key\n");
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
