package com.cursorcraft;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

/** Per-player agent UI + bridge state. */
public final class PlayerSession {
    private static final long API_KEY_VALIDATION_TIMEOUT_TICKS = 60L;
    private static final String API_KEY_TIMEOUT_FALLBACK =
            "§cUnable to load UI. Check configuration and try again.";

    private final CursorCraftPlugin plugin;
    private final Player player;
    private final BridgeClient bridge;
    public final StringBuilder streamText = new StringBuilder();
    public final List<String> toolLines = new ArrayList<>();
    public volatile String lastRunId = "";
    public volatile String cloudAgentId = "";
    public volatile boolean planMode = true;
    public volatile String model = "composer-2";
    public volatile boolean hologramVisible = false;
    /** Set from sidecar {@code ready} / {@code keyOk} (matches Fabric Connect flow). */
    public volatile boolean sidecarKeyConfigured = false;
    public volatile boolean apiKeyValidationPending = false;
    private final HologramPanel hologram = new HologramPanel(player);
    private @Nullable CursorMenu activeMenu;
    private @Nullable BukkitTask apiKeyValidationTimeoutTask;

    public PlayerSession(CursorCraftPlugin plugin, Player player, BridgeClient bridge) {
        this.plugin = plugin;
        this.player = player;
        this.bridge = bridge;
    }

    public Player getPlayer() {
        return player;
    }

    public BridgeClient getBridge() {
        return bridge;
    }

    public HologramPanel getHologram() {
        return hologram;
    }

    public void setActiveMenu(@Nullable CursorMenu menu) {
        this.activeMenu = menu;
    }

    public @Nullable CursorMenu getActiveMenu() {
        return activeMenu;
    }

    public CursorCraftPlugin getPlugin() {
        return plugin;
    }

    public synchronized void beginApiKeyValidation() {
        apiKeyValidationPending = true;
        if (apiKeyValidationTimeoutTask != null) {
            apiKeyValidationTimeoutTask.cancel();
            apiKeyValidationTimeoutTask = null;
        }
        apiKeyValidationTimeoutTask = plugin.getServer().getScheduler().runTaskLater(
                plugin,
                () -> {
                    synchronized (PlayerSession.this) {
                        if (!apiKeyValidationPending) return;
                        apiKeyValidationPending = false;
                        apiKeyValidationTimeoutTask = null;
                    }
                    if (!player.isOnline()) return;
                    player.sendMessage(API_KEY_TIMEOUT_FALLBACK);
                    CursorMenu menu = activeMenu;
                    if (menu != null) menu.scheduleRefresh();
                },
                API_KEY_VALIDATION_TIMEOUT_TICKS);
    }

    public synchronized boolean isApiKeyValidationPending() {
        return apiKeyValidationPending;
    }

    private synchronized void finishApiKeyValidation() {
        apiKeyValidationPending = false;
        if (apiKeyValidationTimeoutTask != null) {
            apiKeyValidationTimeoutTask.cancel();
            apiKeyValidationTimeoutTask = null;
        }
    }

    public void handleWire(JsonObject o) {
        if (!player.isOnline()) return;
        String type = o.has("type") ? o.get("type").getAsString() : "";
        switch (type) {
            case "ready" -> {
                boolean ok = o.has("apiKeyConfigured") && o.get("apiKeyConfigured").getAsBoolean();
                sidecarKeyConfigured = ok;
                if (!ok) {
                    player.sendMessage(
                            "§eCursorcraft: no API key on agent — click §fConnect §ein the menu.");
                }
                CursorMenu menu = activeMenu;
                if (menu != null) menu.scheduleRefresh();
            }
            case "keyOk" -> {
                // Key accepted in sidecar; wait for keyVerified (Cursor /v0/me) + disk save.
            }
            case "keyVerified" -> {
                finishApiKeyValidation();
                sidecarKeyConfigured = true;
                player.sendMessage("§aCursorcraft: API key saved on agent.");
                CursorMenu menu = activeMenu;
                if (menu != null) menu.scheduleRefresh();
            }
            case "meta" -> {
                if (o.has("agentId")) cloudAgentId = o.get("agentId").getAsString();
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
            }
            case "text" -> {
                String d = o.get("delta").getAsString();
                streamText.append(d);
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
                if (hologramVisible) hologram.appendDelta(d);
                CursorMenu menu = activeMenu;
                if (menu != null) menu.scheduleRefresh();
            }
            case "thinking" -> {
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
                CursorMenu menu = activeMenu;
                if (menu != null) menu.scheduleRefresh();
            }
            case "tool" -> {
                String line = o.get("name").getAsString() + " — " + o.get("status").getAsString();
                toolLines.add(line);
                if (toolLines.size() > 12) toolLines.removeFirst();
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
                CursorMenu menu = activeMenu;
                if (menu != null) menu.scheduleRefresh();
            }
            case "status", "done" -> {
                if (o.has("runId")) lastRunId = o.get("runId").getAsString();
                CursorMenu menu = activeMenu;
                if (menu != null) menu.scheduleRefresh();
            }
            case "error" -> {
                String msg = o.get("message").getAsString();
                player.sendMessage("§cCursorcraft: " + msg);
                String code =
                        o.has("code") && !o.get("code").isJsonNull() ? o.get("code").getAsString() : "";
                if ("missing_api_key".equals(code)
                        || "invalid_key".equals(code)
                        || "bad_key".equals(code)
                        || "cursor_api_timeout".equals(code)
                        || "cursor_api_network_error".equals(code)) {
                    finishApiKeyValidation();
                    sidecarKeyConfigured = false;
                    CursorMenu menu = activeMenu;
                    if (menu != null) menu.scheduleRefresh();
                }
            }
            default -> { }
        }
    }

    public void resetStream() {
        streamText.setLength(0);
        toolLines.clear();
    }

    public void shutdown() {
        finishApiKeyValidation();
        hologram.despawn();
        bridge.close();
    }
}
