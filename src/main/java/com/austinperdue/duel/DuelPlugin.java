package com.austinperdue.duel;

import com.austinperdue.duel.arena.ArenaManager;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import com.austinperdue.duel.kit.Kits;
import org.bukkit.Material;

import java.util.*;

/**
 * =========================================================================
 *  DuelPlugin (main plugin class)
 * -------------------------------------------------------------------------
 *  Responsibilities
 *   • Bootstraps configuration and built-in kits.
 *   • Loads/saves arenas via {@link ArenaManager}.
 *   • Creates and wires a {@link DuelManager} to orchestrate requests/duels.
 *   • Registers the /duel command and all event listeners.
 *
 *  Interactions
 *   • {@link DuelManager} – core duel logic; referenced throughout runtime.
 *   • {@link ArenaManager} – persistent storage/lookup for arenas.
 *   • {@link DuelMenus} – simple in-game UIs for challenge/accept/kit/arena.
 *
 *  Lifecycle
 *   • onLoad()  → lightweight startup log.
 *   • onEnable() → read config, create managers, register commands/listeners.
 *   • onDisable() → clean shutdown + best-effort arena persistence.
 * =========================================================================
 */
public final class DuelPlugin extends JavaPlugin {

    /**
     * Package-private on purpose so nested classes in this file can access it
     * without a getter. (Keep as-is unless you intentionally change access.)
     */
    DuelManager duelManager;

    /** Arena manager for load/save/list operations. */
    ArenaManager arenaManager;

    /** Called by the server when the plugin is being enabled. */
    @Override
    public void onEnable() {
        // Ensure config exists and load values.
        saveDefaultConfig();
        int timeoutSeconds = Math.max(1, getConfig().getInt("request-timeout-seconds", 10));
        int prefightSeconds = Math.max(0, getConfig().getInt("prefight-countdown-seconds", 5));

        // Shame/win messaging settings from config (with safe defaults).
        boolean shameEnabled = getConfig().getBoolean("shame.enabled", true);
        List<String> shameMessages = getConfig().getStringList("shame.messages");
        boolean winEnabled = getConfig().getBoolean("win.enabled", true);
        List<String> winMessages = getConfig().getStringList("win.messages");

        // Register built-in kits.
        Kits.bootstrapDefaults();

        // Load arenas from disk.
        arenaManager = new ArenaManager(this);
        arenaManager.load();

        // Create duel manager with all runtime settings.
        duelManager = new DuelManager(this, timeoutSeconds, shameEnabled, shameMessages, arenaManager, prefightSeconds, winEnabled, winMessages);

        // Register "/duel" command (Paper lifecycle registrar).
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("duel", "Challenge players to a duel", new DuelCommand(this)));

        // Register listeners (join/quit/kick/death, combat gates, etc.).
        Bukkit.getPluginManager().registerEvents(new DuelListeners(duelManager), this);

        // Initialize and register menu listeners.
        DuelMenus.init(duelManager, this, arenaManager);
        Bukkit.getPluginManager().registerEvents(new DuelMenus(), this);

        // DEBUG
        getLogger().info("Duel enabled!");
    }

    /** Called by the server when the plugin is being disabled. */
    @Override
    public void onDisable() {
        // Best-effort shutdown and persistence.
        if (duelManager != null) {
            duelManager.shutdown();
        }
        if (arenaManager != null) {
            arenaManager.saveQuiet();
        }
        // DEBUG
        getLogger().info("Plugin disabled!");
    }

    /** Called very early in plugin lifecycle. Keep it lightweight. */
    @Override
    public void onLoad() {
        getLogger().info("Plugin loaded!");
    }

    /**
     * =========================================================================
     *  DuelCommand ("/duel" entry point)
     * -------------------------------------------------------------------------
     *  Responsibilities
     *   • Routes players to the challenge UI (/duel).
     *   • Opens accept UI (/duel accept).
     *   • Provides simple OP-only arena admin subcommands.
     *
     *  Interactions
     *   • Calls into {@link DuelMenus} for UIs.
     *   • Uses {@link ArenaManager} for arena CRUD and listing.
     * =========================================================================
     */
    static class DuelCommand implements BasicCommand {
        private final DuelPlugin plugin;

        DuelCommand(DuelPlugin plugin) { this.plugin = plugin; }

        /**
         * Executes "/duel" logic.
         *
         * @param s    the executing command source
         * @param args raw argument array
         */
        @Override
        public void execute(CommandSourceStack s, String[] args) {
            if (!(s.getSender() instanceof Player p)) {
                s.getSender().sendMessage("Players only");
                return;
            }

            // --- Arena admin (OP only) ---
            if (args.length >= 1 && "arena".equalsIgnoreCase(args[0])) {
                if (!p.isOp()) {
                    p.sendMessage("§cYou must be OP to manage arenas.");
                    return;
                }
                // /duel arena list
                if (args.length == 2 && "list".equalsIgnoreCase(args[1])) {
                    plugin.arenaManager.sendList(p);
                    return;
                }
                // /duel arena create <name> [material]
                if (args.length >= 3 && "create".equalsIgnoreCase(args[1])) {
                    String name = args[2];
                    Material icon = Material.STONE;
                    if (args.length >= 4) {
                        Material tryMat = Material.matchMaterial(args[3]);
                        if (tryMat == null) {
                            p.sendMessage("§cUnknown material §f" + args[3] + "§c. Example: §7/duel arena create <name> §c → try §fSTONE, GRASS_BLOCK, IRON_BLOCK, NETHER_STAR...");
                            return;
                        }
                        icon = tryMat;
                    }
                    if (plugin.arenaManager.create(name, icon)) {
                        p.sendMessage("§aArena §f" + name + " §acreated with icon §f" + icon + "§a. Now add spawns with §f/duel arena setspawn " + name);
                    } else {
                        p.sendMessage("§cAn arena with that name already exists.");
                    }
                    return;
                }
                // /duel arena remove <name>
                if (args.length == 3 && "remove".equalsIgnoreCase(args[1])) {
                    if (plugin.arenaManager.remove(args[2])) {
                        p.sendMessage("§aArena §f" + args[2] + "§a successfully removed.");
                    } else {
                        p.sendMessage("§cNo arena named §f" + args[2] + "§c");
                    }
                    return;
                }
                // /duel arena setspawn <name>
                if (args.length == 3 && "setspawn".equalsIgnoreCase(args[1])) {
                    if (plugin.arenaManager.addSpawn(args[2], p.getLocation())) {
                        p.sendMessage("§aAdded spawn to arena §f" + args[2] + "§a at your location.");
                    } else {
                        p.sendMessage("§cNo arena named §f" + args[2] + "§c");
                    }
                    return;
                }

                // Show arena usage/help
                p.sendMessage("§fArena usage:");
                p.sendMessage(" §7/duel arena list");
                p.sendMessage(" §7/duel arena create <name> [material]");
                p.sendMessage(" §7/duel arena remove <name>");
                p.sendMessage(" §7/duel arena setspawn <name>  §8(saves your current location)");
                return;
            }

            // /duel → open challenge UI
            if (args.length == 0) {
                DuelMenus.openChallengeMenu(p);
                return;
            }

            // /duel accept → open accept UI
            if ("accept".equalsIgnoreCase(args[0])) {
                DuelMenus.openAcceptMenu(p);
                return;
            }

            // Fallback/help
            p.sendMessage("§e/duel §7(open duel menu)");
            p.sendMessage("§e/duel accept §7(open accept menu)");
            if (p.isOp()) {
                p.sendMessage("§8(OP) /duel arena list|create|remove|setspawn ...");
            }
            return;
        }

        /**
         * Provides simple tab-completion for the top-level and arena subcommands.
         */
        @Override
        public Collection<String> suggest(CommandSourceStack s, String[] args) {
            if (args.length == 1) return List.of("accept", "arena");
            if (args.length == 2 && "arena".equalsIgnoreCase(args[0])) return List.of("list", "create", "remove", "setspawn");
            return List.of();
        }
    }

}
