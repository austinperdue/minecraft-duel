package com.austinperdue.duel.kit;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * =========================================================================
 *  KitRegistry (static registry)
 * -------------------------------------------------------------------------
 *  Responsibilities
 *   • Central in-memory registry mapping kit id → {@link Kit}.
 *   • Provides read-only views for menus and lookups for duels.
 *
 *  Notes
 *   • Uses insertion-ordered {@link LinkedHashMap} for stable menu listing.
 *   • Not thread-safe; should be accessed from main server thread only.
 * =========================================================================
 */

public final class KitRegistry {
    private static final Map<String, Kit> BY_ID = new LinkedHashMap<>();

    private KitRegistry() {
        // static holder class — no instances
    }

    /**
     * Registers a kit under its lowercase id, overriding any previous mapping.
     */
    public static void register(Kit kit) {
        BY_ID.put(kit.id().toLowerCase(Locale.ROOT), kit);
    }

    /**
     * Returns an unmodifiable view of all registered kits in insertion order.
     */
    public static Collection<Kit> all() {
        return Collections.unmodifiableCollection(BY_ID.values());
    }

    /**
     * Returns the kit for the given id, or null if none exists.
     */
    public static Kit byId(String id) {
        return id == null ? null : BY_ID.get(id.toLowerCase(Locale.ROOT));
    }
}
