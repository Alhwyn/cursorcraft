package com.cursorcraft.fabric;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/** Client config: sidecar host/port and defaults (no API keys). */
public final class CursorcraftConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static CursorcraftConfig INSTANCE = new CursorcraftConfig();

    public String host = "127.0.0.1";
    public int port = 8787;
    /** cloud — local mode removed; kept for wire/config compatibility. */
    public String mode = "cloud";
    public String model = "composer-2";
    /** Default GitHub repo URL for new cloud launches (optional). */
    public String cloudRepo = "";
    /** Base ref for cloudRepo (branch / tag). */
    public String cloudRef = "main";
    /** Persisted repo MRU for sidebar/menu ordering. */
    public List<String> recentRepos = new ArrayList<>();
    /**
     * When true (default), the client tries to start the bundled Bun sidecar if nothing is listening
     * on {@link #port}. Requires Bun on {@code PATH}. Set false to always use a manually started
     * agent (e.g. {@code bun run dev:agent} from the repo).
     */
    public Boolean autoStartSidecar;

    public static void load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("cursorcraft.json");
        if (Files.isRegularFile(path)) {
            try {
                String json = Files.readString(path);
                CursorcraftConfig c = GSON.fromJson(json, CursorcraftConfig.class);
                if (c != null) INSTANCE = c;
            } catch (IOException e) {
                INSTANCE = new CursorcraftConfig();
            }
        } else {
            save();
        }
        if (INSTANCE.mode == null || INSTANCE.mode.isBlank() || "local".equals(INSTANCE.mode)) {
            INSTANCE.mode = "cloud";
        }
        if (INSTANCE.host == null || INSTANCE.host.isBlank()) INSTANCE.host = "127.0.0.1";
        if (INSTANCE.model == null || INSTANCE.model.isBlank()) INSTANCE.model = "composer-2";
        if (INSTANCE.recentRepos == null) INSTANCE.recentRepos = new ArrayList<>();
    }

    /** Default on when key is missing (old configs) or null. */
    public boolean isAutoStartSidecar() {
        return autoStartSidecar == null || autoStartSidecar;
    }

    public static void save() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("cursorcraft.json");
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(INSTANCE));
        } catch (IOException ignored) {
        }
    }

    private CursorcraftConfig() {}
}
