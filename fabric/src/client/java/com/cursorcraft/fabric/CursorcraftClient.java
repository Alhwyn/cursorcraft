package com.cursorcraft.fabric;

import com.cursorcraft.fabric.ui.Cursor3Screen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public final class CursorcraftClient implements ClientModInitializer {

    private static final KeyMapping.Category CURSORCRAFT_CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("cursorcraft", "general"));

    public static KeyMapping OPEN_KEY;

    @Override
    public void onInitializeClient() {
        CursorcraftConfig.load();
        SidecarLauncher.ensureAsync();

        OPEN_KEY = KeyMappingHelper.registerKeyMapping(
                new KeyMapping(
                        "key.cursorcraft.open",
                        InputConstants.Type.KEYSYM,
                        GLFW.GLFW_KEY_GRAVE_ACCENT,
                        CURSORCRAFT_CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (OPEN_KEY.consumeClick()) {
                if (client.screen instanceof Cursor3Screen) {
                    client.setScreen(null);
                } else {
                    client.setScreen(new Cursor3Screen());
                }
            }
        });
    }
}
