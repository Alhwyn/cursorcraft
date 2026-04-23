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
            case "error" -> player.sendMessage("§cCursorcraft: " + o.get("message").getAsString());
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
