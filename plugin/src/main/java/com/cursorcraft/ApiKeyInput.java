package com.cursorcraft;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import xyz.xenondevs.invui.gui.Gui;
import xyz.xenondevs.invui.item.ConstItem;
import xyz.xenondevs.invui.item.ItemWrapper;
import xyz.xenondevs.invui.window.AnvilWindow;

/** Anvil paste → {@code setApiKey} on sidecar (saved to ~/.config/cursorcraft/apikey after validation). */
public final class ApiKeyInput {

    private ApiKeyInput() {}

    public static void open(PlayerSession session) {
        Player player = session.getPlayer();

        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ConstItem border = new ConstItem(new ItemWrapper(pane));
        Gui upper =
                Gui.builder().setStructure("#########").addIngredient('#', border).build();

        AnvilWindow.builder()
                .setUpperGui(upper)
                .setTitle("cursorcraft — API key")
                .addRenameHandler(text -> {
                    if (text == null || text.isBlank()) return;
                    session.getBridge().sendSetApiKey(text.trim());
                    session.beginApiKeyValidation();
                    player.sendMessage("§7Validating key with Cursor…");
                })
                .open(player);
    }
}
