package com.austinperdue.duel.arena;

import org.bukkit.Location;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * =========================================================================
 *  Arena
 * -------------------------------------------------------------------------
 *  Responsibilities
 *   • Represents a duel arena with a display name, icon, and a list of spawn
 *     locations. An arena is considered "playable" when it has ≥ 2 spawns.
 *
 *  Interactions
 *   • Persisted to disk via {@link ArenaStore}.
 *   • Managed in memory by {@link ArenaManager}.
 *   • Read by menus and duel logic to place players at spawn points.
 *
 *  Notes
 *   • The {@code name} keeps its original case for display, while keys
 *     in {@link ArenaManager} are normalized to lowercase.
 * =========================================================================
 */
public final class Arena {
    /** Display name as shown to players (keeps original case). */
    private final String name;

    /** Ordered list of spawn locations (must be in the same world). */
    private final List<Location> spawns = new ArrayList<>();

    /** Icon used when displaying this arena in menus. */
    private Material icon = Material.STONE;

    /**
     * Creates an arena with a default icon.
     * @param name display name shown to players
     */
    public Arena(String name) { this.name = name; }

    /**
     * Creates an arena with a specific icon.
     * @param name display name shown to players
     * @param icon menu icon (falls back to STONE if null)
     */
    public Arena(String name, Material icon) { this.name = name; if (icon != null) this.icon = icon; }

    /** @return the display name (original case preserved) */
    public String name() { return name; }

    /**
     * @return an unmodifiable view of all spawn locations for this arena.
     *         Callers cannot modify the returned list.
     */
    public List<Location> spawns() { return Collections.unmodifiableList(spawns); }

    /**
     * Adds a spawn point to this arena.
     * Expect the caller to pass a cloned {@link Location} if they intend to
     * modify the original later (callers typically pass {@code loc.clone()}).
     *
     * @param loc location to add (world must be non-null)
     */
    public void addSpawn(Location loc) { spawns.add(loc); }

    /** Removes all spawn points from this arena. */
    public void clearSpawns() { spawns.clear(); }

    /** @return number of configured spawn points */
    public int spawnCount() { return spawns.size(); }

    /** @return icon used in menus */
    public Material icon() { return icon; }

    /**
     * Sets the menu icon (no-op if {@code icon} is null).
     * @param icon new icon
     */
    public void icon(Material icon) { if (icon != null) this.icon = icon; }
}
