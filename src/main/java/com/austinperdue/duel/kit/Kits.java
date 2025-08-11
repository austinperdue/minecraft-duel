package com.austinperdue.duel.kit;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;


/**
 * =========================================================================
 *  Kits (bootstrap)
 * -------------------------------------------------------------------------
 *  Responsibilities
 *   • Defines and registers built-in kits during plugin startup.
 *   • Provides small helper methods to build simple kits/icons.
 *
 *  Interactions
 *   • Called once in the plugin's onEnable() via {@link #bootstrapDefaults()}.
 *   • Registers into {@link KitRegistry}.
 * =========================================================================
 */
public final class Kits {

    private Kits() {
        // static utility class — no instances
    }

    /**
     * Registers a small set of built-in kits.
     * Keep these conservative; servers can add their own via code or config.
     */
    public static void bootstrapDefaults() {

        // --- Classic (balanced starter kit) ---
        KitRegistry.register(new Kit() {
            @Override public String id() { return "classic"; }

            @Override public Component displayName() {
                return Component.text("Classic", NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false);
            }

            @Override public ItemStack icon() { return Kits.icon(Material.IRON_CHESTPLATE); }

            /**
             * Equips the player with basic iron armor, diamond sword, and a bow with Infinity.
             * Inventory must have exactly one arrow present for Infinity to function.
             */
            @Override public void apply(Player p) {
                PlayerInventory inv = p.getInventory();
                inv.clear();

                // Armor (iron, no enchants)
                inv.setHelmet(new ItemStack(Material.IRON_HELMET));
                inv.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
                inv.setLeggings(new ItemStack(Material.IRON_LEGGINGS));
                inv.setBoots(new ItemStack(Material.IRON_BOOTS));

                // Hotbar: sword + bow (Infinity)
                ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
                ItemStack bow   = new ItemStack(Material.BOW);
                ItemMeta bm = bow.getItemMeta();
                bm.addEnchant(Enchantment.INFINITY, 1, false);
                bow.setItemMeta(bm);

                inv.setItem(0, sword);
                inv.setItemInOffHand(new ItemStack(Material.SHIELD));
                inv.setItem(1, bow);
                inv.setItem(8, new ItemStack(Material.ARROW, 1)); // Infinity needs one arrow present
            }
        });

        // --- Sample stubs (kept simple/empty for now) ---
        KitRegistry.register(simple(
                "archer",
                Component.text("Archer", NamedTextColor.GREEN),
                icon(Material.LIME_WOOL)
                // Idea for future: leather armor, bow (Infinity + Unbreaking), 1 arrow
        ));

        KitRegistry.register(simple(
                "warrior",
                Component.text("Warrior", NamedTextColor.GRAY),
                icon(Material.IRON_BLOCK)
                // Idea for future: iron sword/armor + shield
        ));

        KitRegistry.register(simple(
                "netherite",
                Component.text("Netherite Bruiser", NamedTextColor.LIGHT_PURPLE),
                icon(Material.NETHERITE_BLOCK)
                // Idea for future: netherite gear with light enchants
        ));
    }

    /**
     * Builds a simple kit with a name/icon and a no-op {@link Kit#apply(Player)} for now.
     */
    private static Kit simple(String id, Component name, ItemStack icon) {
        return new Kit() {
            public String id() { return id; }
            public Component displayName() { return name; }
            public ItemStack icon() { return icon; }
            public void apply(Player p) {}
        };
    }

    /**
     * Builds a clean icon with hidden attributes/enchants so it looks nice in menus.
     */
    private static ItemStack icon(Material mat) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        return it;
    }
}
