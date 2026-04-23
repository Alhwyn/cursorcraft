package com.cursorcraft;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import xyz.xenondevs.invui.gui.Gui;
import xyz.xenondevs.invui.item.ConstItem;
import xyz.xenondevs.invui.item.ItemWrapper;
import xyz.xenondevs.invui.window.AnvilWindow;

/** InvUI anvil rename → bridge send. */
public final class PromptInput {

    private PromptInput() {}

    public static void openAnvil(PlayerSession session) {
        Player player = session.getPlayer();
        CursorCraftPlugin plugin = session.getPlugin();

        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ConstItem border = new ConstItem(new ItemWrapper(pane));
        Gui upper = Gui.builder()
                .setStructure("#########")
                .addIngredient('#', border)
                .build();

        AnvilWindow.builder()
                .setUpperGui(upper)
                .setTitle("cursorcraft — prompt")
                .addRenameHandler(text -> {
                    if (text == null || text.isBlank()) return;
                    session.streamText.setLength(0);
                    session.toolLines.clear();
                    String body = session.planMode ? "[Plan mode]\n" + text.trim() : text.trim();
                    session.getBridge()
                            .sendPrompt(
                                    player.getUniqueId().toString(),
                                    body,
                                    plugin.getBridgeMode(),
                                    session.model,
                                    null,
                                    null);
                    player.sendMessage("§7Sent to agent…");
                    CursorMenu menu = session.getActiveMenu();
                    if (menu != null) menu.scheduleRefresh();
                })
                .open(player);
    }
}
