package com.cursorcraft;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent.Reason;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;
import xyz.xenondevs.invui.gui.Gui;
import xyz.xenondevs.invui.item.ConstItem;
import xyz.xenondevs.invui.item.CustomItem;
import xyz.xenondevs.invui.item.Item;
import xyz.xenondevs.invui.item.ItemWrapper;
import xyz.xenondevs.invui.window.Window;

/** InvUI 2 merged chest layout: sidebar, stream, tools, action row. */
public final class CursorMenu {

    private static final String[] MODELS = {
        "composer-2", "gpt-5.2", "claude-4-sonnet-thinking", "auto",
    };

    private final PlayerSession session;
    private final CustomItem streamItem;
    private final CustomItem toolItem;
    private final CustomItem planBtn;
    private final CustomItem modelBtn;
    private final CustomItem holoBtn;
    private final CustomItem connectBtn;
    private final Gui gui;
    private @Nullable BukkitTask refreshTask;

    private CursorMenu(
            PlayerSession session,
            CustomItem streamItem,
            CustomItem toolItem,
            CustomItem planBtn,
            CustomItem modelBtn,
            CustomItem holoBtn,
            CustomItem connectBtn,
            Gui gui) {
        this.session = session;
        this.streamItem = streamItem;
        this.toolItem = toolItem;
        this.planBtn = planBtn;
        this.modelBtn = modelBtn;
        this.holoBtn = holoBtn;
        this.connectBtn = connectBtn;
        this.gui = gui;
    }

    public static CursorMenu open(PlayerSession session) {
        Player player = session.getPlayer();
        CursorCraftPlugin plugin = session.getPlugin();

        Item border =
                new ConstItem(new ItemWrapper(new ItemStack(Material.GRAY_STAINED_GLASS_PANE)));

        CustomItem streamItem = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(streamStack(session)))
                .build();

        CustomItem toolItem = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(toolStack(session)))
                .build();

        CustomItem leftItem = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(sidebarStack(session)))
                .addClickHandler((it, click) -> PromptInput.openAnvil(session))
                .build();

        CustomItem rightItem = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(gitStack(session)))
                .build();

        CustomItem promptBtn = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(labeled(Material.LIME_DYE, "Compose", "Type prompt")))
                .addClickHandler((it, click) -> PromptInput.openAnvil(session))
                .build();

        final CustomItem[] planRef = new CustomItem[1];
        final CustomItem[] modelRef = new CustomItem[1];
        final CustomItem[] holoRef = new CustomItem[1];

        Runnable refreshToggleRow =
                () -> {
                    if (planRef[0] != null) planRef[0].notifyWindows();
                    if (modelRef[0] != null) modelRef[0].notifyWindows();
                    if (holoRef[0] != null) holoRef[0].notifyWindows();
                };

        holoRef[0] = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(holoStack(session)))
                .addClickHandler((it, click) -> {
                    session.hologramVisible = !session.hologramVisible;
                    if (session.hologramVisible) {
                        session.getHologram().spawn();
                        session.getHologram().setText(session.streamText.toString());
                    } else {
                        session.getHologram().despawn();
                    }
                    refreshToggleRow.run();
                })
                .build();

        modelRef[0] = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(modelStack(session)))
                .addClickHandler((it, click) -> {
                    int i = 0;
                    for (; i < MODELS.length; i++) {
                        if (MODELS[i].equals(session.model)) break;
                    }
                    session.model = MODELS[(i + 1) % MODELS.length];
                    player.sendMessage("§7Model: §f" + session.model);
                    refreshToggleRow.run();
                })
                .build();

        planRef[0] = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(planStack(session)))
                .addClickHandler((it, click) -> {
                    session.planMode = !session.planMode;
                    refreshToggleRow.run();
                })
                .build();

        CustomItem sendBtn = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(labeled(Material.ARROW, "Send", "Open compose")))
                .addClickHandler((it, click) -> PromptInput.openAnvil(session))
                .build();

        CustomItem stopBtn = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(labeled(Material.BARRIER, "Stop", "Cancel run")))
                .addClickHandler((it, click) -> {
                    session.getBridge()
                            .cancel(
                                    player.getUniqueId().toString(),
                                    session.cloudAgentId.isEmpty()
                                            ? "na"
                                            : session.cloudAgentId,
                                    session.lastRunId.isEmpty() ? "na" : session.lastRunId,
                                    plugin.getBridgeMode());
                    player.sendMessage("§7Cancel requested.");
                })
                .build();

        CustomItem planBtnRef = planRef[0];
        CustomItem modelBtnRef = modelRef[0];
        CustomItem holoBtnRef = holoRef[0];

        CustomItem connectBtnRef = CustomItem.builder()
                .setItemProvider(pl -> new ItemWrapper(connectStack(session)))
                .addClickHandler((it, click) -> ApiKeyInput.open(session))
                .build();

        Gui gui = Gui.builder()
                .setStructure(
                        "#########",
                        "#LssssR##",
                        "#LssssR##",
                        "#LssssR##",
                        "#LttttR##",
                        "#cpPm>^x#")
                .addIngredient('#', border)
                .addIngredient('L', leftItem)
                .addIngredient('s', streamItem)
                .addIngredient('t', toolItem)
                .addIngredient('R', rightItem)
                .addIngredient('c', connectBtnRef)
                .addIngredient('p', promptBtn)
                .addIngredient('P', planBtnRef)
                .addIngredient('m', modelBtnRef)
                .addIngredient('>', sendBtn)
                .addIngredient('^', holoBtnRef)
                .addIngredient('x', stopBtn)
                .build();

        CursorMenu menu = new CursorMenu(
                session, streamItem, toolItem, planBtnRef, modelBtnRef, holoBtnRef, connectBtnRef, gui);
        session.setActiveMenu(menu);

        Window.mergedBuilder()
                .setGui(gui)
                .setTitle("cursorcraft")
                .addCloseHandler((Reason reason) -> {
                    session.setActiveMenu(null);
                    session.getHologram().despawn();
                })
                .open(player);

        return menu;
    }

    private static ItemStack labeled(Material mat, String name, String lore) {
        ItemStack s = new ItemStack(mat);
        ItemMeta m = s.getItemMeta();
        m.displayName(Component.text(name, NamedTextColor.WHITE));
        m.lore(List.of(Component.text(lore, NamedTextColor.DARK_GRAY)));
        s.setItemMeta(m);
        return s;
    }

    private static ItemStack modelStack(PlayerSession session) {
        return labeled(Material.ENDER_EYE, "Model", session.model);
    }

    private static ItemStack connectStack(PlayerSession session) {
        Material mat = session.sidecarKeyConfigured ? Material.LIME_DYE : Material.ORANGE_DYE;
        String lore = session.sidecarKeyConfigured ? "API key OK on agent" : "Paste key (saved on agent)";
        if (session.isApiKeyValidationPending()) {
            mat = Material.YELLOW_DYE;
            lore = "Validating key...";
        }
        return labeled(mat, "Connect", lore);
    }

    private static ItemStack sidebarStack(PlayerSession session) {
        ItemStack s = new ItemStack(Material.BOOK);
        ItemMeta m = s.getItemMeta();
        m.displayName(Component.text("Projects", NamedTextColor.AQUA));
        m.lore(List.of(
                Component.text("Plan: " + (session.planMode ? "on" : "off"), NamedTextColor.GRAY),
                Component.text("Click: compose", NamedTextColor.DARK_GRAY)));
        s.setItemMeta(m);
        return s;
    }

    private static ItemStack gitStack(PlayerSession session) {
        ItemStack s = new ItemStack(Material.PAPER);
        ItemMeta m = s.getItemMeta();
        m.displayName(Component.text("Local / cloud", NamedTextColor.GOLD));
        m.lore(List.of(
                Component.text("Run: " + orDash(session.lastRunId), NamedTextColor.GRAY),
                Component.text("Agent: " + orDash(session.cloudAgentId), NamedTextColor.GRAY)));
        s.setItemMeta(m);
        return s;
    }

    private static ItemStack holoStack(PlayerSession session) {
        return labeled(
                session.hologramVisible ? Material.SPECTRAL_ARROW : Material.ARROW,
                "Hologram",
                session.hologramVisible ? "on" : "off");
    }

    private static ItemStack planStack(PlayerSession session) {
        return labeled(
                session.planMode ? Material.LIGHT_BLUE_CONCRETE : Material.LIGHT_GRAY_CONCRETE,
                "Plan mode",
                session.planMode ? "on" : "off");
    }

    private static String orDash(String s) {
        return s == null || s.isEmpty() ? "—" : s;
    }

    private static ItemStack streamStack(PlayerSession session) {
        ItemStack book = new ItemStack(Material.WRITABLE_BOOK);
        ItemMeta meta = book.getItemMeta();
        String body =
                session.streamText.length() > 0
                        ? session.streamText.substring(Math.max(0, session.streamText.length() - 280))
                        : "…";
        meta.displayName(Component.text("Stream", NamedTextColor.GREEN));
        meta.lore(List.of(Component.text(body, NamedTextColor.GRAY)));
        book.setItemMeta(meta);
        return book;
    }

    private static ItemStack toolStack(PlayerSession session) {
        ItemStack pick = new ItemStack(Material.IRON_PICKAXE);
        ItemMeta meta = pick.getItemMeta();
        meta.displayName(Component.text("Tools", NamedTextColor.YELLOW));
        if (session.toolLines.isEmpty()) {
            meta.lore(List.of(Component.text("—", NamedTextColor.DARK_GRAY)));
        } else {
            meta.lore(session.toolLines.stream()
                    .map(l -> Component.text(l, NamedTextColor.GRAY))
                    .toList());
        }
        pick.setItemMeta(meta);
        return pick;
    }

    public void scheduleRefresh() {
        if (refreshTask != null) return;
        refreshTask = Bukkit.getScheduler()
                .runTaskLater(session.getPlugin(), () -> {
                    refreshTask = null;
                    streamItem.notifyWindows();
                    toolItem.notifyWindows();
                    planBtn.notifyWindows();
                    modelBtn.notifyWindows();
                    holoBtn.notifyWindows();
                    connectBtn.notifyWindows();
                }, 2L);
    }

    public Gui getGui() {
        return gui;
    }
}
