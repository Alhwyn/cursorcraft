package com.cursorcraft.fabric;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Starts the bundled Bun sidecar in the game directory when nothing is listening on
 * the configured port — so the player does not have to run {@code bun run dev:agent}
 * in a separate terminal. Requires <strong>Bun</strong> on {@code PATH} (or
 * {@code BUN} / common install paths).
 */
public final class SidecarLauncher {

    private static final Logger LOG = LoggerFactory.getLogger("cursorcraft/sidecar");
    private static final String EMBED = "assets/cursorcraft/sidecar/sidecar.cjs";
    private static final String LOCAL_NAME = "sidecar.cjs";
    private static final HttpClient HTTP =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(500))
                    .build();

    private static volatile Process process;
    private static final Object LOCK = new Object();
    private static final AtomicBoolean SHUTDOWN_HOOK = new AtomicBoolean();

    public static void ensureAsync() {
        if (!CursorcraftConfig.INSTANCE.isAutoStartSidecar()) {
            return;
        }
        Thread t =
                new Thread(
                        () -> {
                            try {
                                ensureBlocking();
                            } catch (Exception e) {
                                LOG.error("sidecar: {}", e.toString());
                            }
                        },
                        "cursorcraft-sidecar");
        t.setDaemon(true);
        t.start();
    }

    public static void shutdown() {
        synchronized (LOCK) {
            if (process != null) {
                process.destroy();
                process = null;
            }
        }
    }

    private static void ensureBlocking() throws Exception {
        int port = CursorcraftConfig.INSTANCE.port;
        if (isHealthy(port)) {
            LOG.info("sidecar: already running on port {}", port);
            return;
        }
        String bun = findBun();
        if (bun == null) {
            LOG.warn(
                    "sidecar: Bun not found — start the agent manually: bun run dev:agent (from repo). "
                            + "Or install https://bun.sh and add it to PATH.");
            return;
        }
        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path sidecarFile = gameDir.resolve("cursorcraft/sidecar").resolve(LOCAL_NAME);
        if (!Files.isRegularFile(extractBundle(sidecarFile))) {
            LOG.warn(
                    "sidecar: bundled {} missing from mod JAR — rebuild with: bun run build:fabric",
                    LOCAL_NAME);
            return;
        }
        if (isHealthy(port)) {
            return;
        }
        synchronized (LOCK) {
            if (process != null && process.isAlive()) {
                return;
            }
            List<String> cmd = new ArrayList<>();
            cmd.add(bun);
            cmd.add(sidecarFile.toAbsolutePath().toString());
            ProcessBuilder pb = new ProcessBuilder(cmd);
            Map<String, String> env = pb.environment();
            env.put("CURSORCRAFT_AGENT_PORT", String.valueOf(port));
            Path log = gameDir.resolve("logs/cursorcraft-sidecar.log");
            try {
                Files.createDirectories(log.getParent());
            } catch (Exception ignored) {
            }
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
            pb.directory(gameDir.toFile());
            process = pb.start();
            LOG.info("sidecar: started (pid {}) — log: {}", process.pid(), log);
        }
        if (SHUTDOWN_HOOK.compareAndSet(false, true)) {
            Runtime.getRuntime()
                    .addShutdownHook(
                            new Thread(
                                    () -> {
                                        try {
                                            shutdown();
                                        } catch (Exception ignored) {
                                        }
                                    },
                                    "cursorcraft-sidecar-shutdown"));
        }
        for (int i = 0; i < 150; i++) {
            if (isHealthy(port)) {
                LOG.info("sidecar: listening on {}", port);
                return;
            }
            if (process != null && !process.isAlive()) {
                LOG.error(
                        "sidecar: process exited (code {}); see logs/cursorcraft-sidecar.log",
                        process.exitValue());
                return;
            }
            Thread.sleep(200);
        }
        LOG.warn("sidecar: still not healthy after wait — check logs/cursorcraft-sidecar.log");
    }

    private static Path extractBundle(Path target) throws Exception {
        Files.createDirectories(target.getParent());
        try (InputStream in = SidecarLauncher.class.getClassLoader().getResourceAsStream(EMBED)) {
            if (in == null) {
                return target;
            }
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    private static boolean isHealthy(int port) {
        String uri = "http://127.0.0.1:" + port + "/health";
        try {
            HttpRequest req =
                    HttpRequest.newBuilder(URI.create(uri))
                            .GET()
                            .timeout(Duration.ofSeconds(2))
                            .build();
            HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
            return res.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    private static String findBun() {
        String e = firstNonEmpty(System.getenv("BUN"), System.getenv("BUN_PATH"));
        if (e != null) {
            Path p = Path.of(e);
            if (Files.isExecutable(p)) {
                return p.toString();
            }
        }
        if (worksOnPath("bun")) {
            return "bun";
        }
        if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            String la = System.getenv("LOCALAPPDATA");
            if (la != null) {
                Path w = Path.of(la, "bun", "bin", "bun.exe");
                if (Files.isExecutable(w)) {
                    return w.toString();
                }
            }
        } else {
            String home = System.getProperty("user.home", "");
            for (String c :
                    new String[] {
                        "/opt/homebrew/bin/bun",
                        "/usr/local/bin/bun",
                        home + "/.bun/bin/bun",
                    }) {
                if (c.isEmpty()) {
                    continue;
                }
                Path p = Path.of(c);
                if (Files.isExecutable(p)) {
                    return p.toString();
                }
            }
        }
        return null;
    }

    private static String firstNonEmpty(String a, String b) {
        if (a != null && !a.isEmpty()) {
            return a;
        }
        if (b != null && !b.isEmpty()) {
            return b;
        }
        return null;
    }

    private static boolean worksOnPath(String name) {
        try {
            ProcessBuilder pb = new ProcessBuilder(name, "--version");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            return p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
