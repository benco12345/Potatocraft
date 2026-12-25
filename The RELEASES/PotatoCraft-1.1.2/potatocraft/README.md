# PotatoCraft 1.1.2

A lightweight Java client that joins a **Minecraft Java Edition 26.3** server on your own PC (or LAN).
It looks like Minecraft (pixel textures, smooth lighting, day and night, clouds) but stays easy to run:
OpenGL 1.5, hidden-face culling, chunk meshing on a background thread, and every fancy feature can be
switched off in Settings. The block textures are drawn by PotatoCraft itself; no Mojang files are used.

It does **not** run a server. You start your own 26.3 server, and PotatoCraft connects to it.

## What you need

- JDK 17 or newer (your 26.3 server already needs Java 25, so use that)
- Maven 3.8+ (only to build)
- A Minecraft Java **26.3** server with `online-mode=false`

## 1. Set up your server

In `server.properties`:

```
online-mode=false
```

Restart the server after changing it.

## 2. Nothing else to set up

All game data PotatoCraft needs (packet numbers and the block list) is built into the jar.
It never runs or reads anything from your server folder. It only talks to the server over the network.

## 3. Build

```
mvn package
```

The runnable jar is `target/potatocraft-1.1.2.jar` (includes LWJGL for Windows, Linux and macOS).

## 4. Run

Double-click `run.bat` (Windows) or run:

```
java -jar target/potatocraft-1.1.2.jar
```

PotatoCraft opens on its title screen:

1. **Multiplayer** shows your server list (it starts with "My server" = `localhost`).
   Use **Add server**, **Edit**, **Delete**, or **Direct connect** for a one-time address.
2. Pick a server and click **Join server** (or double-click it).
3. PotatoCraft asks **which username to log in with** every time. It's filled in with the one you used last.
   Press Enter or **Connect**.

To change servers, press **Esc > Disconnect (change server)**. If a server kicks you, Enter takes you
back to the server list and R tries again. The server list is saved in `potatocraft.properties`.

Optional shortcut from the command line: `java -jar potatocraft-1.1.2.jar --server localhost:25565 --name Ben`
joins straight away. On macOS add `-XstartOnFirstThread` (or use `run.sh`).

## Controls

These are the defaults. Change any of them in **Esc > Settings > Controls** (saved to `potatocraft.properties`).

| Key | Action |
|---|---|
| W A S D | Move |
| Space | Jump (double-tap to fly in creative) |
| Shift | Sneak / fly down |
| Ctrl | Sprint |
| F | Toggle flying (creative) |
| Mouse | Look |
| Left click | Break block (hold in survival) |
| Right click | Place block / use item in hand |
| 1–9, mouse wheel | Choose hotbar slot |
| E | Inventory (and closes chests, furnaces, crafting tables) |
| Q | Drop held item (Ctrl+Q: whole stack) |
| Tab (hold) | Player list |
| T | Chat |
| / | Command. Suggestions appear as you type; Tab completes, Up/Down picks. Commands you can't use turn red |
| Up / Down in chat | Previous messages |
| + / - | Render distance |
| F3 | Toggle info text |
| R | Respawn after dying |
| Esc | Game menu: Back to game, Settings, Disconnect (change server), Quit |

## Speed tips for very weak PCs

- Render distance 3–5 (`+` / `-` in game)
- In `server.properties`, `view-distance=6` and `simulation-distance=5` also lighten the server
- In Settings: Lighting *Fast* or *Off*, Clouds *Off*, and Textures *Flat colours* are the fastest
- In Settings, lower *Chunk loading speed* (for example 3) if loading stutters, and turn VSync on or cap FPS at 30-60

## Changes

**1.1.2** - works much better on plugin servers (Paper, Spigot, Purpur, proxies)
- Items: all 122 item data types of 26.3 are now read, so plugin menus full of player heads, custom
  models, lore, attributes, books, banners and shulker contents show up instead of empty slots.
  Tooltips show the coloured name and lore lines.
- Server resource packs are answered (by default "yes", without downloading; PotatoCraft uses its own
  textures). Many servers used to hang or kick here. Settings > Server resource packs can decline instead.
- Proxy transfers, cookies and server switches behind BungeeCord/Velocity are handled.
- Menus: hopper, dispenser/dropper, crafter, anvil, smithing, grindstone, brewing stand, enchanting table,
  beacon, loom, stonecutter, cartography table, villager trading and lectern each get a proper layout.
- Server dialogs (the menu system plugins use since 1.21.6): title, text, text boxes, toggles,
  option pickers, sliders and buttons that run commands or send clicks to the server.
- Titles and subtitles, boss bars, the scoreboard sidebar, and the Tab player list (hold Tab) with
  the server's header and footer.

**1.1.1**
- No more pop-up window before the game: PotatoCraft opens on a Minecraft-style title screen
  (Multiplayer, Settings, Quit) with a saved server list (add, edit, delete, direct connect).
- Every time you join a server it asks which username to log in with (your last one is filled in).
- Esc menu has **Disconnect (change server)**; kicks and Esc while loading go back to the server list.

**1.1.0**
- Minecraft look: 16x16 pixel textures for every block (made in code, not copied from Mojang),
  3D block icons in the inventory and hotbar, hearts and hunger icons.
- Real lighting from the server: dark caves, torch light, and smooth lighting with soft shadows
  where blocks meet. Day and night follow the server's clock, with sun, moon, sky colours and clouds.
- Chat shows the colours and bold/underline the server sends (including hex colours and § codes).
- Up arrow in chat brings back your latest command first (opened with /) or your latest message (opened with T),
  even when the suggestion list is showing. History is saved to `potatocraft-history.txt`.
- New settings: Textures (Minecraft-like / Flat colours), Lighting (Off / Fast / Smooth), Clouds.

**1.0.9**
- Settings > **Controls**: rebind walk, strafe, jump, sneak, sprint, inventory, drop, chat, command,
  fly, info text and offhand swap. Click a control, press the new key (Esc cancels).
  Clashing keys show in red, and "Reset to defaults" restores vanilla keys. Saved with the other settings.

**1.0.8**
- Esc opens a game menu with **Settings**: render distance, field of view, mouse sensitivity, GUI size,
  VSync, max FPS, fog, info text, chunk loading speed and skin downloads. Click `<` / `>` or use the
  mouse wheel over a row. Changes apply at once and are saved to `potatocraft.properties` in the
  PotatoCraft folder (the folder with `pom.xml`, or next to the jar if you moved it).
- F3 and +/- are saved too. Alt-tabbing out opens the game menu.

**1.0.7**
- Other players are drawn: the classic Minecraft model with walking animation, head turning and a name tag.
- Skins: if the server sends a player's skin (online accounts, or a skin plugin such as SkinsRestorer),
  it's downloaded from Mojang's skin server and shown, including slim (Alex) arms and the hat layer.
  Players without a skin get a Steve-coloured model. Only `textures.minecraft.net` is ever contacted;
  set `downloadSkins=false` in `potatocraft.properties` to turn downloads off completely.

**1.0.6**
- Jumping now reaches 1.25 blocks like vanilla (gravity is applied after moving).
- Command suggestions from the server while typing `/...`; Tab completes, Up/Down choose.
  Unknown or not-allowed commands show in red.
- Inventory (E): armor, offhand, 2x2 crafting, chests, crafting tables, furnaces. Click, shift-click,
  1-9 to swap with the hotbar, Q to drop. The hotbar shows your real items.
- Creative mode: item picker with search. Click = 1 item into your selected hotbar slot, Shift+click = 64,
  Del/X on a slot clears it.

**1.0.5**
- Fixed: kicked with "Invalid move player packet received". The client now sends exactly one position update per tick, each followed by a tick-end packet, as 26.3 servers require.

**1.0.4**
- Fixed: kicked with "Failed to decode packet accept_teleportation". In 26.3 the teleport confirmation also sends the position and rotation.

**1.0.3**
- Fixed: stuck on "loading world". 26.3 changed many packet numbers; the built-in table is now the real 26.3 one.
- Real 26.3 block list (1,286 blocks, 35,723 states), so new blocks like the concrete/wool slabs and cinnabar show correctly.
- Game modes in the join/respawn packets are read the 26.3 way.

**1.0.3**
- Game data is built in: no server folder, no reports, and PotatoCraft never runs anything on your PC except itself.
- Survival breaking uses real bare-hand times from the block hardness data.

**1.0.1**
- Launcher shows errors and lets you try again.

## What 1.0.3 does and doesn't do

Works: offline-mode login, the configuration phase, chunk loading/unloading, block updates,
walking/jumping/swimming with collision, creative flight, breaking and placing blocks, hotbar
slot selection, chat and commands, game-mode changes, health, death and respawn, keep-alive,
reconnect from the disconnect screen (Enter).

Inventory items are drawn as coloured squares with a 2-letter label (hover for the name).
Not yet: mobs and dropped items; anvil, enchanting, villager trading screens
(they open as a plain slot grid); textures; non-cube shapes (slabs, stairs and fences are drawn and
collide as full blocks); block textures don't turn with the block (logs always stand up); non-ASCII chat text (shown as `?`).

Survival breaking waits for the bare-hand break time, so tools don't speed it up yet.
Creative mode breaks instantly.

## Troubleshooting

- **"This server is in online mode"**: set `online-mode=false` and restart the server.
- **Stuck on a loading screen**: send me the lines from the console window (they start with `[net]`).
- **"Incompatible client"**: the server isn't 26.3. Set `protocol=` in `potatocraft.properties`
  to your server's protocol number.
- **Kicked for flying**: set `allow-flight=true` on the server, or only fly in creative.
- **Black window or crash at start**: update your graphics driver. PotatoCraft needs OpenGL 1.5.

Advanced and optional: if you ever have `packets.json` and `blocks.json` files, set
`reports=<folder>` in `potatocraft.properties` to use them instead. They're only read.

## Credits

Built-in 26.3 data: packet order from GeyserMC/MCProtocolLib (checked against PaperMC/Velocity),
block order and hardness from GeyserMC/Geyser, block states from misode/mcmeta.
