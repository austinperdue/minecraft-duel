package com.austinperdue.duel.arena;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.Material;

import java.io.IOException;
import java.util.*;

/**
 * =========================================================================
 *  ArenaManager (in-memory arena registry)
 * -------------------------------------------------------------------------
 *  Responsibilities
 *   • Holds all loaded arenas in memory keyed by a lowercase name.
 *   • Exposes CRUD helpers used by commands/UIs.
 *   • Persists to disk through {@link ArenaStore}.
 *
 *  Interactions
 *   • Used by {@code DuelPlugin} during startup/shutdown.
 *   • Queried by menus for listing and by duel logic to fetch chosen arenas.
 *
 *  Notes
 *   • All keys are normalized using {@link #normalize(String)} (lowercase).
 *   • "Playable" currently means "has at least 2 spawn points".
 * =========================================================================
 */
public final class ArenaManager {
    private static final int MIN_SPAWNS = 2;

    private final ArenaStore store;

    /** key (lowercase name) → arena */
    private final Map<String, Arena> byKey = new LinkedHashMap<>(); // key = lowercased name

    /**
     * @param plugin owning plugin for file IO location
     */
    public ArenaManager(Plugin plugin) {
        this.store = new ArenaStore(plugin);
    }

    /**
     * Loads arenas from disk, replacing any current in-memory state.
     */
    public void load() {
        byKey.clear();
        byKey.putAll(store.load());
    }

    /**
     * Saves the current in-memory arenas to disk, swallowing IO errors.
     * Intended for shutdown or low-stakes persistence points.
     */
    public void saveQuiet() {
        try { store.save(byKey); } catch (IOException ignored) { /* Intentionally ignored; caller opted into best-effort save. */ }
    }

    /**
     * Creates a new arena if the key does not already exist.
     *
     * @param name display name (key is derived by lowercasing this value)
     * @param icon optional icon (STONE if null)
     * @return true if created, false if a same-key arena already exists
     */
    public boolean create(String name, Material icon) {
        String key = normalize(name);
        if (byKey.containsKey(key)) return false;
        byKey.put(key, new Arena(name, icon));
        saveQuiet();
        return true;
    }

    /**
     * Removes an arena by name (case-insensitive).
     *
     * @param name any-cased name
     * @return true if removed, false if not found
     */
    public boolean remove(String name) {
        String key = normalize(name);
        if (byKey.remove(key) == null) return false;
        saveQuiet();
        return true;
    }

    /**
     * Adds a spawn point to the named arena.
     *
     * @param name case-insensitive arena name
     * @param loc  location to add (will be cloned by caller before passing)
     * @return true if added, false if no such arena exists
     */
    public boolean addSpawn(String name, Location loc) {
        Arena a = get(name);
        if (a == null) return false;
        a.addSpawn(loc.clone());
        saveQuiet();
        return true;
    }

    /**
     * Looks up an arena by case-insensitive name.
     *
     * @param name any-cased name
     * @return arena or null if not found
     */
    public Arena get(String name) {
        return name == null ? null : byKey.get(normalize(name));
    }

    /**
     * @return read-only view of all arenas (in insertion order)
     */
    public Collection<Arena> all() { return Collections.unmodifiableCollection(byKey.values()); }

    /**
     * Sends a compact list of arenas to a player (chat helper).
     */
    public void sendList(Player to) {
        if (byKey.isEmpty()) {
            to.sendMessage("§7No arenas yet. Create one with §a/duel arena create <name>");
            return;
        }
        to.sendMessage("§aActive arenas (" + byKey.size() + "):");
        for (Arena a : byKey.values()) {
            to.sendMessage(" §7• §f" + a.name() + " §7(" + a.spawnCount() + " spawns) ");
        }
    }

    /**
     * @return arenas with at least {@link #MIN_SPAWNS} spawn points.
     */
    public List<Arena> playable() {
        List<Arena> out = new ArrayList<>();
        for (Arena a : byKey.values()) if (a.spawnCount() >= MIN_SPAWNS) out.add(a);
        return out;
    }

    // ---------------------------------------------------------
    // Internal helpers
    // ---------------------------------------------------------

    /** Normalizes a name to its key form (lowercase, Locale.ROOT). */
    private static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
