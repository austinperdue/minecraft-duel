package com.austinperdue.duel.kit;

import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;

/**
 * =========================================================================
 *  Kit (interface)
 * -------------------------------------------------------------------------
 *  Represents a loadout a player receives at the start of a duel.
 *
 *  Responsibilities
 *   • Provide a stable id used for persistence/menus.
 *   • Provide a display name for UI.
 *   • Provide an icon for menu representation.
 *   • Apply its items/effects to a player when a duel begins.
 *
 *  Interactions
 *   • Registered centrally in {@link KitRegistry}.
 *   • Queried by menus and by {@code DuelManager} to equip players.
 * =========================================================================
 */
public interface Kit {
    /**
     * Stable identifier for the kit (e.g., "classic", "archer").
     * Keep lowercase/alphanumeric for simplicity.
     */
    String id();

    /**
     * UI label shown in menus (may contain color/formatting).
     */
    Component displayName();

    /**
     * Icon shown in the kit selection menu.
     */
    ItemStack icon();

    /**
     * Applies the kit to a player (inventory/armor/effects/etc).
     * The caller is responsible for snapshotting the player's original state.
     *
     * @param player player to equip
     */
    void apply(Player player);
}
