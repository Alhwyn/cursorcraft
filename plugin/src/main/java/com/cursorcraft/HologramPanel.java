package com.cursorcraft;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;

/** Floating TextDisplay + Interaction in front of the player. */
public final class HologramPanel {

    private final Player player;
    private final StringBuilder buffer = new StringBuilder();
    private @Nullable TextDisplay textDisplay;
    private @Nullable Interaction hitbox;

    public HologramPanel(Player player) {
        this.player = player;
    }

    public void spawn() {
        despawn();
        Location eye = player.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Location at = eye.clone().add(dir.clone().multiply(2.2));
        at.setYaw(eye.getYaw() + 180);
        at.setPitch(0);

        textDisplay = player.getWorld().spawn(at, TextDisplay.class, td -> {
            td.text(Component.text(buffer.toString(), NamedTextColor.WHITE));
            td.setBillboard(Display.Billboard.FIXED);
            td.setBackgroundColor(Color.fromARGB(180, 20, 20, 20));
            td.setSeeThrough(false);
            td.setViewRange(32f);
        });

        Location hitLoc = at.clone().add(0, 1.0, 0);
        hitbox = player.getWorld().spawn(hitLoc, Interaction.class, in -> {
            in.setInteractionWidth(2.8f);
            in.setInteractionHeight(3.2f);
            in.setResponsive(true);
        });
    }

    public void setText(String text) {
        buffer.setLength(0);
        buffer.append(text);
        push();
    }

    public void appendDelta(String delta) {
        buffer.append(delta);
        push();
    }

    private void push() {
        if (textDisplay == null || !textDisplay.isValid()) return;
        String clipped =
                buffer.length() > 800 ? buffer.substring(buffer.length() - 800) : buffer.toString();
        textDisplay.text(Component.text(clipped, NamedTextColor.WHITE));
    }

    public void despawn() {
        buffer.setLength(0);
        if (textDisplay != null) {
            textDisplay.remove();
            textDisplay = null;
        }
        if (hitbox != null) {
            hitbox.remove();
            hitbox = null;
        }
    }

    public @Nullable Entity getHitbox() {
        return hitbox;
    }
}
