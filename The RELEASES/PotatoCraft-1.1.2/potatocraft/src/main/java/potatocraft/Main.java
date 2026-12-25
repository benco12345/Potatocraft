package potatocraft;

import potatocraft.inv.Items;
import potatocraft.net.PacketIds;
import potatocraft.world.Blocks;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * PotatoCraft: a lightweight client that joins Minecraft Java Edition 26.3 servers
 * running in offline mode (online-mode=false).
 *
 * It opens on its own title screen (Multiplayer / Settings / Quit). The server list is saved in
 * potatocraft.properties, and every join asks which username to log in with.
 * All game data (packet ids, blocks, items) is built into the jar.
 *
 * Command line (optional): --server host[:port] --name Player   joins straight away
 *                          --rd N                                render distance
 */
public final class Main {
    public static void main(String[] args) {
        Config cfg = Config.load();
        String server = null, name = null;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            String v = i + 1 < args.length ? args[i + 1] : null;
            switch (a) {
                case "--server": if (v != null) { server = v; i++; } break;
                case "--name": if (v != null) { name = v; i++; } break;
                case "--rd": if (v != null) { cfg.renderDistance = Config.intOr(v, cfg.renderDistance); i++; } break;
                case "--nogui": break; // old option, no longer needed
                case "--help":
                    System.out.println("PotatoCraft " + Game.VERSION + "\n"
                            + "  (no options)           open the title screen and server list\n"
                            + "  --server host[:port]   with --name: join this server straight away\n"
                            + "  --name NAME            username to log in with (offline mode)\n"
                            + "  --rd N                 render distance in chunks (2-16)");
                    return;
                default: break;
            }
        }
        if (server != null && name != null) {
            cfg.setAddress(server);
            String clean = name.replaceAll("[^A-Za-z0-9_]", "");
            cfg.username = clean.length() > 16 ? clean.substring(0, 16) : clean;
            cfg.autoJoin = cfg.username.length() >= 3;
        }
        cfg.renderDistance = Math.max(2, Math.min(16, cfg.renderDistance));

        PacketIds ids;
        Blocks blocks;
        Items items;
        try {
            ids = PacketIds.loadBuiltin();
            blocks = Blocks.loadBuiltin();
            items = Items.loadBuiltin(blocks);
        } catch (Exception e) {
            System.err.println("The PotatoCraft jar is damaged: " + e.getMessage());
            return;
        }

        // Advanced and optional: "reports" in potatocraft.properties can point at a folder holding
        // packets.json and blocks.json that you made yourself. They are only read, never run.
        Path own = cfg.reportsDir();
        if (own != null && Files.exists(own.resolve("packets.json")) && Files.exists(own.resolve("blocks.json"))) {
            try {
                ids = PacketIds.load(own.resolve("packets.json"));
                blocks = Blocks.load(own.resolve("blocks.json"));
                items = Items.loadBuiltin(blocks);
                System.out.println("Using your own data files from " + own.toAbsolutePath());
            } catch (Exception e) {
                System.err.println("Ignoring your data files in " + own + ": " + e.getMessage());
            }
        }

        cfg.save();
        System.out.println("PotatoCraft " + Game.VERSION + " (Minecraft Java 26.3, protocol " + cfg.protocol + ")");
        new Game(cfg, ids, blocks, items).run();
        cfg.save();
        System.exit(0);
    }
}
