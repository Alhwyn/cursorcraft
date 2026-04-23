package com.cursorcraft;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class CursorCraftPlugin extends JavaPlugin
        implements CommandExecutor, Listener {

    private final Map<UUID, PlayerSession> sessions = new ConcurrentHashMap<>();
    private String agentHost = "127.0.0.1";
    private int agentPort = 8787;
    private volatile String bridgeMode = "local";

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadLocalConfig();
        if (getCommand("cursor") != null) {
            getCommand("cursor").setExecutor(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Cursorcraft enabled — agent ws://" + agentHost + ":" + agentPort);
    }

    @Override
    public void onDisable() {
        for (PlayerSession s : sessions.values()) {
            s.shutdown();
        }
        sessions.clear();
    }

    private void reloadLocalConfig() {
        reloadConfig();
        agentHost = getConfig().getString("agent.host", "127.0.0.1");
        agentPort = getConfig().getInt("agent.port", 8787);
        bridgeMode = getConfig().getString("mode", "local");
        if (!bridgeMode.equals("cloud")) bridgeMode = "local";
    }

    public String getBridgeMode() {
        return bridgeMode;
    }

    private PlayerSession sessionFor(Player player) {
        return sessions.computeIfAbsent(player.getUniqueId(), u -> {
            BridgeClient bridge = new BridgeClient(agentHost, agentPort);
            PlayerSession session = new PlayerSession(this, player, bridge);
            bridge.setMessageHandler(
                    json -> getServer().getScheduler().runTask(this, () -> {
                        try {
                            session.handleWire(BridgeClient.parse(json));
                        } catch (Exception ex) {
                            player.sendMessage("§cCursorcraft parse: " + ex.getMessage());
                        }
                    }));
            return session;
        });
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Players only.");
            return true;
        }
        if (!player.hasPermission("cursorcraft.use")) {
            player.sendMessage("§cNo permission.");
            return true;
        }
        PlayerSession session = sessionFor(player);
        session.getBridge()
                .connectAsync()
                .whenComplete(
                        (ok, err) -> getServer().getScheduler().runTask(this, () -> {
                            if (err != null) {
                                player.sendMessage(
                                        "§cCannot reach agent at " + agentHost + ":" + agentPort);
                                err.printStackTrace();
                                return;
                            }
                            CursorMenu.open(session);
                        }));
        return true;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!getConfig().getBoolean("resourcePack.enabled")) return;
        String url = getConfig().getString("resourcePack.url");
        if (url == null || url.isBlank()) return;
        boolean force = getConfig().getBoolean("resourcePack.force");
        event.getPlayer()
                .setResourcePack(
                        url,
                        (byte[]) null,
                        Component.text("Cursorcraft resource pack"),
                        force);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        PlayerSession s = sessions.remove(event.getPlayer().getUniqueId());
        if (s != null) s.shutdown();
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        Entity hit = event.getRightClicked();
        Player player = event.getPlayer();
        PlayerSession session = sessions.get(player.getUniqueId());
        if (session == null || !session.hologramVisible) return;
        Entity hb = session.getHologram().getHitbox();
        if (hb != null && hit.getUniqueId().equals(hb.getUniqueId())) {
            PromptInput.openAnvil(session);
            event.setCancelled(true);
        }
    }
}
