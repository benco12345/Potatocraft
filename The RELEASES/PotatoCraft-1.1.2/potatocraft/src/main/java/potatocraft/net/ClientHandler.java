package potatocraft.net;

import potatocraft.Game;
import potatocraft.entity.Entities;
import potatocraft.inv.ItemCodec;
import potatocraft.inv.ItemStack;
import potatocraft.world.Chunk;
import potatocraft.world.World;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Speaks the Minecraft Java protocol on its own thread:
 * handshake -> login (offline mode) -> configuration -> play.
 * Keep-alives, pings and chunk batches are answered here so a slow frame never times us out.
 */
public final class ClientHandler implements Runnable {
    public static final int PROTOCOL_VERSION = 777; // Minecraft Java Edition 26.3 (spawn-info game modes are VarInts)

    private static final String CB = "clientbound", SB = "serverbound";

    private final Game game;
    private final World world;
    private final PacketIds ids;
    private final String host;
    private final int port;
    private final String username;
    private final int protocol;

    private volatile Connection conn;
    private volatile String phase = "handshake";
    private volatile boolean loadedSent;
    /** Index of the overworld day clock in the world_clock registry (from configuration), or -1. */
    private volatile int overworldClock = -1;
    private int sequence = 1;
    private final ItemCodec items;
    private final Entities entities;

    public ClientHandler(Game game, World world, PacketIds ids, ItemCodec items, Entities entities,
                         String host, int port, String username, int protocol) {
        this.game = game;
        this.entities = entities;
        this.items = items;
        this.world = world;
        this.ids = ids;
        this.host = host;
        this.port = port;
        this.username = username;
        this.protocol = protocol;
    }

    public boolean inPlay() { return "play".equals(phase) && conn != null; }

    // ------------------------------------------------------------------ sending

    private Out packet(String ph, String name) {
        int id = ids.id(ph, SB, name);
        if (id < 0) return null;
        return new Out().varInt(id);
    }

    private void send(Out p) {
        Connection c = conn;
        if (p == null || c == null) return;
        try {
            c.send(p);
        } catch (IOException e) {
            game.onDisconnect("Connection lost: " + e.getMessage());
            c.close();
        }
    }

    public void sendMove(double x, double y, double z, float yaw, float pitch, boolean onGround, boolean hCollision) {
        if (!inPlay()) return;
        Out p = packet("play", "move_player_pos_rot");
        if (p == null) return;
        p.f64(x).f64(y).f64(z).f32(yaw).f32(pitch).u8((onGround ? 1 : 0) | (hCollision ? 2 : 0));
        send(p);
    }

    public void sendTickEnd() {
        if (!inPlay()) return;
        send(packet("play", "client_tick_end"));
    }

    public void sendDig(int status, int x, int y, int z, int face) {
        if (!inPlay()) return;
        Out p = packet("play", "player_action");
        if (p == null) return;
        p.varInt(status).position(x, y, z).u8(face).varInt(sequence++);
        send(p);
    }

    public void sendUseItemOn(int x, int y, int z, int face) {
        if (!inPlay()) return;
        Out p = packet("play", "use_item_on");
        if (p == null) return;
        p.varInt(0).position(x, y, z).varInt(face).f32(0.5f).f32(0.5f).f32(0.5f).bool(false).bool(false).varInt(sequence++);
        send(p);
        sendSwing();
    }

    public void sendSwing() {
        if (!inPlay()) return;
        Out p = packet("play", "swing");
        if (p != null) send(p.varInt(0));
    }

    public void sendHeldSlot(int slot) {
        if (!inPlay()) return;
        Out p = packet("play", "set_carried_item");
        if (p != null) send(p.i16(slot));
    }

    public void sendFlying(boolean flying) {
        if (!inPlay()) return;
        Out p = packet("play", "player_abilities");
        if (p != null) send(p.u8(flying ? 0x02 : 0));
    }

    public void sendRespawn() {
        if (!inPlay()) return;
        Out p = packet("play", "client_command");
        if (p != null) send(p.varInt(0));
    }

    public void sendChat(String msg) {
        if (!inPlay() || msg.isEmpty()) return;
        if (msg.length() > 256) msg = msg.substring(0, 256);
        if (msg.startsWith("/")) {
            Out p = packet("play", "chat_command");
            if (p != null) send(p.str(msg.substring(1)));
            return;
        }
        Out p = packet("play", "chat");
        if (p == null) return;
        long salt = new java.util.Random().nextLong();
        p.str(msg).i64(System.currentTimeMillis()).i64(salt).bool(false) // no signature (offline mode)
                .varInt(0).u8(0).u8(0).u8(0) // message count + 20-bit acknowledged bitset
                .u8(0); // checksum (0 = not checked)
        send(p);
    }

    public void sendCommandSuggestion(int id, String text) {
        if (!inPlay()) return;
        Out p = packet("play", "command_suggestion");
        if (p != null) send(p.varInt(id).str(text.length() > 32500 ? text.substring(0, 32500) : text));
    }

    /**
     * Inventory click. The server does the real work and then sends back whatever changed,
     * so we don't predict the result: an empty "changed slots" list and no carried item is fine.
     * mode: 0 pickup, 1 quick move, 2 swap, 3 clone, 4 throw, 5 drag, 6 pickup all.
     */
    public void sendContainerClick(int windowId, int stateId, int slot, int button, int mode) {
        if (!inPlay()) return;
        Out p = packet("play", "container_click");
        if (p == null) return;
        p.varInt(windowId).varInt(stateId).i16(slot).u8(button).u8(mode).varInt(0).bool(false);
        send(p);
    }

    public void sendContainerClose(int windowId) {
        if (!inPlay()) return;
        Out p = packet("play", "container_close");
        if (p != null) send(p.varInt(windowId));
    }

    /** Creative mode: put an item (or nothing) straight into a slot of our own inventory. */
    public void sendCreativeSlot(int slot, ItemStack item) {
        if (!inPlay()) return;
        Out p = packet("play", "set_creative_mode_slot");
        if (p == null) return;
        p.i16(slot);
        ItemCodec.writePlain(p, item);
        send(p);
    }

    public void disconnect() {
        Connection c = conn;
        conn = null;
        if (c != null) c.close();
    }

    // ------------------------------------------------------------------ main loop

    @Override
    public void run() {
        try {
            game.status("Connecting to " + host + ":" + port + " ...");
            Connection c = new Connection(host, port);
            conn = c;

            Out hs = new Out().varInt(ids.id("handshake", SB, "intention") < 0 ? 0 : ids.id("handshake", SB, "intention"));
            hs.varInt(protocol).str(host).i16(port).varInt(2); // 2 = login
            c.send(hs);
            phase = "login";

            UUID offline = UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8));
            Out hello = packet("login", "hello");
            if (hello == null) hello = new Out().varInt(0);
            c.send(hello.str(username).uuid(offline));
            game.status("Logging in as " + username + " ...");

            while (conn != null) {
                Buf b = c.read();
                int id = b.varInt();
                String name = ids.name(phase, CB, id);
                try {
                    switch (phase) {
                        case "login": handleLogin(name, b); break;
                        case "configuration": handleConfig(name, b); break;
                        case "play": handlePlay(name, b); break;
                        default: break;
                    }
                } catch (RuntimeException ex) {
                    // One odd packet should not kill the session.
                    game.debug("Could not read " + phase + "/" + name + ": " + ex.getMessage());
                }
            }
        } catch (IOException e) {
            if (conn != null) game.onDisconnect("Disconnected: " + e.getMessage());
        } finally {
            disconnect();
        }
    }

    // ------------------------------------------------------------------ login

    private void handleLogin(String name, Buf b) throws IOException {
        switch (name) {
            case "login_compression":
                conn.setCompressionThreshold(b.varInt());
                break;
            case "hello":
                game.onDisconnect("This server is in online mode. Set online-mode=false in server.properties and restart it.");
                disconnect();
                break;
            case "custom_query": {
                int msgId = b.varInt();
                Out p = packet("login", "custom_query_answer");
                if (p != null) send(p.varInt(msgId).bool(false));
                break;
            }
            case "cookie_request": {
                String key = b.str();
                Out p = packet("login", "cookie_response");
                if (p != null) send(p.str(key).bool(false));
                break;
            }
            case "login_disconnect":
                game.onDisconnect("Kicked while logging in: " + Nbt.jsonText(b.str()));
                disconnect();
                break;
            case "login_finished": {
                b.uuid();
                String accepted = b.str();
                game.status("Logged in as " + accepted + ", loading world ...");
                Out ack = packet("login", "login_acknowledged");
                send(ack);
                phase = "configuration";
                sendClientInformation("configuration");
                Out brand = packet("configuration", "custom_payload");
                if (brand != null) send(brand.str("minecraft:brand").str("potatocraft"));
                break;
            }
            default: break;
        }
    }

    private void sendClientInformation(String ph) {
        Out p = packet(ph, "client_information");
        if (p == null) return;
        p.str("en_us").u8(Math.max(2, game.renderDistance)).varInt(0).bool(true).u8(0x7F).varInt(1)
                .bool(false).bool(true).varInt(2); // particles: minimal
        send(p);
    }

    // ------------------------------------------------------------------ packets of both configuration and play

    /** Handles packets that work the same in configuration and play. Returns true if handled. */
    private boolean handleCommon(String ph, String name, Buf b) {
        switch (name) {
            case "resource_pack_push": {
                // PotatoCraft can't use resource packs (it draws its own textures). Many plugin servers wait
                // for an answer, and kick if a required pack is refused, so by default we answer "accepted"
                // and "loaded" without downloading anything. Settings can switch this to "decline".
                UUID id = b.uuid();
                String url = b.str();
                b.str();
                boolean required = b.bool();
                if (game.declineResourcePacks()) {
                    sendPackStatus(ph, id, 1);
                    game.chat("\u00a77[Server resource pack declined" + (required ? " - this server requires it" : "") + "]");
                } else {
                    sendPackStatus(ph, id, 3); // accepted
                    sendPackStatus(ph, id, 4); // downloaded
                    sendPackStatus(ph, id, 0); // loaded
                    game.debug("Resource pack " + url + " acknowledged (not downloaded)");
                }
                return true;
            }
            case "resource_pack_pop":
                return true;
            case "cookie_request": {
                String key = b.str();
                Out p = packet(ph, "cookie_response");
                if (p != null) send(p.str(key).bool(false));
                return true;
            }
            case "store_cookie":
                return true; // nothing to store: PotatoCraft keeps no cookies
            case "transfer": {
                String host = b.str();
                int port = b.varInt();
                game.chat("\u00a7eMoving you to " + host + ":" + port + " ...");
                game.runOnMain(() -> game.transfer(host, port));
                return true;
            }
            case "show_dialog": {
                Object dialog;
                if (ph.equals("play")) {
                    int holder = b.varInt();
                    if (holder != 0) { game.debug("Dialog from the server's registry (#" + (holder - 1) + ") can't be shown"); return true; }
                }
                dialog = Nbt.readAnonymous(b);
                final Object d = dialog;
                final String phase0 = ph;
                game.runOnMain(() -> game.openDialog(d, phase0));
                return true;
            }
            case "clear_dialog":
                game.runOnMain(game::closeDialog);
                return true;
            default:
                return false;
        }
    }

    private void sendPackStatus(String ph, UUID id, int status) {
        Out p = packet(ph, "resource_pack");
        if (p != null) send(p.uuid(id).varInt(status));
    }

    /** A dialog button with a "custom" action: id plus an optional NBT payload (already encoded, may be null). */
    public void sendCustomClick(String id, byte[] nbtPayload) {
        Out p = packet(phase.equals("configuration") ? "configuration" : "play", "custom_click_action");
        if (p == null) return;
        byte[] payload = nbtPayload == null ? new byte[]{0} : nbtPayload;
        p.str(id).varInt(payload.length).bytes(payload);
        send(p);
    }

    /** Runs a command for a dialog button (works in play only, like vanilla). */
    public void sendDialogCommand(String command) {
        if (!inPlay()) return;
        String c = command.startsWith("/") ? command.substring(1) : command;
        Out p = packet("play", "chat_command");
        if (p != null) send(p.str(c));
    }

    // ------------------------------------------------------------------ configuration

    private void handleConfig(String name, Buf b) {
        if (handleCommon("configuration", name, b)) return;
        switch (name) {
            case "keep_alive": {
                long v = b.i64();
                Out p = packet("configuration", "keep_alive");
                if (p != null) send(p.i64(v));
                break;
            }
            case "ping": {
                int v = b.i32();
                Out p = packet("configuration", "pong");
                if (p != null) send(p.i32(v));
                break;
            }
            case "select_known_packs": {
                int n = b.varInt();
                List<String[]> packs = new ArrayList<>();
                for (int i = 0; i < n; i++) packs.add(new String[]{b.str(), b.str(), b.str()});
                Out p = packet("configuration", "select_known_packs");
                if (p == null) break;
                p.varInt(packs.size());
                for (String[] s : packs) p.str(s[0]).str(s[1]).str(s[2]);
                send(p);
                break;
            }
            case "code_of_conduct": {
                String text = b.str();
                game.chat("[Server code of conduct] " + text);
                send(packet("configuration", "accept_code_of_conduct"));
                break;
            }
            case "disconnect":
                game.onDisconnect("Kicked: " + Nbt.text(Nbt.readAnonymous(b)));
                disconnect();
                break;
            case "finish_configuration":
                send(packet("configuration", "finish_configuration"));
                phase = "play";
                game.status("Joining world ...");
                break;
            case "registry_data": {
                // Only the world clock names are needed (to know which clock is the overworld day).
                String registry = b.str();
                if (!registry.equals("minecraft:world_clock")) break;
                int n = b.varInt();
                for (int i = 0; i < n; i++) {
                    String entry = b.str();
                    if (b.bool()) Nbt.readAnonymous(b);
                    if (entry.equals("minecraft:overworld")) overworldClock = i;
                }
                break;
            }
            default: break; // update_tags, feature flags, resource packs: not needed
        }
    }

    // ------------------------------------------------------------------ play

    private void handlePlay(String name, Buf b) {
        if (handleCommon("play", name, b)) return;
        switch (name) {
            case "keep_alive": {
                long v = b.i64();
                Out p = packet("play", "keep_alive");
                if (p != null) send(p.i64(v));
                break;
            }
            case "ping": {
                int v = b.i32();
                Out p = packet("play", "pong");
                if (p != null) send(p.i32(v));
                break;
            }
            case "login": {
                b.i32(); // entity id
                b.bool(); // hardcore
                int worlds = b.varInt();
                for (int i = 0; i < worlds; i++) b.str();
                b.varInt(); // max players
                b.varInt(); // view distance
                b.varInt(); // simulation distance
                b.bool(); b.bool(); b.bool();
                b.varInt(); // dimension type id
                String dim = b.str();
                b.i64();
                int gm = b.varInt();
                applyDimension(dim, true); // a new login (also after a proxy server switch) starts a fresh world
                loadedSent = false;
                game.runOnMain(() -> game.setGameMode(gm));
                game.status(null);
                game.chat("Connected to " + host + ":" + port + " (" + dim + ")");
                break;
            }
            case "respawn": {
                b.varInt();
                String dim = b.str();
                b.i64();
                int gm = b.varInt();
                applyDimension(dim, true);
                game.runOnMain(() -> { game.setGameMode(gm); game.onRespawned(); });
                break;
            }
            case "game_event": {
                int ev = b.u8();
                float val = b.f32();
                if (ev == 3) game.runOnMain(() -> game.setGameMode((int) val));
                break;
            }
            case "player_abilities": {
                int flags = b.u8();
                game.runOnMain(() -> game.setAbilities((flags & 0x04) != 0, (flags & 0x02) != 0));
                break;
            }
            case "set_health": {
                float hp = b.f32();
                int food = b.varInt();
                game.runOnMain(() -> game.setHealth(hp, food));
                break;
            }
            case "player_position": {
                int tp = b.varInt();
                double x = b.f64(), y = b.f64(), z = b.f64();
                b.f64(); b.f64(); b.f64();
                float yaw = b.f32(), pitch = b.f32();
                int flags = b.i32();
                double[] pos = game.applyTeleport(x, y, z, yaw, pitch, flags);
                // 26.3: the confirmation also carries the position and rotation we ended up at
                Out acc = packet("play", "accept_teleportation");
                if (acc != null) send(acc.varInt(tp).f64(pos[0]).f64(pos[1]).f64(pos[2]).f32((float) pos[3]).f32((float) pos[4]));
                // No extra move packet here: the server allows only one position update per client tick,
                // and the game loop sends it (followed by client_tick_end).
                if (!loadedSent) {
                    loadedSent = true;
                    send(packet("play", "player_loaded"));
                }
                break;
            }
            case "level_chunk_with_light": {
                int cx = b.i32(), cz = b.i32();
                int hm = b.varInt();
                for (int i = 0; i < hm; i++) {
                    b.varInt();
                    int n = b.varInt();
                    b.skip(n * 8);
                }
                int size = b.varInt();
                byte[] data = b.bytes(size);
                Chunk c = world.decodeChunk(cx, cz, data);
                try {
                    int entities = b.varInt();
                    for (int i = 0; i < entities; i++) {
                        b.u8(); b.i16(); b.varInt();
                        Nbt.readAnonymous(b);
                    }
                    world.readLight(c, b);
                } catch (RuntimeException ex) {
                    game.debug("No light data for chunk " + cx + "," + cz + ": " + ex.getMessage());
                }
                world.chunks.put(World.key(cx, cz), c);
                break;
            }
            case "forget_level_chunk": {
                long v = b.i64();
                int cz = (int) (v >> 32), cx = (int) v;
                // Older layouts wrote z then x as two ints, which is the same as this long.
                world.chunks.remove(World.key(cx, cz));
                game.runOnMain(() -> game.renderer().unloadChunk(cx, cz));
                break;
            }
            case "light_update": {
                int cx = b.varInt(), cz = b.varInt();
                Chunk c = world.chunk(cx, cz);
                if (c == null) break;
                long changed = world.readLight(c, b);
                for (int i = 0; i < 64; i++) {
                    if ((changed & (1L << i)) == 0) continue;
                    int sy = i - 1;
                    c.markDirty(sy - 1); c.markDirty(sy); c.markDirty(sy + 1);
                }
                break;
            }
            case "set_time": {
                long gameTime = b.i64();
                int n = b.varInt();
                long day = -1;
                for (int i = 0; i < n; i++) {
                    int clock = b.varInt();
                    long ticks = b.varLong();
                    b.f32(); b.f32();
                    if (clock == overworldClock || (overworldClock < 0 && day < 0)) day = ticks;
                }
                if (day < 0) day = gameTime;
                final long dayTime = day;
                game.runOnMain(() -> game.setDayTime(dayTime));
                break;
            }
            case "chunk_batch_finished": {
                b.varInt();
                Out p = packet("play", "chunk_batch_received");
                if (p != null) send(p.f32(game.chunksPerTick));
                break;
            }
            case "block_update": {
                int[] pos = b.position();
                int state = b.varInt();
                world.set(pos[0], pos[1], pos[2], state);
                break;
            }
            case "section_blocks_update": {
                long sec = b.i64();
                int sx = (int) (sec >> 42), sy = (int) (sec << 44 >> 44), sz = (int) (sec << 22 >> 42);
                int n = b.varInt();
                for (int i = 0; i < n; i++) {
                    long rec = b.varLong();
                    int state = (int) (rec >>> 12);
                    int lx = (int) ((rec >>> 8) & 15), lz = (int) ((rec >>> 4) & 15), ly = (int) (rec & 15);
                    world.set((sx << 4) + lx, (sy << 4) + ly, (sz << 4) + lz, state);
                }
                break;
            }
            // ---------------- other players
            case "player_info_update": {
                int actions = b.u8(); // 8 actions fit in one byte (bit 0 = add player)
                int n = b.varInt();
                for (int i = 0; i < n; i++) {
                    UUID uuid = b.uuid();
                    if ((actions & 1) != 0) {          // ADD_PLAYER
                        String pname = b.str();
                        int props = b.varInt();
                        String textures = null;
                        for (int k = 0; k < props; k++) {
                            String pn = b.str();
                            String pv = b.str();
                            if (b.bool()) b.str(); // signature
                            if ("textures".equals(pn)) textures = pv;
                        }
                        entities.setProfile(uuid, pname, textures);
                    }
                    if ((actions & 2) != 0) {          // INITIALIZE_CHAT
                        if (b.bool()) {
                            b.uuid();
                            b.i64();
                            b.skip(b.varInt());
                            b.skip(b.varInt());
                        }
                    }
                    if ((actions & 4) != 0) b.varInt();                       // game mode
                    if ((actions & 8) != 0) b.bool();                         // listed
                    if ((actions & 16) != 0) b.varInt();                      // latency
                    if ((actions & 32) != 0) { if (b.bool()) Nbt.readAnonymous(b); } // display name
                    if ((actions & 64) != 0) b.varInt();                      // list order
                    if ((actions & 128) != 0) b.bool();                       // show hat
                }
                break;
            }
            case "player_info_remove": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) entities.removeProfile(b.uuid());
                break;
            }
            case "add_entity": {
                int id = b.varInt();
                UUID uuid = b.uuid();
                int type = b.varInt();
                if (type != Entities.PLAYER_TYPE_26_3) break; // only players are drawn
                double x = b.f64(), y = b.f64(), z = b.f64();
                skipLpVec3(b);
                float pitch = b.i8() * 360f / 256f, yaw = b.i8() * 360f / 256f, head = b.i8() * 360f / 256f;
                entities.add(id, uuid, x, y, z, yaw, pitch, head);
                break;
            }
            case "remove_entities": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) entities.remove(b.varInt());
                break;
            }
            case "move_entity_pos":
            case "move_entity_pos_rot": {
                Entities.Player p = entities.get(b.varInt());
                if (p == null) break;
                int props = b.varInt();
                int steps = props >>> 1;
                double dx = 0, dy = 0, dz = 0;
                if (steps <= 0) {
                    dx = b.i16() / 4096.0; dy = b.i16() / 4096.0; dz = b.i16() / 4096.0;
                } else {
                    for (int i = 0; i < steps && i < 64; i++) {
                        b.varInt(); // ticks
                        dx += b.i16() / 4096.0; dy += b.i16() / 4096.0; dz += b.i16() / 4096.0;
                    }
                }
                p.x += dx; p.y += dy; p.z += dz;
                if (name.equals("move_entity_pos_rot")) {
                    p.yaw = b.i8() * 360f / 256f;
                    p.pitch = b.i8() * 360f / 256f;
                }
                break;
            }
            case "move_entity_rot": {
                Entities.Player p = entities.get(b.varInt());
                if (p == null) break;
                b.bool(); // on ground
                p.yaw = b.i8() * 360f / 256f;
                p.pitch = b.i8() * 360f / 256f;
                break;
            }
            case "rotate_head": {
                Entities.Player p = entities.get(b.varInt());
                if (p != null) p.headYaw = b.i8() * 360f / 256f;
                break;
            }
            case "entity_position_sync": {
                Entities.Player p = entities.get(b.varInt());
                if (p == null) break;
                boolean stepped = b.varInt() == 1;
                double x, y, z;
                if (stepped) {
                    int n = b.varInt();
                    x = p.x; y = p.y; z = p.z;
                    for (int i = 0; i < n; i++) { x = b.f64(); y = b.f64(); z = b.f64(); b.varInt(); }
                } else {
                    x = b.f64(); y = b.f64(); z = b.f64();
                }
                p.x = x; p.y = y; p.z = z;
                p.yaw = b.f32();
                p.pitch = b.f32();
                break;
            }
            case "teleport_entity": {
                Entities.Player p = entities.get(b.varInt());
                if (p == null) break;
                double x = b.f64(), y = b.f64(), z = b.f64();
                b.f64(); b.f64(); b.f64();
                float yw = b.f32(), pt = b.f32();
                int flags = b.i32();
                p.x = (flags & 1) != 0 ? p.x + x : x;
                p.y = (flags & 2) != 0 ? p.y + y : y;
                p.z = (flags & 4) != 0 ? p.z + z : z;
                p.yaw = (flags & 8) != 0 ? p.yaw + yw : yw;
                p.pitch = (flags & 16) != 0 ? p.pitch + pt : pt;
                break;
            }

            // ---------------- inventory
            case "container_set_content": {
                int window = b.varInt();
                int state = b.varInt();
                int n = b.varInt();
                ItemStack[] arr = new ItemStack[Math.max(0, Math.min(n, 1024))];
                ItemStack carried = null;
                try {
                    for (int i = 0; i < arr.length; i++) arr[i] = items.read(b);
                    carried = items.read(b);
                } catch (ItemCodec.UnreadableItemException ex) {
                    game.debug(ex.getMessage() + " (some slots in this window will look empty)");
                }
                final ItemStack c = carried;
                game.runOnMain(() -> game.inventory().setContent(window, state, arr, c));
                break;
            }
            case "container_set_slot": {
                int window = b.varInt();
                int state = b.varInt();
                int slot = b.i16();
                ItemStack it;
                try { it = items.read(b); } catch (ItemCodec.UnreadableItemException ex) { game.debug(ex.getMessage()); it = ItemStack.of(ex.itemId, 1); }
                final ItemStack f = it;
                game.runOnMain(() -> game.inventory().setSlot(window, state, slot, f));
                break;
            }
            case "set_player_inventory": {
                int index = b.varInt();
                ItemStack it;
                try { it = items.read(b); } catch (ItemCodec.UnreadableItemException ex) { game.debug(ex.getMessage()); it = ItemStack.of(ex.itemId, 1); }
                final ItemStack f = it;
                game.runOnMain(() -> game.inventory().setPlayerInventory(index, f));
                break;
            }
            case "set_cursor_item": {
                ItemStack it;
                try { it = items.read(b); } catch (ItemCodec.UnreadableItemException ex) { it = ItemStack.of(ex.itemId, 1); }
                final ItemStack f = it;
                game.runOnMain(() -> game.inventory().carried = f);
                break;
            }
            case "open_screen": {
                int window = b.varInt();
                int type = b.varInt();
                String title = Nbt.formatted(Nbt.readAnonymous(b));
                game.runOnMain(() -> game.openContainer(window, type, title));
                break;
            }
            case "container_close": {
                int window = b.varInt();
                game.runOnMain(() -> game.serverClosedContainer(window));
                break;
            }
            case "command_suggestions": {
                int id = b.varInt();
                int start = b.varInt();
                int length = b.varInt();
                int n = b.varInt();
                List<String> matches = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    matches.add(b.str());
                    if (b.bool()) Nbt.readAnonymous(b); // tooltip
                }
                game.runOnMain(() -> game.onSuggestions(id, start, length, matches));
                break;
            }
            // ---------------- titles, boss bars, scoreboard, tab list
            case "set_title_text": { String t = Nbt.formatted(Nbt.readAnonymous(b)); game.runOnMain(() -> game.hudState().setTitle(t)); break; }
            case "set_subtitle_text": { String t = Nbt.formatted(Nbt.readAnonymous(b)); game.runOnMain(() -> game.hudState().setSubtitle(t)); break; }
            case "set_action_bar_text": { String t = Nbt.formatted(Nbt.readAnonymous(b)); game.actionBar(t); break; }
            case "set_titles_animation": { int in = b.i32(), stay = b.i32(), out = b.i32(); game.runOnMain(() -> game.hudState().setTimes(in, stay, out)); break; }
            case "clear_titles": { boolean reset = b.bool(); game.runOnMain(() -> game.hudState().clearTitles(reset)); break; }
            case "boss_event": {
                UUID id = b.uuid();
                int action = b.varInt();
                String t = null;
                float hp = -1;
                int color = -1;
                if (action == 0 || action == 3) t = Nbt.formatted(Nbt.readAnonymous(b));
                if (action == 0 || action == 2) hp = b.f32();
                if (action == 0 || action == 4) { color = b.varInt(); b.varInt(); }
                if (action == 0 || action == 5) b.u8();
                final String ft = t; final float fh = hp; final int fc = color;
                game.runOnMain(() -> game.hudState().boss(id, action, ft, fh, fc));
                break;
            }
            case "set_objective": {
                String obj = b.str();
                int action = b.i8();
                String display = null;
                if (action == 0 || action == 2) {
                    display = Nbt.formatted(Nbt.readAnonymous(b));
                    b.varInt();
                    if (b.bool()) skipNumberFormat(b);
                }
                final String fd = display;
                game.runOnMain(() -> game.hudState().objective(obj, action, fd));
                break;
            }
            case "set_display_objective": {
                int pos = b.varInt();
                String obj = b.str();
                if (pos == 1) game.runOnMain(() -> game.hudState().sidebar = obj);
                break;
            }
            case "set_score": {
                String owner = b.str(), obj = b.str();
                int value = b.varInt();
                String display = b.bool() ? Nbt.formatted(Nbt.readAnonymous(b)) : null;
                String fixed = null;
                if (b.bool()) fixed = readNumberFormat(b);
                final String fd = display, ff = fixed;
                game.runOnMain(() -> game.hudState().score(owner, obj, value, fd, ff));
                break;
            }
            case "reset_score": {
                String owner = b.str();
                String obj = b.bool() ? b.str() : null;
                game.runOnMain(() -> game.hudState().resetScore(owner, obj));
                break;
            }
            case "tab_list": {
                String header = Nbt.formatted(Nbt.readAnonymous(b)), footer = Nbt.formatted(Nbt.readAnonymous(b));
                game.runOnMain(() -> game.hudState().tabList(header, footer));
                break;
            }

            case "set_held_slot": {
                int slot = b.varInt();
                game.runOnMain(() -> game.setSelectedSlot(slot, false));
                break;
            }
            case "system_chat": {
                Object c = Nbt.readAnonymous(b);
                boolean overlay = b.remaining() > 0 && b.bool();
                String text = Nbt.formatted(c);
                if (overlay) game.actionBar(text);
                else game.chat(text);
                break;
            }
            case "player_chat":
                readPlayerChat(b);
                break;
            case "disguised_chat": {
                String msg = Nbt.formatted(Nbt.readAnonymous(b));
                int type = b.varInt();
                if (type == 0) { game.chat(msg); break; }
                String sender = Nbt.formatted(Nbt.readAnonymous(b));
                game.chat("\u00a7r<" + sender + "\u00a7r> " + msg);
                break;
            }
            case "start_configuration":
                send(packet("play", "configuration_acknowledged"));
                phase = "configuration";
                loadedSent = false;
                entities.clearAll();
                world.clear();
                game.runOnMain(() -> game.renderer().clearAll());
                game.status("Server is reconfiguring ...");
                break;
            case "disconnect":
                game.onDisconnect("Kicked: " + Nbt.text(Nbt.readAnonymous(b)));
                disconnect();
                break;
            default:
                break;
        }
    }

    /** Scoreboard number formats: 0 blank, 1 styled (NBT), 2 fixed text. Returns the fixed text, "" for blank, or null. */
    private static String readNumberFormat(Buf b) {
        int t = b.varInt();
        if (t == 0) return "";
        if (t == 1) { Nbt.readAnonymous(b); return null; }
        if (t == 2) return Nbt.formatted(Nbt.readAnonymous(b));
        throw new IllegalStateException("number format " + t);
    }

    private static void skipNumberFormat(Buf b) { readNumberFormat(b); }

    /** Skips the compact "low precision" velocity vector used by add_entity in 26.x. */
    private static void skipLpVec3(Buf b) {
        int first = b.u8();
        if (first == 0) return;
        b.u8();
        b.i32();
        if ((first & 4) == 4) b.varInt();
    }

    private void applyDimension(String dim, boolean clear) {
        int newMin = dim.equals("minecraft:overworld") ? -64 : 0;
        int newCount = dim.equals("minecraft:overworld") ? 24 : 16;
        entities.clear(); // other players are re-sent after a respawn or dimension change
        if (clear || newMin != world.minY) {
            world.clear();
            game.runOnMain(() -> game.renderer().clearAll());
        }
        world.minY = newMin;
        world.sectionCount = newCount;
    }

    private void readPlayerChat(Buf b) {
        b.varInt(); // global index
        b.uuid();   // sender
        b.varInt(); // index
        if (b.bool()) b.skip(256);
        String plain = b.str();
        b.i64(); b.i64();
        int prev = b.varInt();
        for (int i = 0; i < prev; i++) {
            int id = b.varInt();
            if (id == 0) b.skip(256);
        }
        String shown = plain;
        if (b.bool()) shown = Nbt.formatted(Nbt.readAnonymous(b));
        int filter = b.varInt();
        if (filter == 2) {
            int n = b.varInt();
            b.skip(n * 8);
        }
        int chatType = b.varInt();
        String sender = "?";
        if (chatType != 0) sender = Nbt.formatted(Nbt.readAnonymous(b));
        game.chat("\u00a7r<" + sender + "\u00a7r> " + shown);
    }
}
