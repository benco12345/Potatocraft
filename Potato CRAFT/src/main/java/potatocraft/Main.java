package potatocraft;

import potatocraft.inv.Items;
import potatocraft.net.PacketIds;
import potatocraft.world.Blocks;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * PotatoCraft: a lightweight client that joins a Minecraft Java Edition 26.3 server
 * running in offline mode (online-mode=false).
 *
 * All game data (packet ids, block list) is built into the jar. PotatoCraft never runs
 * or reads anything from your server folder; it only talks to the server over the network.
 *
 * Command line (all optional): --server host[:port] --name Player --rd 6 --nogui
 */
public final class Main {
    public static void main(String[] args) {
        Config cfg = Config.load();
        boolean gui = true;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            String v = i + 1 < args.length ? args[i + 1] : null;
            switch (a) {
                case "--server": if (v != null) { cfg.setAddress(v); i++; } break;
                case "--name": if (v != null) { cfg.username = v; i++; } break;
                case "--rd": if (v != null) { cfg.renderDistance = Config.intOr(v, cfg.renderDistance); i++; } break;
                case "--nogui": gui = false; break;
                case "--help":
                    System.out.println("PotatoCraft " + Game.VERSION + "\n"
                            + "  --server host[:port]   server address (default localhost:25565)\n"
                            + "  --name NAME            username (offline mode)\n"
                            + "  --rd N                 render distance in chunks (2-16)\n"
                            + "  --nogui                skip the launcher window");
                    return;
                default: break;
            }
        }

        // Game data built into the jar.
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
                System.out.println("Using your own data files from " + own.toAbsolutePath());
            } catch (Exception e) {
                System.err.println("Ignoring your data files in " + own + ": " + e.getMessage());
            }
        }

        // The Swing launcher is skipped on macOS, where it can't share the main thread with GLFW.
        boolean mac = System.getProperty("os.name", "").toLowerCase().contains("mac");
        if (gui && !mac && !GraphicsEnvironment.isHeadless()) {
            if (!showLauncher(cfg)) return;
        }

        cfg.username = cfg.username.replaceAll("[^A-Za-z0-9_]", "");
        if (cfg.username.isEmpty()) cfg.username = "Player";
        if (cfg.username.length() > 16) cfg.username = cfg.username.substring(0, 16);
        cfg.renderDistance = Math.max(2, Math.min(16, cfg.renderDistance));
        cfg.save();

        System.out.println("PotatoCraft " + Game.VERSION + " -> " + cfg.host + ":" + cfg.port + " as " + cfg.username
                + " (protocol " + cfg.protocol + ", " + blocks.kind.length + " block states)");
        new Game(cfg, ids, blocks, items).run();
        System.exit(0);
    }

    /** Small connect window. Returns false if the user closed it. */
    private static boolean showLauncher(Config cfg) {
        AtomicBoolean ok = new AtomicBoolean(false);
        try {
            SwingUtilities.invokeAndWait(() -> {
                try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) { }
                JTextField addr = new JTextField(cfg.host + (cfg.port == 25565 ? "" : ":" + cfg.port), 24);
                JTextField name = new JTextField(cfg.username, 24);
                JSpinner rd = new JSpinner(new SpinnerNumberModel(cfg.renderDistance, 2, 16, 1));

                JPanel p = new JPanel(new GridBagLayout());
                GridBagConstraints g = new GridBagConstraints();
                g.insets = new Insets(4, 4, 4, 4);
                g.anchor = GridBagConstraints.WEST;
                g.fill = GridBagConstraints.HORIZONTAL;
                Object[][] rows = {{"Server address", addr}, {"Username", name}, {"Render distance", rd}};
                for (int i = 0; i < rows.length; i++) {
                    g.gridy = i;
                    g.gridx = 0; g.weightx = 0;
                    p.add(new JLabel((String) rows[i][0]), g);
                    g.gridx = 1; g.weightx = 1;
                    p.add((Component) rows[i][1], g);
                }
                g.gridy = rows.length; g.gridx = 0; g.gridwidth = 2;
                p.add(new JLabel("<html><small>Minecraft Java 26.3 server with online-mode=false.</small></html>"), g);

                int r = JOptionPane.showOptionDialog(null, p, "PotatoCraft " + Game.VERSION,
                        JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE, null, new Object[]{"Connect", "Quit"}, "Connect");
                if (r == 0) {
                    cfg.setAddress(addr.getText());
                    cfg.username = name.getText().trim();
                    cfg.renderDistance = (Integer) rd.getValue();
                    ok.set(true);
                }
            });
        } catch (Exception e) {
            return true; // no launcher possible; continue with saved settings
        }
        return ok.get();
    }
}
