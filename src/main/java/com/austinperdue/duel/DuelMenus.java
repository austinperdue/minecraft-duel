package com.austinperdue.duel;

import com.austinperdue.duel.arena.Arena;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;
import org.bukkit.persistence.PersistentDataType;
import com.austinperdue.duel.kit.Kit;
import com.austinperdue.duel.kit.KitRegistry;
import com.austinperdue.duel.arena.ArenaManager;

/**
 * #############################################################
 * # DuelMenus                                                  #
 * #############################################################
 * GUI builder/handler for all duel-related menus:
 *  - Challenge menu: choose a target player to duel.
 *  - Accept menu: review & accept an incoming duel request.
 *  - Kit selection menu: choose a kit before sending a request.
 *  - Arena selection menu: choose an arena (or Random) for the duel.
 *
 * Interactions:
 *  - Uses {@link DuelManager} to send requests and accept them.
 *  - Uses {@link KitRegistry} for available kits.
 *  - Uses {@link ArenaManager} to list/get arenas.
 *
 * Lifecycle:
 *  - {@link #init(DuelManager, Plugin, ArenaManager)} is called from onEnable to wire static refs/keys.
 *  - This class is registered as a Bukkit {@link Listener} to handle inventory clicks inside our menus.
 *
 * Implementation notes:
 *  - We store selected kit/arena IDs on item meta via PDC (persistent data container) using {@link #KEY_KIT}/{@link #KEY_ARENA}.
 *  - Barrier items act as "Close" or "Back" depending on the menu.
 *  - We keep titles as {@link Component} constants and compare them to detect which menu is open.
 */
public final class DuelMenus implements Listener {

    private static DuelManager duelManager; // Set in init() onEnable

    private static Plugin plugin;
    private static NamespacedKey KEY_KIT;

    // Arenas
    private static NamespacedKey KEY_ARENA;
    private static ArenaManager arenaManager;

    /**
     * Wires static collaborators and creates namespaced keys for PDC tags.
     * Must be called once during plugin enable before any menu opens.
     */
    static void init(DuelManager manager, Plugin pl, ArenaManager arenas) {
        duelManager = manager;
        plugin = pl;
        arenaManager = arenas;
        KEY_KIT = new NamespacedKey(pl, "duel_kit");
        KEY_ARENA = new NamespacedKey(pl, "duel_arena");

    }

    // Menu titles (adventure components, not raw strings)
    private static final Component TITLE_CHALLENGE = Component.text("Choose an opponent");
    private static final Component TITLE_ACCEPT    = Component.text("Accept a duel");
    private static final Component TITLE_KIT       = Component.text("Choose a kit");
    private static final Component TITLE_ARENA     = Component.text("Choose an arena");

    /**
     * Simple holder used to retain context (challenger/target) in the Kit menu inventory.
     * We don't use {@link InventoryHolder#getInventory()} for anything, so it returns null.
     */
    private static final class KitMenuHolder implements org.bukkit.inventory.InventoryHolder {
        final UUID challenger;
        final UUID target;
        KitMenuHolder(UUID ch, UUID t) { this.challenger = ch; this.target = t; }
        @Override public Inventory getInventory() { return null; } // unused
    }

    /**
     * Opens the first step: a list of online players (excluding the viewer).
     * Selecting a player advances to the kit selection menu.
     */
    public static void openChallengeMenu(Player viewer) {
        // small chest (1 row = 9) or 2 rows if many players
        int count = Math.max(1, (int) Bukkit.getOnlinePlayers().stream().filter(p -> !p.equals(viewer)).count());
        int rows = Math.min(2, (int) Math.ceil((count + 1) / 9.0)); // +1 for close button
        int size = Math.max(9, rows * 9);

        Inventory inv = Bukkit.createInventory(viewer, size, TITLE_CHALLENGE);

        int slot = 0;
        for (Player target : Bukkit.getOnlinePlayers()) {
            if (target.equals(viewer)) continue;

            // Player heads for easy identification
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(target);
            meta.displayName(Component.text(target.getName(), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));

            List<Component> lore = new ArrayList<>();
            lore.add(Component.text("Click to challenge", NamedTextColor.GRAY));
            meta.lore(lore);
            head.setItemMeta(meta);

            inv.setItem(slot++, head);
            if (slot >= size - 1) break; // leave last slot for close
        }

        // Close button
        ItemStack close = new ItemStack(Material.BARRIER);
        ItemMeta cm = close.getItemMeta();
        cm.displayName(Component.text("Close", NamedTextColor.RED));
        close.setItemMeta(cm);
        inv.setItem(size - 1, close);

        viewer.openInventory(inv);
    }

    /**
     * Opens the accept screen for the given target player, showing who challenged them
     * plus the kit/arena selected by the requester. Clicking a head accepts the duel.
     */
    public static void openAcceptMenu(Player viewer) {
        List<Player> requesters = duelManager.getPendingRequesterPlayers(viewer.getUniqueId());
        int count = Math.max(1, requesters.size()); // at least one slot
        int rows = 1; // 1 row is enough for now
        int size = Math.max(9, rows * 9);

        // Resolve the pending kit/arena associated with this viewer's current invite
        String kitId = duelManager.getPendingKitId(viewer.getUniqueId());
        String arenaKey = duelManager.getPendingArenaKey(viewer.getUniqueId());
        Kit kit = KitRegistry.byId(kitId);
        Arena arena = arenaKey == null ? null : arenaManager.get(arenaKey);

        Inventory inv = Bukkit.createInventory(viewer, size, TITLE_ACCEPT);

        int slot = 0;
        for (Player requester : requesters) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(requester);
            meta.displayName(Component.text(requester.getName(), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();

            // Lore shows chosen kit/arena (or "Unknown" if no longer available)
            meta.lore(List.of(
                    Component.text("Kit: ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                            .append(com.austinperdue.duel.kit.KitRegistry.byId(kitId) != null
                                    ? com.austinperdue.duel.kit.KitRegistry.byId(kitId).displayName().decoration(TextDecoration.ITALIC, false)
                                    : Component.text("Unknown", NamedTextColor.RED)),
                    Component.text("Arena: ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                            .append(arena != null ? Component.text(arena.name(), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false)
                                    : Component.text("Unknown", NamedTextColor.RED)),
                    Component.text("Click to accept", NamedTextColor.GRAY)

            ));
            head.setItemMeta(meta);
            inv.setItem(slot++, head);
            if (slot >= size - 1) break; // keep last for close
        }

        // Close button
        ItemStack close = new ItemStack(Material.BARRIER);
        ItemMeta cm = close.getItemMeta();
        cm.displayName(Component.text("Close", NamedTextColor.RED));
        close.setItemMeta(cm);
        inv.setItem(size - 1, close);

        viewer.openInventory(inv);
    }

    /**
     * Re-draws the accept menu in-place if the viewer currently has it open.
     * Useful when a pending request expires/cancels or changes while open.
     */
    public static void refreshAcceptMenu(Player viewer) {
        if (viewer.getOpenInventory() == null) return;
        if (!TITLE_ACCEPT.equals(viewer.getOpenInventory().title())) return;

        Inventory inv = viewer.getOpenInventory().getTopInventory();
        inv.clear();

        // kits
        String kitId = duelManager.getPendingKitId(viewer.getUniqueId());
        String arenaKey = duelManager.getPendingArenaKey(viewer.getUniqueId());
        Kit kit = KitRegistry.byId(kitId);
        Arena arena = arenaKey == null ? null : arenaManager.get(arenaKey);

        List<Player> requesters = duelManager.getPendingRequesterPlayers(viewer.getUniqueId());
        int slot = 0;
        for (Player requester : requesters) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(requester);
            meta.displayName(Component.text(requester.getName(), NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            // lore
            meta.lore(List.of(
                    Component.text("Kit: ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                            .append(com.austinperdue.duel.kit.KitRegistry.byId(kitId) != null
                                    ? com.austinperdue.duel.kit.KitRegistry.byId(kitId).displayName().decoration(TextDecoration.ITALIC, false)
                                    : Component.text("Unknown", NamedTextColor.RED)),
                    Component.text("Arena: ", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)
                            .append(arena != null ? Component.text(arena.name(), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false)
                                    : Component.text("Unknown", NamedTextColor.RED)),
                    Component.text("Click to accept", NamedTextColor.GRAY)
            ));
            head.setItemMeta(meta);

            if (slot < inv.getSize() - 1) {
                inv.setItem(slot++, head);
            } else break;
        }

        // Close button back in the last slot
        ItemStack close = new ItemStack(Material.BARRIER);
        ItemMeta cm = close.getItemMeta();
        cm.displayName(Component.text("Close", NamedTextColor.RED));
        close.setItemMeta(cm);
        inv.setItem(inv.getSize() - 1, close);

        viewer.updateInventory(); // nudge client
    }

    /**
     * Opens the kit selection menu for a challenger/target pair.
     * After choosing a kit, we advance to the arena selection step.
     */
    public static void openKitMenu(Player challenger, Player target) {
        int count = Math.max(1, KitRegistry.all().size());
        int rows = (int) Math.ceil(count / 9.0);
        rows = Math.max(1, Math.min(rows, 3)); // up to 3 rows for now
        int size = Math.max(9, rows * 9);

        Inventory inv = Bukkit.createInventory(new KitMenuHolder(challenger.getUniqueId(), target.getUniqueId()), size, TITLE_KIT);

        int slot = 0;
        for (Kit k : KitRegistry.all()) {
            ItemStack icon = k.icon().clone();
            ItemMeta meta = icon.getItemMeta();
            meta.displayName(k.displayName().decoration(TextDecoration.ITALIC, false));
            // Stash kit id on the item via PDC so onClick can resolve it later
            meta.getPersistentDataContainer().set(KEY_KIT, PersistentDataType.STRING, k.id());
            meta.lore(List.of(
                    Component.text("Click to duel with this kit", NamedTextColor.GRAY)
            ));
            icon.setItemMeta(meta);
            if (slot < size - 1) inv.setItem(slot++, icon);
        }

        // Close button
        ItemStack close = new ItemStack(Material.BARRIER);
        ItemMeta cm = close.getItemMeta();
        cm.displayName(Component.text("Back", NamedTextColor.RED));
        close.setItemMeta(cm);
        inv.setItem(size - 1, close);

        challenger.openInventory(inv);
    }

    /**
     * Single handler for all our menu clicks. It branches by:
     *  - Kit menu (holder = {@link KitMenuHolder}, title = TITLE_KIT)
     *  - Arena menu (holder = {@link ArenaMenuHolder}, title = TITLE_ARENA)
     *  - Challenge / Accept menus (title = TITLE_CHALLENGE / TITLE_ACCEPT)
     */
    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player viewer)) return;

        // --------------------------
        // Kit menu (choose a kit)
        // --------------------------
        if (e.getInventory().getHolder() instanceof KitMenuHolder holder && TITLE_KIT.equals(e.getView().title())) {
            e.setCancelled(true);
            ItemStack clicked = e.getCurrentItem();
            if (clicked == null || clicked.getType() == Material.AIR) return;

            if (clicked.getType() == Material.BARRIER) {
                // go back to player list
                openChallengeMenu(viewer);
                return;
            }

            // Resolve selected kit id from the PDC on the clicked icon
            String kitId = null;
            ItemMeta im = clicked.getItemMeta();
            if (im != null && im.getPersistentDataContainer().has(KEY_KIT, PersistentDataType.STRING)) {
                kitId = im.getPersistentDataContainer().get(KEY_KIT, PersistentDataType.STRING);
            }
            if (kitId == null) return;

            Player target = Bukkit.getPlayer(holder.target);
            if (target == null) {
                viewer.sendMessage("§cThat player is no longer online.");
                viewer.closeInventory();
                return;
            }

            com.austinperdue.duel.kit.Kit kit = com.austinperdue.duel.kit.KitRegistry.byId(kitId);
            if (kit == null) {
                viewer.sendMessage("§cThat kit is no longer available.");
                viewer.closeInventory();
                return;
            }

            // Advance to arena selection
            openArenaMenu(viewer, target, kit);
            return;
        }

        // -----------------------------
        // Arena menu (choose an arena)
        // -----------------------------
        if (e.getInventory().getHolder() instanceof ArenaMenuHolder holder && TITLE_ARENA.equals(e.getView().title())) {
            e.setCancelled(true);
            ItemStack clicked = e.getCurrentItem();
            if (clicked == null || clicked.getType() == Material.AIR) return;

            if (clicked.getType() == Material.BARRIER) {
                // back to kit menu (reselect kit)
                Player target = Bukkit.getPlayer(holder.target);
                if (target != null) openKitMenu(viewer, target);
                return;
            }

            // Resolve arena key from PDC
            ItemMeta im = clicked.getItemMeta();
            if (im == null || !im.getPersistentDataContainer().has(KEY_ARENA, org.bukkit.persistence.PersistentDataType.STRING)) return;

            String arenaKey = im.getPersistentDataContainer().get(KEY_ARENA, org.bukkit.persistence.PersistentDataType.STRING);
            Kit kit = KitRegistry.byId(holder.kitId);
            if (kit == null) {
                viewer.sendMessage("§cThat kit is no longer available.");
                viewer.closeInventory(); return;
            }

            java.util.List<Arena> valids = arenaManager.playable();
            if (valids.isEmpty()) {
                viewer.sendMessage("§cNo playable arenas (need at least 2 spawns).");
                viewer.closeInventory(); return;
            }

            Arena arena;
            if ("__RANDOM__".equals(arenaKey)) {
                arena = valids.get(new java.util.Random().nextInt(valids.size()));
            } else {
                arena = arenaManager.get(arenaKey);
                if (arena == null || arena.spawnCount() < 2) {
                    viewer.sendMessage("§cThat arena is no longer playable.");
                    viewer.closeInventory(); return;
                }
            }

            Player target = Bukkit.getPlayer(holder.target);
            if (target == null) {
                viewer.sendMessage("§cThat player is no longer online.");
                viewer.closeInventory(); return;
            }

            // Send the actual duel request; if successful, close the menu.
            if (duelManager.sendRequest(viewer, target, kit, arena)) {
                viewer.closeInventory();
            }
            return;
        }

        // ------------------------------------------------
        // Challenge/Accept menus (player heads & barrier)
        // ------------------------------------------------
        Component title = e.getView().title();
        boolean isChallenge = TITLE_CHALLENGE.equals(title);
        boolean isAccept    = TITLE_ACCEPT.equals(title);
        if (!isChallenge && !isAccept) return;

        e.setCancelled(true);

        ItemStack clicked = e.getCurrentItem();
        if (clicked == null || clicked.getType() == Material.AIR) return;

        if (clicked.getType() == Material.BARRIER) {
            viewer.closeInventory();
            return;
        }

        if (clicked.getType() == Material.PLAYER_HEAD) {
            ItemMeta im = clicked.getItemMeta();
            if (!(im instanceof SkullMeta sm)) return;

            Player other = sm.getOwningPlayer() != null
                    ? Bukkit.getPlayer(sm.getOwningPlayer().getUniqueId())
                    : null;

            if (other == null) {
                viewer.sendMessage("§cThat player is no longer online.");
                viewer.closeInventory();
                return;
            }
            if (other.equals(viewer)) {
                viewer.sendMessage("§cYou can’t duel yourself.");
                return;
            }

            // Challenge: proceed to pick kit; Accept: confirm the pending invite
            if (isChallenge) {
                openKitMenu(viewer, other);
                return;
            }

            if (isAccept) {
                // Accept the request from 'other' → viewer
                if (duelManager.accept(viewer, other)) {
                    viewer.closeInventory();
                } else {
                    viewer.sendMessage("§cNo pending request from that player.");
                    viewer.closeInventory();
                }
            }
        }
    }

    /**
     * Holder for the arena menu so we can carry (challenger/target/kitId) context.
     */
    private static final class ArenaMenuHolder implements InventoryHolder {
        final UUID challenger;
        final UUID target;
        final String kitId;
        ArenaMenuHolder(UUID ch, UUID t, String kitId) { this.challenger = ch; this.target = t; this.kitId = kitId; }
        @Override public org.bukkit.inventory.Inventory getInventory() { return null; }
    }

    /**
     * Opens the arena selection screen (including a "Random Arena" option).
     * Stores the chosen arena key in the item PDC for click handling.
     */
    public static void openArenaMenu(Player challenger, Player target, Kit kit) {
        List<Arena> valid = arenaManager.playable(); // only ≥2 spawns
        int count = Math.max(1, valid.size()) + 1; // +1 for Random tile
        int rows = Math.max(1, Math.min(3, (int)Math.ceil((count + 1) / 9.0))); // +1 for back
        int size = Math.max(9, rows * 9);

        Inventory inv = Bukkit.createInventory(
                new ArenaMenuHolder(challenger.getUniqueId(), target.getUniqueId(), kit.id()),
                size, TITLE_ARENA);

        int slot = 0;

        // Random arena first
        ItemStack random = new ItemStack(Material.NETHER_STAR);
        ItemMeta rm = random.getItemMeta();
        rm.displayName(Component.text("Random Arena", NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
        rm.getPersistentDataContainer().set(KEY_ARENA, PersistentDataType.STRING, "__RANDOM__");
        rm.lore(List.of(
                Component.text("Picks a random valid arena", NamedTextColor.GRAY)
        ));
        random.setItemMeta(rm);
        inv.setItem(slot++, random);

        // Then each valid arena
        for (Arena a : valid) {
            ItemStack icon = new ItemStack(a.icon());
            ItemMeta meta = icon.getItemMeta();
            meta.displayName(Component.text(a.name(), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            meta.getPersistentDataContainer().set(KEY_ARENA, PersistentDataType.STRING, a.name().toLowerCase(java.util.Locale.ROOT));
            meta.lore(List.of(
                    Component.text("Spawns: " + a.spawnCount(), NamedTextColor.GRAY)
            ));
            icon.setItemMeta(meta);
            if (slot < size - 1) inv.setItem(slot++, icon);
        }

        // Back to previous screen
        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta bm = back.getItemMeta();
        bm.displayName(Component.text("Back", NamedTextColor.RED));
        back.setItemMeta(bm);
        inv.setItem(size - 1, back);

        challenger.openInventory(inv);
    }
}
