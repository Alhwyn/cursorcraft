package com.cursorcraft;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/** Per-player agent UI + bridge state. */
public final class PlayerSession {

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
    private final HologramPanel hologram = new HologramPanel(player);
    private @Nullable CursorMenu activeMenu;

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
                if ("missing_api_key".equals(code)) {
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
        hologram.despawn();
        bridge.close();
    }
}
