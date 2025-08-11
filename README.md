# Duel — A Simple 1v1 Plugin (Paper 1.21)
A lightweight, menu-driven 1v1 dueling plugin for Paper 1.21.
Challenge a player, pick a kit and arena, get a short pre-fight countdown, and battle. 
Player state (inventory, XP, location, gamemode, flight, potion effects, etc.) is snapshotted 
and fully restored - no item loss, no mess.

Screenshots and GIFs coming soon.

## Features
- Smooth menu flow: Choose opponent → kit → arena (or Random).

- Request UI: Boss bar countdown + action bar hint for `/duel accept`.

- Pre-fight lockdown: No movement (XYZ), damage, pearls, potions, or projectiles until “Fight!”.

- Safe inventory: Full snapshot + restore (works across death/respawn and even disconnects).

- Arenas: Create/list/remove and add spawns in-game; stored in `arenas.yml`.

- Kits system: Includes a playable Classic kit (iron armor + diamond sword + bow with Infinity + shield). More kits stubbed for expansion.

- Broadcasts: Optional “shame” on request timeout + winner announcements.

## Requirements
**Java 21+**

**Paper 1.21 (or compatible)**

## Installation (Use It On Your Server)
1. Download/Build the JAR (see “Build from Source” below).

2. Drop the JAR into your server’s `plugins/` folder.

3. Start the server once to generate `config.yml` and `arenas.yml`.

4. (Optional) Edit `plugins/Duel/config.yml` to tweak timers/messages.

## Quick Start (First Duel)
1. As OP, make a playable arena (needs at least 2 spawns):

```
/duel arena create Bridge NETHER_STAR
/duel arena setspawn Bridge     # stand at spawn A
/duel arena setspawn Bridge     # stand at spawn B
/duel arena list
```

2. As a player:

    - `/duel` → pick opponent → pick kit → pick arena (or Random).
    
    - The target can open /duel accept and click to accept.

3. After a short pre-fight countdown, “Fight!” appears and the duel starts.

4. On death or quit, the duel ends and both players are restored.

## Commands
### Players
- `/duel` – Open the Challenge menu (choose opponent → kit → arena).

- `/duel accept` – Open the Accept menu to accept pending requests.

### Admin / OP (no permissions system; OP-only)
- `/duel arena list` – List all arenas and spawn counts.

- `/duel arena create <name> [material]` – Create an arena with optional icon.

    - Examples:
    
        ```
        /duel arena create Bridge
        /duel arena create Coliseum NETHER_STAR
        ```
- `/duel arena setspawn <name>` – Add your current location as a spawn.
- `/duel arena remove <name>` – Delete an arena.

## Configuration
`plugins/Duel/config.yml`

### Placeholders

`{requester}`, `{target}` for shame messages

`{winner}`, `{loser}` for win messages

## Build from Source (For Personal Use & Contributors)
This is a Gradle project.

```
# Clone your fork or this repo
git clone https://github.com/<you>/minecraft-duel.git
cd minecraft-duel

# Build
./gradlew build
```
The plugin JAR will be created under:
```
build/libs/*.jar
```
Drop that file into your server’s plugins/ folder and restart.

**Tip (IntelliJ IDEA): Open the project as a Gradle project, let it index, and use the built-in Gradle tool window: Tasks → build → build.**

## Project Structure (High-level)
`com.austinperdue.duel.DuelPlugin` – Main plugin entry (commands + wiring).

`DuelManager` / `Duel` – Request handling, countdown, rules, snapshots, win flow.

`DuelMenus` – All GUI menus (challenge/accept/kit/arena).

`DuelListeners` – Event gates (damage, movement, pearls, potions, respawn, etc.).

`arena/*` – `Arena`, `ArenaManager`, `ArenaStore` (`arenas.yml` persistence).

`kit/*` – `Kit` interface, `KitRegistry`, `Kits` bootstrap (Classic + samples).

## Contributing (Open Source 💚)
Contributions, suggestions, and PRs are welcome :)

1. Fork the repo.

2. Create a feature branch:

```
git checkout -b feature/my-idea
```
3. Make changes (follow the existing clean/commented style).

4. Commit with a clear message and open a PR.

Ideas that would be great:

- More built-in kits and a kit editor.

- Optional permissions for arena admin.

- Stats/streaks, match history, or placeholders.

- Polished menus and sounds.

## License
**Open source under the MIT License.**

## Acknowledgements
Built for Paper 1.21 using Adventure components/titles/boss bars.

Thanks to everyone who helps test and improve the plugin!

Questions or ideas? Open an issue or start a discussion. Have fun dueling! :)
