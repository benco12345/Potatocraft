package potatocraft;

import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.opengl.GL;
import potatocraft.entity.Entities;
import potatocraft.inv.Inventory;
import potatocraft.inv.InventoryScreen;
import potatocraft.inv.ItemCodec;
import potatocraft.inv.ItemStack;
import potatocraft.inv.Items;
import potatocraft.net.ClientHandler;
import potatocraft.net.PacketIds;
import potatocraft.render.Hud;
import potatocraft.render.PlayerRenderer;
import potatocraft.render.SkinManager;
import potatocraft.render.Sky;
import potatocraft.render.TextureAtlas;
import potatocraft.render.Mesher;
import potatocraft.ui.Keys;
import potatocraft.ui.Menu;
import potatocraft.ui.TitleScreen;
import potatocraft.ui.HudState;
import potatocraft.ui.DialogScreen;
import potatocraft.render.Renderer;
import potatocraft.world.Blocks;
import potatocraft.world.World;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.system.MemoryUtil.NULL;

/** The window, game loop, player movement, input and HUD. */
public final class Game {
    public static final String VERSION = "1.1.2";

    // ---- settings
    public String host;
    public int port;
    public String username;
    private final TitleScreen title;
    private final HudState hudState = new HudState();
    /** A server dialog (plugin menu) currently shown, or null. */
    private DialogScreen dialog;
    /** True while on the title screen / server list (not connected). */
    private boolean onTitle = true;
    /** Join this server straight away (from the command line). */
    private final boolean autoJoin;
    public int renderDistance;
    public float chunksPerTick;
    private float sensitivity;
    private float fov;
    private final Config cfg;
    private final Menu menu;
    private final int protocol;

    // ---- systems
    private final World world;
    private final PacketIds ids;
    private final Items items;
    private final Entities entities = new Entities();
    private final boolean downloadSkins;
    private SkinManager skins;
    private final TextureAtlas atlas;
    private final Sky sky = new Sky();
    private PlayerRenderer playerRenderer;
    // camera of the last frame, used to place name tags on screen
    private double camX, camY, camZ, camYaw, camPitch, camAspect = 1;
    private boolean camValid;
    private double frameDt;
    private final Inventory inventory = new Inventory();
    private final InventoryScreen invScreen;
    private boolean invOpen;
    private double mouseX, mouseY; // window coordinates, always tracked
    private Renderer renderer;
    private final Hud hud = new Hud();
    private volatile ClientHandler net;
    private final ConcurrentLinkedQueue<Runnable> mainQueue = new ConcurrentLinkedQueue<>();
    private long window;

    // ---- player (touched by the main thread; teleports lock posLock)
    private final Object posLock = new Object();
    private double px, py, pz, vx, vy, vz;
    private float yaw, pitch;
    private boolean onGround, hCollision, flying, mayFly, sneaking, sprinting, inLiquid;
    private boolean hasSpawn;
    private int gameMode;
    private float health = 20;
    private int food = 20;
    private boolean dead;
    private int selectedSlot;

    // ---- interaction
    private int[] target; // x, y, z, face
    private int[] digPos;
    private double digStart;
    private boolean digStarted;
    private double lastBreak, lastPlace;
    private boolean leftDown, rightDown;

    // ---- ui state
    private volatile String status = "Starting ...";
    private volatile String disconnectReason;
    private volatile String actionBar;
    private volatile double actionBarTime;
    private final List<String[]> chatLines = new ArrayList<>(); // {text, timeSeconds}
    private boolean chatOpen;
    private final StringBuilder chatInput = new StringBuilder();
    private boolean showDebug = true;
    private boolean cursorCaptured;
    private double lastMouseX = Double.NaN, lastMouseY;
    private double lastSpaceTap;
    private final ArrayDeque<String> sentHistory = new ArrayDeque<>();
    private int historyIndex = -1;
    private int fps, frames;
    private double fpsTimer;

    // ---- command suggestions (chat)
    private List<String> rootCommands;          // commands this player may use, from the server
    private List<String> suggestions = new ArrayList<>();
    private int sugStart, sugLength, sugSelected = -1, sugRequestId, sugRootRequestId = -1;
    private String sugRequestedFor = null;
    private double inputChangedAt;
    private boolean inputDirty, suggestionsApplied;
    private double selectedNameTime;

    public Game(Config cfg, PacketIds ids, Blocks blocks, Items items) {
        this.host = cfg.host;
        this.port = cfg.port;
        this.username = cfg.username;
        this.cfg = cfg;
        this.menu = new Menu(cfg);
        this.autoJoin = cfg.autoJoin;
        this.title = new TitleScreen(cfg, new TitleScreen.Actions() {
            @Override public void join(String h, int p, String name) { joinServer(h, p, name); }
            @Override public void openSettings() { menu.openSettingsFromTitle(); }
            @Override public void quit() { cfg.save(); glfwSetWindowShouldClose(window, true); }
        });
        this.renderDistance = cfg.renderDistance;
        this.chunksPerTick = cfg.chunksPerTick;
        this.sensitivity = cfg.sensitivity;
        this.fov = cfg.fov;
        this.showDebug = cfg.showInfo;
        loadHistory();
        this.protocol = cfg.protocol;
        this.ids = ids;
        this.world = new World(blocks);
        this.items = items;
        this.atlas = new TextureAtlas(blocks);
        Mesher.textures = cfg.textures;
        Mesher.lighting = cfg.lighting;
        this.invScreen = new InventoryScreen(items, inventory);
        this.downloadSkins = cfg.downloadSkins;
    }

    // =========================================================== called from the network thread

    public void runOnMain(Runnable r) { mainQueue.add(r); }
    public Renderer renderer() { return renderer; }
    public Inventory inventory() { return inventory; }

    /** The server opened a chest, furnace, crafting table ... */
    public void openContainer(int window, int type, String title) {
        inventory.openContainer(window, type, title);
        chatOpen = false;
        invOpen = true;
        releaseCursor();
    }

    public void serverClosedContainer(int window) {
        if (window == inventory.containerId || window == 0) {
            inventory.closeContainer();
            if (invOpen) { invOpen = false; captureCursor(); }
        }
    }

    public void onSuggestions(int id, int start, int length, List<String> matches) {
        if (id == sugRootRequestId) {
            rootCommands = new ArrayList<>(matches);
            sugRootRequestId = -1;
        }
        if (id != sugRequestId || !chatOpen) return;
        suggestions = matches;
        sugStart = start;
        sugLength = length;
        sugSelected = matches.isEmpty() ? -1 : 0;
        suggestionsApplied = false;
    }

    private final InventoryScreen.Actions invActions = new InventoryScreen.Actions() {
        @Override public void click(int windowId, int stateId, int slot, int button, int mode) {
            if (net != null) net.sendContainerClick(windowId, stateId, slot, button, mode);
        }
        @Override public void creativeSet(int slot, ItemStack item) {
            if (net == null || gameMode != 1) return;
            net.sendCreativeSlot(slot, item);
            if (slot >= 0 && slot < inventory.player.length) inventory.player[slot] = item; // show it right away
        }
    };

    private void openInventory() {
        if (dead) return;
        invOpen = true;
        invScreen.creative = gameMode == 1;
        invScreen.searchFocused = false;
        releaseCursor();
    }

    private void closeInventory() {
        if (!invOpen) return;
        invOpen = false;
        invScreen.searchFocused = false;
        if (net != null) net.sendContainerClose(inventory.containerId >= 0 ? inventory.containerId : 0);
        inventory.closeContainer();
        captureCursor();
    }
    public void status(String s) { status = s; }
    public void debug(String s) { System.err.println("[net] " + s); }

    public void chat(String s) {
        if (s == null || s.isEmpty()) return;
        System.out.println("[chat] " + potatocraft.net.Nbt.strip(s));
        double t = glfwGetTime();
        synchronized (chatLines) {
            for (String line : s.split("\n")) {
                for (String part : wrapFormatted(line, 90)) chatLines.add(new String[]{part, Double.toString(t)});
            }
            while (chatLines.size() > 100) chatLines.remove(0);
        }
    }

    public HudState hudState() { return hudState; }

    public boolean declineResourcePacks() { return cfg.resourcePacks == 1; }

    /** A proxy or server asked us to move to another server: reconnect there with the same username. */
    public void transfer(String newHost, int newPort) {
        ClientHandler h = net;
        net = null;
        if (h != null) h.disconnect();
        host = newHost;
        port = newPort;
        connect();
    }

    private final DialogScreen.Actions dialogActions = new DialogScreen.Actions() {
        @Override public void command(String c) { if (net != null) net.sendDialogCommand(c); }
        @Override public void custom(String id, Object payload) {
            if (net != null) net.sendCustomClick(id, payload == null ? null : potatocraft.net.Nbt.writeAnonymous(payload));
        }
        @Override public void suggest(String c) { closeDialog(); openChat(c); ignoreNextChar = false; }
        @Override public void url(String u) {
            glfwSetClipboardString(window, u);
            chat("\u00a7eLink from the server (copied to clipboard): \u00a79\u00a7n" + u);
        }
        @Override public void copy(String t) { glfwSetClipboardString(window, t); chat("\u00a77Copied to clipboard."); }
        @Override public void close() { closeDialog(); }
        @Override public void open(Object d) { if (d instanceof java.util.Map) openDialog(d, "play"); }
    };

    /** A server dialog (plugin menu). */
    public void openDialog(Object nbt, String phase) {
        dialog = new DialogScreen(nbt, dialogActions);
        chatOpen = false;
        releaseCursor();
    }

    public void closeDialog() {
        if (dialog == null) return;
        dialog = null;
        if (!onTitle && !invOpen && !menu.isOpen() && hasSpawn) captureCursor();
    }

    /** Plain-text-length wrapping that keeps "§" colour codes (used by dialogs and chat). */
    public static List<String> wrap(String s, int max) { return wrapFormatted(s, max); }

    /** Splits text with "§" codes into lines of at most max visible characters, carrying the colour over. */
    static List<String> wrapFormatted(String s, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        String active = "";
        int visible = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00a7' && i + 1 < s.length()) {
                int len = s.charAt(i + 1) == '#' ? 8 : 2;
                String code = s.substring(i, Math.min(s.length(), i + len));
                char k = Character.toLowerCase(s.charAt(i + 1));
                if (k == 'r' || k == '#' || "0123456789abcdef".indexOf(k) >= 0) active = code;
                else active += code;
                line.append(code);
                i += len - 1;
                continue;
            }
            if (visible >= max) {
                out.add(line.toString());
                line.setLength(0);
                line.append(active);
                visible = 0;
            }
            line.append(c);
            visible++;
        }
        out.add(line.toString());
        return out;
    }

    public void actionBar(String s) {
        actionBar = s;
        actionBarTime = glfwGetTime();
    }

    public void onDisconnect(String reason) {
        if (disconnectReason == null) disconnectReason = reason;
        System.out.println("[net] " + reason);
    }

    /** Applies a server teleport and returns the new {x, y, z, yaw, pitch}. Flag bits: x, y, z, yaw, pitch are relative. */
    public double[] applyTeleport(double x, double y, double z, float yw, float pt, int flags) {
        synchronized (posLock) {
            px = (flags & 1) != 0 ? px + x : x;
            py = (flags & 2) != 0 ? py + y : y;
            pz = (flags & 4) != 0 ? pz + z : z;
            yaw = (flags & 8) != 0 ? yaw + yw : yw;
            pitch = (flags & 16) != 0 ? pitch + pt : pt;
            vx = vy = vz = 0;
            hasSpawn = true;
            return new double[]{px, py, pz, yaw, pitch};
        }
    }

    // =========================================================== called on the main thread (via runOnMain)

    public void setGameMode(int gm) {
        gameMode = gm;
        mayFly = gm == 1 || gm == 3;
        if (gm == 3) flying = true;
        if (!mayFly) flying = false;
    }

    public void setAbilities(boolean canFly, boolean isFlying) {
        mayFly = canFly || gameMode == 1 || gameMode == 3;
        flying = isFlying && mayFly;
    }

    public void setHealth(float hp, int f) {
        health = hp;
        food = f;
        if (hp <= 0 && gameMode != 1 && gameMode != 3) {
            dead = true;
            releaseCursor();
        }
    }

    public void onRespawned() {
        dead = false;
        health = 20;
    }

    public void setSelectedSlot(int slot, boolean tellServer) {
        if (slot < 0 || slot > 8) return;
        selectedSlot = slot;
        selectedNameTime = glfwGetTime();
        if (tellServer && net != null) net.sendHeldSlot(slot);
    }

    /** Copies the settings into the running game and saves them to potatocraft.properties. */
    private void applySettings() {
        renderDistance = cfg.renderDistance;
        chunksPerTick = cfg.chunksPerTick;
        sensitivity = cfg.sensitivity;
        fov = cfg.fov;
        showDebug = cfg.showInfo;
        if (window != NULL) glfwSwapInterval(cfg.vsync ? 1 : 0);
        if (skins != null) skins.setEnabled(cfg.downloadSkins);
        if (Mesher.textures != cfg.textures || Mesher.lighting != cfg.lighting) {
            Mesher.textures = cfg.textures;
            Mesher.lighting = cfg.lighting;
            if (renderer != null) { updateSkyDarken(); renderer.rebuildAll(); }
        }
        cfg.save();
    }

    // =========================================================== lifecycle

    public void run() {
        initWindow();
        renderer = new Renderer(world, Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() - 1)));
        skins = new SkinManager(downloadSkins);
        atlas.upload();
        invScreen.setTextures(world.blocks, atlas.textureId());
        playerRenderer = new PlayerRenderer(skins, entities);
        if (autoJoin) joinServer(host, port, username);
        else releaseCursor();
        loop();
        if (net != null) net.disconnect();
        renderer.shutdown();
        skins.shutdown();
        glfwDestroyWindow(window);
        glfwTerminate();
    }

    /** Start playing on a server (from the server list, after the username question). */
    private void joinServer(String h, int p, String name) {
        host = h;
        port = p;
        username = name;
        onTitle = false;
        connect();
        captureCursor();
    }

    /** Leave the server and go back to the server list (optionally showing why). */
    private void leaveServer(String message) {
        ClientHandler h = net;
        net = null;
        if (h != null) h.disconnect();
        disconnectReason = null;
        hasSpawn = false;
        dead = false;
        chatOpen = false;
        invOpen = false;
        world.clear();
        if (renderer != null) renderer.clearAll();
        inventory.clear();
        entities.clearAll();
        hudState.clearAll();
        dialog = null;
        onTitle = true;
        title.showServers();
        title.lastMessage = message;
        releaseCursor();
        glfwSetWindowTitle(window, "PotatoCraft " + VERSION);
    }

    private void connect() {
        glfwSetWindowTitle(window, "PotatoCraft " + VERSION + " - " + username + " @ " + host + (port == 25565 ? "" : ":" + port));
        disconnectReason = null;
        hasSpawn = false;
        dead = false;
        world.clear();
        if (renderer != null) renderer.clearAll();
        inventory.clear();
        entities.clearAll();
        hudState.clearAll();
        dialog = null;
        invOpen = false;
        rootCommands = null;
        ClientHandler h = new ClientHandler(this, world, ids, new ItemCodec(items), entities, host, port, username, protocol);
        net = h;
        Thread t = new Thread(h, "network");
        t.setDaemon(true);
        t.start();
    }

    private void initWindow() {
        GLFWErrorCallback.createPrint(System.err).set();
        if (!glfwInit()) throw new IllegalStateException("Could not start GLFW (no display?)");
        glfwDefaultWindowHints();
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_RESIZABLE, GLFW_TRUE);
        window = glfwCreateWindow(854, 480, "PotatoCraft " + VERSION, NULL, NULL);
        if (window == NULL) throw new IllegalStateException("Could not open a window. Is OpenGL 1.5 or newer available?");
        GLFWVidMode vid = glfwGetVideoMode(glfwGetPrimaryMonitor());
        if (vid != null) glfwSetWindowPos(window, (vid.width() - 854) / 2, (vid.height() - 480) / 2);
        glfwMakeContextCurrent(window);
        glfwSwapInterval(cfg.vsync ? 1 : 0); // vsync stops a weak PC from burning CPU on frames nobody sees
        glfwShowWindow(window);
        GL.createCapabilities();

        glfwSetKeyCallback(window, (w, key, sc, action, mods) -> onKey(key, action, mods));
        glfwSetCharCallback(window, (w, cp) -> onChar(cp));
        glfwSetMouseButtonCallback(window, (w, button, action, mods) -> onMouseButton(button, action));
        glfwSetScrollCallback(window, (w, dx, dy) -> {
            if (menu.isOpen()) {
                double[] m = mouseFb();
                if (menu.scroll(m[0], m[1], dy) == Menu.Result.CHANGED) applySettings();
                return;
            }
            if (onTitle) { title.scroll(dy); return; }
            if (invOpen) { invScreen.scroll(dy); return; }
            if (!chatOpen && dy != 0) setSelectedSlot(Math.floorMod(selectedSlot - (int) Math.signum(dy), 9), true);
        });
        glfwSetCursorPosCallback(window, (w, x, y) -> onMouseMove(x, y));
        glfwSetWindowFocusCallback(window, (w, focused) -> {
            if (focused) return;
            boolean playing = cursorCaptured && !chatOpen && !invOpen && disconnectReason == null && !onTitle;
            releaseCursor();
            if (playing) menu.openPause(); // like vanilla: alt-tab opens the game menu
        });

        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glEnable(GL_CULL_FACE);
        glCullFace(GL_BACK);
        glShadeModel(GL_FLAT);
        glDisable(GL_LIGHTING);
        glDisable(GL_DITHER);
        glHint(GL_FOG_HINT, GL_FASTEST);
        glHint(GL_PERSPECTIVE_CORRECTION_HINT, GL_FASTEST);
    }

    private void captureCursor() {
        if (dead || invOpen || menu.isOpen() || onTitle || dialog != null) return;
        glfwSetInputMode(window, GLFW_CURSOR, GLFW_CURSOR_DISABLED);
        cursorCaptured = true;
        lastMouseX = Double.NaN;
    }

    private void releaseCursor() {
        if (window == NULL) return;
        glfwSetInputMode(window, GLFW_CURSOR, GLFW_CURSOR_NORMAL);
        cursorCaptured = false;
        leftDown = rightDown = false;
    }

    private void loop() {
        double last = glfwGetTime();
        double tickAcc = 0;
        captureCursor();
        while (!glfwWindowShouldClose(window)) {
            glfwPollEvents();
            Runnable r;
            while ((r = mainQueue.poll()) != null) r.run();

            double now = glfwGetTime();
            double dt = Math.min(0.25, now - last);
            last = now;
            tickAcc += dt;
            int ticks = 0;
            while (tickAcc >= 0.05 && ticks < 5) {
                tick(now);
                tickAcc -= 0.05;
                ticks++;
            }
            if (ticks == 5) tickAcc = 0;

            frameDt = dt;
            render(now, (float) (tickAcc / 0.05));
            glfwSwapBuffers(window);
            if (!cfg.vsync && cfg.maxFps > 0) {
                // frame limiter: sleeping keeps a weak CPU cool and leaves time for chunk building
                double target = 1.0 / cfg.maxFps, spent = glfwGetTime() - now;
                if (spent < target) {
                    try { Thread.sleep((long) ((target - spent) * 1000)); } catch (InterruptedException ignored) { }
                }
            }

            frames++;
            if (now - fpsTimer >= 1) {
                fps = frames;
                frames = 0;
                fpsTimer = now;
            }
        }
    }

    // =========================================================== input

    private void onKey(int key, int action, int mods) {
        if (action == GLFW_RELEASE) return;
        if (chatOpen) { chatKey(key, action, mods); return; }
        if (action != GLFW_PRESS) return;

        if (onTitle && !menu.isOpen()) {
            title.key(key, (mods & GLFW_MOD_CONTROL) != 0, glfwGetClipboardString(window));
            return;
        }
        if (dialog != null && disconnectReason == null) {
            if (key == GLFW_KEY_ESCAPE) dialog.escape();
            else if (key == GLFW_KEY_ENTER || key == GLFW_KEY_KP_ENTER) dialog.enter();
            else if (key == GLFW_KEY_BACKSPACE) dialog.backspace();
            else if (key == GLFW_KEY_V && (mods & GLFW_MOD_CONTROL) != 0) dialog.paste(glfwGetClipboardString(window));
            return;
        }
        if (disconnectReason != null) {
            if (key == GLFW_KEY_R) connect();
            if (key == GLFW_KEY_ENTER || key == GLFW_KEY_ESCAPE) leaveServer(disconnectReason);
            return;
        }
        if (!hasSpawn && !menu.isOpen()) { // still connecting or loading: Esc cancels
            if (key == GLFW_KEY_ESCAPE) leaveServer(null);
            return;
        }
        if (invOpen) { inventoryKey(key, mods); return; }
        if (menu.isOpen()) {
            if (menu.isWaitingForKey()) {
                if (menu.keyPressed(key) == Menu.Result.CHANGED) applySettings();
                return;
            }
            if (key == GLFW_KEY_ESCAPE && menu.back() == Menu.Result.RESUME) captureCursor();
            return;
        }

        // rebindable controls (Settings > Controls)
        if (key == bind(Keys.DROP)) {
            if (net != null && cursorCaptured) net.sendDig((mods & GLFW_MOD_CONTROL) != 0 ? 3 : 4, 0, 0, 0, 0); // 3 = whole stack, 4 = one
            return;
        }
        if (key == bind(Keys.INVENTORY)) { if (net != null && net.inPlay() && hasSpawn) openInventory(); return; }
        if (key == bind(Keys.CHAT)) { openChat(""); return; }
        if (key == bind(Keys.COMMAND)) { openChat("/"); return; }
        if (key == bind(Keys.FLY)) { toggleFly(); return; }
        if (key == bind(Keys.INFO)) { cfg.showInfo = !cfg.showInfo; applySettings(); return; }
        if (key == bind(Keys.JUMP)) {
            double now = glfwGetTime();
            if (now - lastSpaceTap < 0.3) toggleFly(); // double-tap jump toggles flying, like vanilla
            lastSpaceTap = now;
            return;
        }

        switch (key) {
            case GLFW_KEY_ESCAPE:
                releaseCursor();
                menu.openPause();
                break;
            case GLFW_KEY_R:
                if (dead && net != null) net.sendRespawn();
                break;
            case GLFW_KEY_EQUAL:
            case GLFW_KEY_KP_ADD:
                cfg.renderDistance = Math.min(16, cfg.renderDistance + 1);
                applySettings();
                break;
            case GLFW_KEY_MINUS:
            case GLFW_KEY_KP_SUBTRACT:
                cfg.renderDistance = Math.max(2, cfg.renderDistance - 1);
                applySettings();
                break;
            default:
                if (key >= GLFW_KEY_1 && key <= GLFW_KEY_9) setSelectedSlot(key - GLFW_KEY_1, true);
        }
    }

    private void inventoryKey(int key, int mods) {
        double[] m = mouseFb();
        if (invScreen.searchFocused) {
            if (key == GLFW_KEY_ESCAPE || key == GLFW_KEY_ENTER) invScreen.searchFocused = false;
            else if (key == GLFW_KEY_BACKSPACE && invScreen.search.length() > 0) invScreen.search.setLength(invScreen.search.length() - 1);
            return;
        }
        if (key == bind(Keys.INVENTORY) || key == GLFW_KEY_ESCAPE) { closeInventory(); return; }
        if (key >= GLFW_KEY_1 && key <= GLFW_KEY_9) { invScreen.hotbarKey(m[0], m[1], key - GLFW_KEY_1, invActions); return; }
        if (key == bind(Keys.SWAP_OFFHAND)) { invScreen.hotbarKey(m[0], m[1], 40, invActions); return; }
        if (key == bind(Keys.DROP)) { invScreen.dropKey(m[0], m[1], (mods & GLFW_MOD_CONTROL) != 0, invActions); return; }
        if (key == GLFW_KEY_DELETE || key == GLFW_KEY_X) invScreen.clearKey(m[0], m[1], invActions);
    }

    private void chatKey(int key, int action, int mods) {
        switch (key) {
            case GLFW_KEY_ESCAPE:
                closeChat();
                break;
            case GLFW_KEY_ENTER:
            case GLFW_KEY_KP_ENTER: {
                String msg = chatInput.toString().trim();
                if (!msg.isEmpty() && !msg.equals("/")) {
                    if (net != null) net.sendChat(msg);
                    sentHistory.remove(msg);       // no duplicates: the latest use moves to the top
                    sentHistory.addFirst(msg);
                    while (sentHistory.size() > 100) sentHistory.removeLast();
                    saveHistory();
                }
                closeChat();
                break;
            }
            case GLFW_KEY_BACKSPACE:
                if (chatInput.length() > 0) { chatInput.setLength(chatInput.length() - 1); historyIndex = -1; inputChanged(); }
                break;
            case GLFW_KEY_TAB:
                applySuggestion((mods & GLFW_MOD_SHIFT) != 0 ? -1 : 1);
                break;
            case GLFW_KEY_UP:
            case GLFW_KEY_DOWN: {
                // Suggestions take the arrows only once you've typed part of a command and aren't
                // browsing history; otherwise Up brings back what you sent before (latest first).
                boolean typing = chatInput.length() > 1 && chatInput.charAt(0) == '/' && historyIndex < 0;
                if (typing && !suggestions.isEmpty()) {
                    int d = key == GLFW_KEY_UP ? -1 : 1;
                    sugSelected = Math.floorMod(sugSelected + d, suggestions.size());
                    break;
                }
                List<String> hist = new ArrayList<>();
                for (String h : sentHistory) if (!chatStartedAsCommand || h.startsWith("/")) hist.add(h);
                if (hist.isEmpty()) break;
                historyIndex += key == GLFW_KEY_UP ? 1 : -1;
                historyIndex = Math.max(-1, Math.min(hist.size() - 1, historyIndex));
                chatInput.setLength(0);
                if (historyIndex >= 0) chatInput.append(hist.get(historyIndex));
                else if (chatStartedAsCommand) chatInput.append('/');
                suggestions = new ArrayList<>();
                inputDirty = false;
                sugRequestedFor = chatInput.toString();
                break;
            }
            case GLFW_KEY_V:
                if ((mods & GLFW_MOD_CONTROL) != 0) {
                    String clip = glfwGetClipboardString(window);
                    if (clip != null) { chatInput.append(clip.replace("\n", " ")); inputChanged(); }
                }
                break;
            default: break;
        }
    }

    private void closeChat() {
        chatOpen = false;
        chatInput.setLength(0);
        suggestions = new ArrayList<>();
        sugSelected = -1;
        captureCursor();
    }

    private void inputChanged() {
        inputDirty = true;
        suggestionsApplied = false;
        inputChangedAt = glfwGetTime();
    }

    /** Tab: put the selected suggestion into the input; pressing again cycles. */
    private void applySuggestion(int dir) {
        if (suggestions.isEmpty()) return;
        if (suggestionsApplied) sugSelected = Math.floorMod(sugSelected + dir, suggestions.size());
        if (sugSelected < 0) sugSelected = 0;
        String m = suggestions.get(sugSelected);
        int s = Math.min(sugStart, chatInput.length());
        int e = Math.min(sugStart + sugLength, chatInput.length());
        chatInput.replace(s, e, m);
        sugLength = m.length();
        suggestionsApplied = true;
    }

    /** Sends suggestion requests while typing a command (a short pause first so we don't spam the server). */
    private void updateSuggestions(double now) {
        if (!chatOpen || net == null || !net.inPlay()) return;
        if (rootCommands == null && sugRootRequestId < 0) {
            sugRootRequestId = ++sugRequestId;
            net.sendCommandSuggestion(sugRootRequestId, "/");
        }
        String text = chatInput.toString();
        if (!text.startsWith("/")) { suggestions = new ArrayList<>(); return; }
        if (inputDirty && now - inputChangedAt > 0.12 && !text.equals(sugRequestedFor)) {
            inputDirty = false;
            sugRequestedFor = text;
            net.sendCommandSuggestion(++sugRequestId, text);
        }
    }

    private void toggleFly() {
        if (!mayFly || gameMode == 3) return;
        flying = !flying;
        if (net != null) net.sendFlying(flying);
    }

    private boolean ignoreNextChar;
    private boolean chatStartedAsCommand;

    private static java.nio.file.Path historyFile() { return Config.file().resolveSibling("potatocraft-history.txt"); }

    private void loadHistory() {
        try {
            java.nio.file.Path f = historyFile();
            if (!java.nio.file.Files.exists(f)) return;
            for (String line : java.nio.file.Files.readAllLines(f, java.nio.charset.StandardCharsets.UTF_8)) {
                if (!line.isBlank() && sentHistory.size() < 100) sentHistory.addLast(line);
            }
        } catch (Exception e) {
            System.err.println("Could not read chat history: " + e.getMessage());
        }
    }

    private void saveHistory() {
        try {
            java.nio.file.Files.write(historyFile(), new ArrayList<>(sentHistory), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            System.err.println("Could not save chat history: " + e.getMessage());
        }
    }
    private double chatOpenedAt;

    private void openChat(String start) {
        chatOpen = true;
        chatStartedAsCommand = start.startsWith("/");
        historyIndex = -1;
        chatInput.setLength(0);
        chatInput.append(start);
        suggestions = new ArrayList<>();
        sugRequestedFor = null;
        inputChanged();
        ignoreNextChar = true; // the key that opened chat also fires a char event
        chatOpenedAt = glfwGetTime();
        releaseCursor();
    }

    private void onChar(int cp) {
        if (onTitle && !menu.isOpen()) { title.typed(cp); return; }
        if (dialog != null) { dialog.typed(cp); return; }
        if (invOpen && invScreen.searchFocused) {
            if (invScreen.search.length() < 40) invScreen.search.appendCodePoint(cp);
            return;
        }
        if (!chatOpen) return;
        if (ignoreNextChar) {
            ignoreNextChar = false;
            // the key that opened chat also sends its letter in the same moment; skip only that one
            if (glfwGetTime() - chatOpenedAt < 0.05) return;
        }
        if (chatInput.length() < 256) { chatInput.appendCodePoint(cp); historyIndex = -1; inputChanged(); }
    }

    /** Mouse position in framebuffer pixels (the HUD's coordinates). */
    private double[] mouseFb() {
        int[] ww = new int[1], wh = new int[1], fw = new int[1], fh = new int[1];
        glfwGetWindowSize(window, ww, wh);
        glfwGetFramebufferSize(window, fw, fh);
        double sx = ww[0] > 0 ? fw[0] / (double) ww[0] : 1, sy = wh[0] > 0 ? fh[0] / (double) wh[0] : 1;
        return new double[]{mouseX * sx, mouseY * sy};
    }

    private void onMouseButton(int button, int action) {
        if (onTitle && !menu.isOpen()) {
            if (action == GLFW_PRESS && button == GLFW_MOUSE_BUTTON_LEFT) { double[] m = mouseFb(); title.click(m[0], m[1]); }
            return;
        }
        if (disconnectReason != null) {
            if (action == GLFW_PRESS) leaveServer(disconnectReason);
            return;
        }
        if (dialog != null) {
            if (action == GLFW_PRESS && button == GLFW_MOUSE_BUTTON_LEFT) { double[] m = mouseFb(); dialog.click(m[0], m[1]); }
            return;
        }
        if (chatOpen) return;
        if (menu.isOpen()) {
            if (action != GLFW_PRESS || button != GLFW_MOUSE_BUTTON_LEFT) return;
            double[] m = mouseFb();
            switch (menu.click(m[0], m[1])) {
                case RESUME: captureCursor(); break;
                case QUIT: cfg.save(); glfwSetWindowShouldClose(window, true); break;
                case DISCONNECT: leaveServer(null); break;
                case CHANGED: applySettings(); break;
                default: break;
            }
            return;
        }
        if (invOpen) {
            if (action == GLFW_PRESS) {
                double[] m = mouseFb();
                boolean shift = glfwGetKey(window, GLFW_KEY_LEFT_SHIFT) == GLFW_PRESS || glfwGetKey(window, GLFW_KEY_RIGHT_SHIFT) == GLFW_PRESS;
                invScreen.mouseClick(m[0], m[1], button, shift, selectedSlot, invActions);
            }
            return;
        }
        if (!cursorCaptured) {
            if (action == GLFW_PRESS && !dead) captureCursor();
            return;
        }
        boolean down = action == GLFW_PRESS;
        if (button == GLFW_MOUSE_BUTTON_LEFT) {
            leftDown = down;
            if (down) lastBreak = 0;
            else abortDig();
        } else if (button == GLFW_MOUSE_BUTTON_RIGHT) {
            rightDown = down;
            if (down) lastPlace = 0;
        }
    }

    private void onMouseMove(double x, double y) {
        mouseX = x;
        mouseY = y;
        if (!cursorCaptured) { lastMouseX = Double.NaN; return; }
        if (Double.isNaN(lastMouseX)) { lastMouseX = x; lastMouseY = y; return; }
        double dx = x - lastMouseX, dy = y - lastMouseY;
        lastMouseX = x;
        lastMouseY = y;
        synchronized (posLock) {
            yaw += (float) (dx * sensitivity);
            pitch = Math.max(-90f, Math.min(90f, pitch + (float) (dy * sensitivity)));
        }
    }

    private boolean key(int k) { return k > 0 && glfwGetKey(window, k) == GLFW_PRESS; }

    private int bind(int action) { return cfg.keys[action]; }

    // =========================================================== simulation (20 ticks per second)

    private boolean solidAt(int x, int y, int z) {
        int s = world.get(x, y, z);
        if (s < 0) return true;
        return world.blocks.solid(s);
    }

    private boolean layerSolid(int axis, int layer, double[] min, double[] max) {
        int a = (axis + 1) % 3, b = (axis + 2) % 3;
        int a0 = (int) Math.floor(min[a] + 1e-7), a1 = (int) Math.floor(max[a] - 1e-7);
        int b0 = (int) Math.floor(min[b] + 1e-7), b1 = (int) Math.floor(max[b] - 1e-7);
        int[] p = new int[3];
        p[axis] = layer;
        for (int i = a0; i <= a1; i++) {
            for (int j = b0; j <= b1; j++) {
                p[a] = i;
                p[b] = j;
                if (solidAt(p[0], p[1], p[2])) return true;
            }
        }
        return false;
    }

    /** Moves the player's box along one axis, stopping at solid blocks. Returns the distance actually moved. */
    private double sweep(int axis, double d) {
        if (d == 0) return 0;
        double h = sneaking && !flying ? 1.5 : 1.8;
        double[] min = {px - 0.3, py, pz - 0.3};
        double[] max = {px + 0.3, py + h, pz + 0.3};
        if (d > 0) {
            int start = (int) Math.ceil(max[axis] - 1e-7);
            int end = (int) Math.floor(max[axis] + d - 1e-7);
            for (int l = start; l <= end; l++) if (layerSolid(axis, l, min, max)) return Math.max(0, l - max[axis] - 1e-6);
        } else {
            int start = (int) Math.floor(min[axis] + 1e-7) - 1;
            int end = (int) Math.floor(min[axis] + d);
            for (int l = start; l >= end; l--) if (layerSolid(axis, l, min, max)) return Math.min(0, (l + 1) - min[axis] + 1e-6);
        }
        return d;
    }

    private void tick(double now) {
        if (net == null || !net.inPlay() || !hasSpawn) return;
        sky.dayTime = (sky.dayTime + 1) % 24000; // the server corrects this about once a second
        updateSkyDarken();
        boolean canMove = cursorCaptured && !chatOpen && !dead && !invOpen;
        synchronized (posLock) {
            int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
            if (!world.isLoaded(bx, bz)) {
                // Wait for the server to send the chunk we stand in, like vanilla does.
                // Still exactly one move + one tick-end per tick: servers kick for two positions in one tick.
                net.sendMove(px, py, pz, yaw, pitch, onGround, false);
                net.sendTickEnd();
                return;
            }
            float fwd = 0, strafe = 0;
            boolean jump = false, down = false;
            if (canMove) {
                if (key(bind(Keys.FORWARD))) fwd += 1;
                if (key(bind(Keys.BACK))) fwd -= 1;
                if (key(bind(Keys.RIGHT))) strafe += 1;
                if (key(bind(Keys.LEFT))) strafe -= 1;
                jump = key(bind(Keys.JUMP));
                down = key(bind(Keys.SNEAK));
                if (key(bind(Keys.SPRINT)) && fwd > 0) sprinting = true;
            }
            if (fwd <= 0) sprinting = false;
            sneaking = down && !flying;

            int liquidState = world.get(bx, (int) Math.floor(py + 0.4), bz);
            inLiquid = world.blocks.kind(liquidState) == Blocks.LIQUID;

            double yr = Math.toRadians(yaw);
            double fx = -Math.sin(yr), fz = Math.cos(yr);
            double rx = -Math.cos(yr), rz = -Math.sin(yr);
            double mx = fx * fwd + rx * strafe, mz = fz * fwd + rz * strafe;
            double len = Math.sqrt(mx * mx + mz * mz);
            if (len > 0) { mx /= len; mz /= len; }

            double speed;
            if (flying) speed = sprinting ? 1.0 : 0.55;
            else if (sneaking) speed = 0.065;
            else speed = sprinting ? 0.28 : 0.216;
            if (inLiquid && !flying) speed *= 0.45;

            if (flying) {
                vx = mx * speed;
                vz = mz * speed;
                vy = jump ? 0.45 : down ? -0.45 : 0;
            } else {
                double control = onGround || inLiquid ? 1.0 : 0.25;
                vx += (mx * speed - vx) * control;
                vz += (mz * speed - vz) * control;
                if (inLiquid) {
                    vy = jump ? Math.min(vy + 0.06, 0.15) : Math.max(vy - 0.02, -0.15);
                } else if (jump && onGround) {
                    vy = 0.42; // vanilla jump: move first, gravity after, peaks at about 1.25 blocks
                }
            }

            boolean noclip = gameMode == 3;
            double dy = noclip ? vy : sweep(1, vy);
            py += dy;
            boolean hitY = dy != vy;
            onGround = hitY && vy < 0;
            if (hitY) vy = 0;

            double dx = noclip ? vx : sweep(0, vx);
            px += dx;
            double dz = noclip ? vz : sweep(2, vz);
            pz += dz;
            hCollision = dx != vx || dz != vz;
            if (dx != vx) vx = 0;
            if (dz != vz) vz = 0;

            // gravity is applied after moving, like vanilla
            if (!flying && !inLiquid) {
                vy = (vy - 0.08) * 0.98;
                if (vy < -3.92) vy = -3.92;
            }
            // auto-jump onto one-block steps
            if (hCollision && onGround && !flying && len > 0 && !sneaking) vy = 0.42;

            if (py < world.minY - 64) py = world.minY - 64;
            net.sendMove(px, py, pz, yaw, pitch, onGround, hCollision);
        }
        net.sendTickEnd();
        interact(now);
    }

    private void abortDig() {
        if (digPos != null && digStarted && gameMode != 1 && net != null) net.sendDig(1, digPos[0], digPos[1], digPos[2], 0);
        digPos = null;
        digStarted = false;
    }

    private void interact(double now) {
        target = raycast(gameMode == 1 ? 5.0 : 4.5);
        if (dead || gameMode == 3) return;

        if (leftDown) {
            if (target == null) { abortDig(); }
            else if (gameMode == 1) {
                if (now - lastBreak > 0.3) {
                    net.sendDig(0, target[0], target[1], target[2], target[3]);
                    net.sendSwing();
                    lastBreak = now;
                }
            } else {
                boolean same = digPos != null && digPos[0] == target[0] && digPos[1] == target[1] && digPos[2] == target[2];
                if (!same) {
                    abortDig();
                    digPos = new int[]{target[0], target[1], target[2]};
                    digStart = now;
                    digStarted = true;
                    net.sendDig(0, target[0], target[1], target[2], target[3]);
                }
                net.sendSwing();
                int state = world.get(target[0], target[1], target[2]);
                float need = state >= 0 && state < world.blocks.breakSeconds.length ? world.blocks.breakSeconds[state] : 7.5f;
                if (digStarted && now - digStart >= need) {
                    net.sendDig(2, target[0], target[1], target[2], target[3]);
                    digPos = null;
                    digStarted = false;
                }
            }
        }
        if (rightDown && target != null && now - lastPlace > 0.25) {
            net.sendUseItemOn(target[0], target[1], target[2], target[3]);
            lastPlace = now;
        }
    }

    private double eyeHeight() { return sneaking ? 1.27 : 1.62; }

    /** Voxel ray cast from the eye. Returns {x, y, z, face} with protocol face ids, or null. */
    private int[] raycast(double reach) {
        double ox = px, oy = py + eyeHeight(), oz = pz;
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        double dx = -Math.sin(yr) * Math.cos(pr), dy = -Math.sin(pr), dz = Math.cos(yr) * Math.cos(pr);
        int x = (int) Math.floor(ox), y = (int) Math.floor(oy), z = (int) Math.floor(oz);
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double tdx = dx == 0 ? Double.MAX_VALUE : Math.abs(1 / dx);
        double tdy = dy == 0 ? Double.MAX_VALUE : Math.abs(1 / dy);
        double tdz = dz == 0 ? Double.MAX_VALUE : Math.abs(1 / dz);
        double tmx = dx == 0 ? Double.MAX_VALUE : ((dx > 0 ? (x + 1 - ox) : (ox - x)) * tdx);
        double tmy = dy == 0 ? Double.MAX_VALUE : ((dy > 0 ? (y + 1 - oy) : (oy - y)) * tdy);
        double tmz = dz == 0 ? Double.MAX_VALUE : ((dz > 0 ? (z + 1 - oz) : (oz - z)) * tdz);
        int face = -1;
        double t = 0;
        while (t <= reach) {
            int s = world.get(x, y, z);
            if (s > 0) {
                byte k = world.blocks.kind(s);
                if (k != Blocks.AIR && k != Blocks.LIQUID && face >= 0) return new int[]{x, y, z, face};
            }
            if (tmx < tmy && tmx < tmz) {
                x += sx; t = tmx; tmx += tdx; face = sx > 0 ? 4 : 5;
            } else if (tmy < tmz) {
                y += sy; t = tmy; tmy += tdy; face = sy > 0 ? 0 : 1;
            } else {
                z += sz; t = tmz; tmz += tdz; face = sz > 0 ? 2 : 3;
            }
        }
        return null;
    }

    // =========================================================== drawing

    private void render(double now, float partial) {
        int[] w = new int[1], h = new int[1];
        glfwGetFramebufferSize(window, w, h);
        int fw = Math.max(1, w[0]), fh = Math.max(1, h[0]);
        glViewport(0, 0, fw, fh);

        boolean inNether = world.minY == 0 && world.sectionCount == 16;
        float[] skyC = inNether ? new float[]{0.2f, 0.05f, 0.05f} : sky.skyColor();
        float[] fogC = inNether ? new float[]{0.25f, 0.08f, 0.08f} : sky.fogColor();
        float sr = fogC[0], sg = fogC[1], sb = fogC[2];
        glClearColor(fogC[0] * 0.5f + skyC[0] * 0.5f, fogC[1] * 0.5f + skyC[1] * 0.5f, fogC[2] * 0.5f + skyC[2] * 0.5f, 1f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

        double cx, cy, cz;
        float cyaw, cpitch;
        synchronized (posLock) {
            cx = px + vx * partial;
            cy = py + (onGround ? 0 : vy * partial) + eyeHeight();
            cz = pz + vz * partial;
            cyaw = yaw;
            cpitch = pitch;
        }

        if (net != null && net.inPlay() && hasSpawn) {
            updateSuggestions(now);
            renderer.schedule(cx, cz, renderDistance);
            renderer.upload(4_000_000L);

            float aspect = fw / (float) fh;
            float far = renderDistance * 16 + 32;
            glMatrixMode(GL_PROJECTION);
            glLoadIdentity();
            double top = 0.05 * Math.tan(Math.toRadians(fov / 2));
            glFrustum(-top * aspect, top * aspect, -top, top, 0.05, far);
            glMatrixMode(GL_MODELVIEW);
            glLoadIdentity();
            glRotatef(cpitch, 1, 0, 0);
            glRotatef(cyaw + 180, 0, 1, 0);

            if (!inNether) {
                drawSkyDome(skyC, fogC);
                sky.drawSunMoon();
            }

            if (cfg.fog) glEnable(GL_FOG); else glDisable(GL_FOG);
            glFogi(GL_FOG_MODE, GL_LINEAR);
            glFogf(GL_FOG_START, renderDistance * 16 * 0.55f);
            glFogf(GL_FOG_END, renderDistance * 16 - 2);
            glFogfv(GL_FOG_COLOR, new float[]{sr, sg, sb, 1});

            double yr = Math.toRadians(cyaw), pr = Math.toRadians(cpitch);
            float fx = (float) (-Math.sin(yr) * Math.cos(pr)), fy = (float) -Math.sin(pr), fz = (float) (Math.cos(yr) * Math.cos(pr));
            double tanV = Math.tan(Math.toRadians(fov / 2));
            float cosLimit = (float) Math.cos(Math.atan(tanV * Math.sqrt(1 + aspect * aspect)));
            renderer.draw(cx, cy, cz, fx, fy, fz, renderDistance, cosLimit, atlas.textureId());
            playerRenderer.update(frameDt);
            playerRenderer.draw(cx, cy, cz, renderDistance * 16.0);
            if (cfg.clouds && !inNether) sky.drawClouds(cx, cy, cz, renderDistance, now, cfg.fog);
            glDisable(GL_FOG);
            camX = cx; camY = cy; camZ = cz; camYaw = cyaw; camPitch = cpitch; camAspect = aspect;
            camValid = true;

            int[] t = target;
            if (t != null) drawOutline(t[0] - cx, t[1] - cy, t[2] - cz);
        }

        hud.begin(fw, fh);
        hud.scale = cfg.guiScale == 1 ? 1.5f : cfg.guiScale == 2 ? 2f : cfg.guiScale == 3 ? 3f : (fh >= 900 ? 3f : 2f);
        drawHud(now, fw, fh);
        if (dialog != null && !onTitle && disconnectReason == null) {
            double[] m = mouseFb();
            dialog.draw(hud, fw, fh, m[0], m[1]);
        }
        hud.end();
    }

    /** Sky gradient: sky colour overhead fading to the fog colour at the horizon. */
    private void drawSkyDome(float[] top, float[] horizon) {
        glDisable(GL_FOG);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glBegin(GL_QUADS);
        int n = 16;
        for (int i = 0; i < n; i++) {
            double a0 = i * Math.PI * 2 / n, a1 = (i + 1) * Math.PI * 2 / n;
            float x0 = (float) Math.cos(a0) * 100, z0 = (float) Math.sin(a0) * 100, x1 = (float) Math.cos(a1) * 100, z1 = (float) Math.sin(a1) * 100;
            glColor3f(horizon[0], horizon[1], horizon[2]);
            glVertex3f(x0, -10, z0);
            glVertex3f(x1, -10, z1);
            glColor3f(top[0], top[1], top[2]);
            glVertex3f(x1 * 0.3f, 60, z1 * 0.3f);
            glVertex3f(x0 * 0.3f, 60, z0 * 0.3f);
        }
        glEnd();
        glEnable(GL_CULL_FACE);
        glEnable(GL_DEPTH_TEST);
    }

    /** Server time of day (ticks). Lighting is rebuilt in steps as the sun goes down or up. */
    public void setDayTime(long t) {
        sky.dayTime = ((t % 24000) + 24000) % 24000;
        updateSkyDarken();
    }

    private void updateSkyDarken() {
        boolean overworld = !(world.minY == 0 && world.sectionCount == 16);
        int d = cfg.lighting > 0 && overworld ? sky.skyDarken() : 0;
        if (d != Mesher.skyDarken) {
            Mesher.skyDarken = d;
            renderer.rebuildAll();
        }
    }

    private void drawOutline(double x, double y, double z) {
        glDisable(GL_CULL_FACE);
        glColor4f(0, 0, 0, 1);
        glLineWidth(2f);
        float e = 0.002f;
        float x0 = (float) x - e, y0 = (float) y - e, z0 = (float) z - e, x1 = (float) x + 1 + e, y1 = (float) y + 1 + e, z1 = (float) z + 1 + e;
        glBegin(GL_LINES);
        float[][] c = {{x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1}, {x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}};
        int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] ed : edges) {
            glVertex3f(c[ed[0]][0], c[ed[0]][1], c[ed[0]][2]);
            glVertex3f(c[ed[1]][0], c[ed[1]][1], c[ed[1]][2]);
        }
        glEnd();
        glEnable(GL_CULL_FACE);
    }

    private void drawHud(double now, int w, int h) {
        int lh = hud.lineHeight();

        if (onTitle) {
            double[] m = mouseFb();
            int dirt = world.blocks.stateOf("dirt");
            int tile = dirt >= 0 && world.blocks.tileSide != null ? world.blocks.tileSide[dirt] : 0;
            title.draw(hud, w, h, menu.isOpen() ? -1 : m[0], menu.isOpen() ? -1 : m[1], Mesher.textures ? atlas.textureId() : 0, tile);
            if (menu.isOpen()) menu.draw(hud, w, h, m[0], m[1]);
            return;
        }
        if (disconnectReason != null) {
            hud.rect(0, 0, w, h, 0x301818, 0.9f);
            hud.centered("Disconnected", h / 2f - lh * 3, 0xFF8080);
            drawWrappedCentered(potatocraft.net.Nbt.strip(disconnectReason), h / 2f - lh, w);
            hud.centered("Enter or click = back to server list    R = reconnect", h / 2f + lh * 3, 0xCCCCCC);
            return;
        }
        if (net == null || !net.inPlay() || !hasSpawn) {
            hud.rect(0, 0, w, h, 0x2A2F3A, 1f);
            hud.centered("PotatoCraft " + VERSION, h / 2f - lh * 2, 0xFFFFFF);
            String s = status;
            hud.centered(s == null ? "Loading terrain ..." : s, h / 2f, 0xCCCCCC);
            hud.centered("Esc = cancel", h / 2f + lh * 2, 0x888888);
            return;
        }

        drawNameTags(w, h);
        boolean tabHeld = glfwGetKey(window, GLFW_KEY_TAB) == GLFW_PRESS && !chatOpen && !invOpen && dialog == null && !menu.isOpen();
        List<String> names = new ArrayList<>();
        names.add(username);
        for (Entities.Profile p : entities.profiles.values()) if (p.name != null && !p.name.equals(username)) names.add(p.name);
        hudState.draw(hud, w, h, tabHeld, names);

        // crosshair
        float cx = w / 2f, cy = h / 2f;
        hud.rect(cx - 9, cy - 1, 18, 2, 0xFFFFFF, 0.85f);
        hud.rect(cx - 1, cy - 9, 2, 18, 0xFFFFFF, 0.85f);

        // hotbar with the real items
        float slot = 20 * hud.scale, gap = 2;
        float bw = slot * 9 + gap * 8;
        float bx = (w - bw) / 2, by = h - slot - 8;
        for (int i = 0; i < 9; i++) {
            float x = bx + i * (slot + gap);
            hud.rect(x, by, slot, slot, 0x2E2E2E, 0.72f);
            hud.outline(x, by, slot, slot, 0x8B8B8B, 0.9f, Math.max(1, hud.scale / 2));
            ItemStack st = inventory.hotbar(i);
            if (st != null) invScreen.drawItem(hud, st, x, by, slot, true);
            if (i == selectedSlot) hud.outline(x - 1, by - 1, slot + 2, slot + 2, 0xFFFFFF, 1f, 2);
            float old = hud.scale;
            hud.scale = Math.max(1f, old * 0.5f);
            hud.text(String.valueOf(i + 1), x + 2, by + 1, 0xBBBBBB);
            hud.scale = old;
        }
        ItemStack held = inventory.hotbar(selectedSlot);
        if (held != null && now - selectedNameTime < 2.0) {
            String nm = held.customName != null && !potatocraft.net.Nbt.strip(held.customName).isEmpty() ? held.customName : items.pretty(held.id);
            hud.textFormatted(nm, (w - hud.formattedWidth(nm)) / 2f, by - lh * 2 - 6, 0xFFFFFF, 1f);
        }
        if (gameMode == 0 || gameMode == 2) drawHealthAndFood(now, bx, by, bw);

        String ab = actionBar;
        if (ab != null && now - actionBarTime < 3) hud.textFormatted(ab, (w - hud.formattedWidth(ab)) / 2f, by - lh * 3 - 8, 0xFFFFFF, 1f);

        // debug / info
        if (showDebug) {
            double x, y, z;
            synchronized (posLock) { x = px; y = py; z = pz; }
            String[] lines = {
                    "PotatoCraft " + VERSION + "   " + fps + " fps",
                    String.format("XYZ %.1f / %.1f / %.1f", x, y, z),
                    "Facing " + facing() + "   " + modeName() + (flying ? "  (flying)" : ""),
                    "Chunks " + world.chunks.size() + "   sections drawn " + renderer.drawnSections + "/" + renderer.meshCount(),
                    "Render distance " + renderDistance + "  (+/- to change)",
                    target != null ? "Looking at " + world.blocks.nameOf(world.get(target[0], target[1], target[2])) + " " + target[0] + " " + target[1] + " " + target[2] : "",
                    host + ":" + port + " as " + username,
            };
            float ty = 6;
            for (String s : lines) {
                if (!s.isEmpty()) hud.rect(4, ty - 1, hud.textWidth(s) + 6, lh, 0x000000, 0.35f);
                hud.text(s, 7, ty, 0xFFFFFF);
                ty += lh;
            }
        }

        // chat
        float chatBottom = by - lh * 3 - 10;
        List<String[]> shown = new ArrayList<>();
        synchronized (chatLines) {
            int max = chatOpen ? 18 : 8;
            for (int i = chatLines.size() - 1; i >= 0 && shown.size() < max; i--) {
                String[] l = chatLines.get(i);
                if (!chatOpen && now - Double.parseDouble(l[1]) > 10) break;
                shown.add(l);
            }
        }
        float y = chatBottom;
        for (String[] l : shown) {
            float age = (float) (now - Double.parseDouble(l[1]));
            float alpha = chatOpen ? 1f : Math.max(0f, Math.min(1f, 10 - age));
            hud.rect(4, y - 1, Math.min(w - 8, hud.formattedWidth(l[0]) + 8), lh, 0x000000, 0.4f * alpha);
            hud.textFormatted(l[0], 8, y, 0xFFFFFF, alpha);
            y -= lh;
        }
        if (chatOpen) drawChatInput(now, w, h);

        if (invOpen && !dead) {
            double[] m = mouseFb();
            invScreen.creative = gameMode == 1;
            invScreen.draw(hud, w, h, m[0], m[1]);
        }

        if (dead) {
            hud.rect(0, 0, w, h, 0x600000, 0.5f);
            hud.centered("You died!", h / 2f - lh * 2, 0xFFFFFF);
            hud.centered("Press R to respawn", h / 2f, 0xFFDDDD);
        } else if (menu.isOpen()) {
            double[] m = mouseFb();
            menu.draw(hud, w, h, m[0], m[1]);
            if (menu.screen == Menu.Screen.PAUSE) {
                String[] help = {
                        "WASD move   Space jump   Shift sneak   Ctrl sprint",
                        "Left click break   Right click place/use   1-9 or wheel hotbar",
                        "F or double-Space fly (creative)   T chat   / command   F3 info",
                        "E inventory   Q drop item   Tab completes commands",
                };
                float old = hud.scale;
                hud.scale = Math.max(1f, old * 0.75f);
                float hy = h - hud.lineHeight() * (help.length + 1);
                for (String s : help) { hud.centered(s, hy, 0xAAAAAA); hy += hud.lineHeight(); }
                hud.scale = old;
            }
        } else if (!cursorCaptured && !chatOpen && !invOpen) {
            hud.centered("Click to play", h / 2f + lh * 2, 0xDDDDDD);
        }
    }

    // pixel art for the status bar: letters pick colours from the arrays below
    private static final String[] HEART = {
            ".bb.bb.",
            "baabaab",
            "baaaaab",
            "baaaaab",
            ".baaab.",
            "..bab..",
            "...b..."};
    private static final String[] HEART_EMPTY = {
            ".bb.bb.",
            "bccbccb",
            "bcccccb",
            "bcccccb",
            ".bcccb.",
            "..bcb..",
            "...b..."};
    private static final String[] FOOD = {
            "....bb.",
            "...baab",
            "..baaab",
            ".baaab.",
            "bddbb..",
            "bd.....",
            ".b....."};

    /** Ten hearts on the left and ten drumsticks on the right, like Minecraft (each icon = 2 points). */
    private void drawHealthAndFood(double now, float bx, float by, float bw) {
        float px = Math.max(1.5f, hud.scale * 1.1f);
        float iconW = 8 * px;
        float y = by - 9 * px - 4;
        boolean low = health <= 4;
        int[] heart = {0xE01818, 0x200808, 0x3A3A3A};
        int[] heartHalf = {0xE01818, 0x200808, 0x3A3A3A};
        for (int i = 0; i < 10; i++) {
            float x = bx + i * iconW;
            float wob = low ? (float) Math.sin(now * 20 + i) * px * 0.6f : 0;
            hud.pixels(HEART_EMPTY, x, y + wob, px, heart, 1f);
            float hp = health - i * 2;
            if (hp >= 2) hud.pixels(HEART, x, y + wob, px, heart, 1f);
            else if (hp >= 1) {
                String[] half = new String[HEART.length];
                for (int r = 0; r < HEART.length; r++) half[r] = HEART[r].substring(0, 4) + HEART_EMPTY[r].substring(4);
                hud.pixels(half, x, y + wob, px, heartHalf, 1f);
            }
        }
        int[] meat = {0xC87A3A, 0x3A1E0A, 0x3A3A3A, 0xE8E0D0};
        int[] empty = {0x3A3A3A, 0x1A1A1A, 0x3A3A3A, 0x5A5A5A};
        for (int i = 0; i < 10; i++) {
            float x = bx + bw - (i + 1) * iconW;
            int f = food - i * 2;
            hud.pixels(FOOD, x, y, px, f >= 1 ? meat : empty, f >= 1 ? 1f : 0.7f);
        }
    }

    /** Names above other players' heads, projected from the world onto the screen. */
    private void drawNameTags(int w, int h) {
        if (!camValid) return;
        double yr = Math.toRadians(camYaw), pr = Math.toRadians(camPitch);
        double fx = -Math.sin(yr) * Math.cos(pr), fy = -Math.sin(pr), fz = Math.cos(yr) * Math.cos(pr);
        double rx = -Math.cos(yr), rz = -Math.sin(yr);           // right (horizontal)
        // up = right x forward
        double ux = -rz * fy, uy = rz * fx - rx * fz, uz = rx * fy;
        double t = Math.tan(Math.toRadians(fov / 2));
        double maxDist = 48;
        for (Entities.Player p : entities.players.values()) {
            if (!p.placed) continue;
            double dx = p.rx - camX, dy = p.ry + 2.05 - camY, dz = p.rz - camZ;
            double depth = dx * fx + dy * fy + dz * fz;
            if (depth < 0.3 || depth > maxDist) continue;
            double sx = dx * rx + dz * rz;
            double sy = dx * ux + dy * uy + dz * uz;
            float px = (float) (w / 2.0 + (sx / depth) / (t * camAspect) * w / 2.0);
            float py = (float) (h / 2.0 - (sy / depth) / t * h / 2.0);
            Entities.Profile prof = entities.profile(p.uuid);
            String name = prof != null ? prof.name : "Player";
            float tw = hud.textWidth(name);
            hud.rect(px - tw / 2 - 3, py - hud.lineHeight() / 2f - 2, tw + 6, hud.lineHeight() + 2, 0x000000, 0.35f);
            hud.text(name, px - tw / 2, py - hud.lineHeight() / 2f, 0xFFFFFF);
        }
    }

    /** Chat input line with command suggestions above it; unknown or not-allowed commands turn red. */
    private void drawChatInput(double now, int w, int h) {
        int lh = hud.lineHeight();
        float iy = h - lh - 6;
        String text = chatInput.toString();
        boolean isCommand = text.startsWith("/");

        // Is the command name one the server lets this player use?
        String status = null;
        int inputColor = 0xFFFFFF;
        if (isCommand && rootCommands != null) {
            String rest = text.substring(1);
            int sp = rest.indexOf(' ');
            String name = sp < 0 ? rest : rest.substring(0, sp);
            if (!name.isEmpty()) {
                boolean exact = rootCommands.contains(name);
                boolean prefix = false;
                for (String c : rootCommands) if (c.startsWith(name)) { prefix = true; break; }
                if (!exact && (sp >= 0 || !prefix)) {
                    inputColor = 0xFF5555;
                    status = "Unknown or unavailable command: /" + name;
                } else if (exact) {
                    inputColor = 0xFFFFFF;
                }
            }
        }

        hud.rect(4, iy - 3, w - 8, lh + 4, 0x000000, 0.6f);
        boolean blink = ((int) (now * 2)) % 2 == 0;
        int maxChars = Math.max(10, (int) ((w - 30) / (6 * hud.scale)));
        int cut = Math.max(0, text.length() - maxChars);
        String shownInput = text.substring(cut);
        hud.text("> " + shownInput + (blink ? "_" : ""), 8, iy, inputColor);

        // suggestion list (from the server) above the input
        float listBottom = iy - 6;
        if (isCommand && !suggestions.isEmpty()) {
            int show = Math.min(10, suggestions.size());
            int first = Math.max(0, Math.min(sugSelected - show + 1, suggestions.size() - show));
            float bw = 0;
            for (int i = first; i < first + show; i++) bw = Math.max(bw, hud.textWidth(suggestions.get(i)));
            int col = Math.max(0, Math.min(sugStart, text.length()) - cut);
            float x = 8 + hud.textWidth("> " + shownInput.substring(0, Math.min(col, shownInput.length())));
            if (x + bw + 10 > w) x = Math.max(4, w - bw - 14);
            float top = listBottom - show * lh - 4;
            hud.rect(x - 3, top, bw + 10, show * lh + 4, 0x000000, 0.85f);
            for (int i = 0; i < show; i++) {
                int idx = first + i;
                hud.text(suggestions.get(idx), x + 2, top + 2 + i * lh, idx == sugSelected ? 0xFFFF55 : 0xAAAAAA);
            }
            if (suggestions.size() > show) hud.text("+" + (suggestions.size() - show) + " more (Up/Down)", x + 2, top - lh, 0x888888);
            listBottom = top - (suggestions.size() > show ? lh : 0) - 2;
        } else if (isCommand && text.length() == 1 && rootCommands != null) {
            String all = rootCommands.size() + " commands available. Tab to complete.";
            hud.text(all, 8, listBottom - lh, 0x888888);
        }
        if (status != null) {
            hud.rect(4, listBottom - lh - 2, hud.textWidth(status) + 10, lh + 2, 0x300000, 0.8f);
            hud.text(status, 8, listBottom - lh - 1, 0xFF5555);
        }
    }

    private void drawWrappedCentered(String text, float y, int w) {
        int maxChars = Math.max(20, (int) ((w - 40) / (6 * hud.scale)));
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() + word.length() + 1 > maxChars && line.length() > 0) {
                hud.centered(line.toString(), y, 0xFFFFFF);
                y += hud.lineHeight();
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) hud.centered(line.toString(), y, 0xFFFFFF);
    }

    private String facing() {
        float y = ((yaw % 360) + 360) % 360;
        if (y < 45 || y >= 315) return "south (+Z)";
        if (y < 135) return "west (-X)";
        if (y < 225) return "north (-Z)";
        return "east (+X)";
    }

    private String modeName() {
        switch (gameMode) {
            case 1: return "Creative";
            case 2: return "Adventure";
            case 3: return "Spectator";
            default: return "Survival";
        }
    }
}
