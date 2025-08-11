package com.austinperdue.duel.arena;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * =========================================================================
 *  ArenaStore (YAML persistence)
 * -------------------------------------------------------------------------
 *  Responsibilities
 *   • Loads arenas from "plugins/<PluginName>/arenas.yml".
 *   • Saves current arenas to the same file.
 *
 *  File format (arenas.yml)
 *  ----------------------------------------------------------------------------
 *  arenas:
 *    <key>:                         # key is lowercased arena name
 *      name: "<Display Name>"       # original-case display name
 *      icon: "STONE"                # Material name
 *      spawns:
 *        - world: "world"
 *          x: 0.0
 *          y: 64.0
 *          z: 0.0
 *          yaw: 180.0
 *          pitch: 0.0
 *
 *  Interactions
 *   • Called by {@link ArenaManager#load()} and {@link ArenaManager#saveQuiet()}.
 * =========================================================================
 */
public final class ArenaStore {
    private final Plugin plugin;
    private final File file;

    /**
     * @param plugin owning plugin (used for data folder resolution)
     */
    public ArenaStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "arenas.yml");
    }

    /**
     * Loads all arenas from disk. Missing file returns an empty map.
     *
     * @return map of key → arena, where key is lowercased
     */
    public Map<String, Arena> load() {
        Map<String, Arena> map = new LinkedHashMap<>();
        if (!file.exists()) return map;

        FileConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = cfg.getConfigurationSection("arenas");
        if (root == null) return map;

        for (String key : root.getKeys(false)) {
            String displayName = root.getString(key + ".name", key);
            String iconName = root.getString(key + ".icon", "STONE");
            org.bukkit.Material iconMat = org.bukkit.Material.matchMaterial(iconName);
            if (iconMat == null) iconMat = org.bukkit.Material.STONE;

            Arena arena = new Arena(displayName, iconMat);

            // Note: getMapList returns an empty list when path is missing.
            List<Map<?, ?>> list = root.getMapList(key + ".spawns");
            for (Map<?, ?> m : list) {
                String worldName = Objects.toString(m.get("world"), null);
                World w = worldName == null ? null : Bukkit.getWorld(worldName);
                if (w == null) continue; // skip if world is missing/invalid

                double x = toD(m.get("x")), y = toD(m.get("y")), z = toD(m.get("z"));
                float yaw = (float) toD(m.get("yaw")), pitch = (float) toD(m.get("pitch"));
                arena.addSpawn(new Location(w, x, y, z, yaw, pitch));
            }
            map.put(key.toLowerCase(Locale.ROOT), arena);
        }
        return map;
    }

    /**
     * Saves all arenas to disk in YAML format.
     *
     * @param arenas map of key → arena to persist
     * @throws IOException if the underlying file write fails
     */
    public void save(Map<String, Arena> arenas) throws IOException {
        FileConfiguration cfg = new YamlConfiguration();
        ConfigurationSection root = cfg.createSection("arenas");

        for (Map.Entry<String, Arena> e : arenas.entrySet()) {
            String key = e.getKey();
            Arena a = e.getValue();
            ConfigurationSection sec = root.createSection(key);
            sec.set("name", a.name());
            sec.set("icon", a.icon().name());

            List<Map<String, Object>> spawns = new ArrayList<>();
            for (Location loc : a.spawns()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("world", loc.getWorld().getName());
                m.put("x", loc.getX());
                m.put("y", loc.getY());
                m.put("z", loc.getZ());
                m.put("yaw", loc.getYaw());
                m.put("pitch", loc.getPitch());
                spawns.add(m);
            }
            sec.set("spawns", spawns);
        }

        cfg.save(file);
    }

    /**
     * Coerces numbers represented as different types (String/Number) into double.
     */
    private static double toD(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        return Double.parseDouble(String.valueOf(o));
    }
}
