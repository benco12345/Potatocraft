package potatocraft.inv;

import potatocraft.net.Buf;
import potatocraft.net.Nbt;
import potatocraft.net.Out;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads and writes item slots in the Minecraft Java 26.3 format:
 * count (VarInt); if > 0: item id (VarInt), components added (VarInt), components removed (VarInt),
 * then each added component as id + data, then each removed component id.
 *
 * Clientbound components have no length prefix, so every component type must be understood to skip
 * it. All 122 component types of 26.3 are handled here (layouts follow GeyserMC/MCProtocolLib), so
 * plugin menus full of player heads, custom models, lore and attributes read correctly.
 */
public final class ItemCodec {
    public static final class UnreadableItemException extends RuntimeException {
        public final int itemId;
        public UnreadableItemException(int itemId, String component) {
            super("item " + itemId + " has component " + component + " that this version can't read");
            this.itemId = itemId;
        }
    }

    private final Items items;

    public ItemCodec(Items items) { this.items = items; }

    /** What we keep from a component patch for display. */
    private static final class Info {
        String customName, itemName;
        List<String> lore;
        int damage, maxDamage;
        boolean enchanted, hideTooltip;
    }

    /** Reads a slot. Returns null for an empty slot. */
    public ItemStack read(Buf b) {
        int count = b.varInt();
        if (count <= 0) return null;
        int id = b.varInt();
        Info info = new Info();
        readPatch(b, id, info);
        if (info.damage > 0 && info.maxDamage == 0) info.maxDamage = guessMaxDamage(items.nameOf(id));
        String name = info.customName != null ? info.customName : info.itemName;
        return new ItemStack(id, count, name, info.damage, info.maxDamage, info.enchanted, false, info.lore, info.hideTooltip);
    }

    private void readPatch(Buf b, int itemId, Info info) {
        int added = b.varInt();
        int removed = b.varInt();
        if (added < 0 || added > 256 || removed < 0 || removed > 256) throw new UnreadableItemException(itemId, "bad component count");
        for (int i = 0; i < added; i++) component(b, b.varInt(), itemId, info);
        for (int i = 0; i < removed; i++) b.varInt();
    }

    /** "Item stack template" used inside other components: id, count, component patch. */
    private void template(Buf b, int depth) {
        if (depth > 8) throw new UnreadableItemException(-1, "items nested too deep");
        int id = b.varInt();
        b.varInt(); // count
        int added = b.varInt(), removed = b.varInt();
        for (int i = 0; i < added; i++) component(b, b.varInt(), id, null, depth + 1);
        for (int i = 0; i < removed; i++) b.varInt();
    }

    private void component(Buf b, int type, int itemId, Info info) { component(b, type, itemId, info, 0); }

    private void component(Buf b, int type, int itemId, Info info, int depth) {
        String name = type >= 0 && type < items.componentName.length ? items.componentName[type] : null;
        if (name == null) throw new UnreadableItemException(itemId, "#" + type);
        switch (name) {
            // ---- simple values
            case "max_stack_size": case "damage_type": case "rarity": case "repair_cost": case "enchantable":
            case "additional_trade_cost": case "block_transformer": case "villager_food": case "dye": case "map_id":
            case "map_post_processing": case "ominous_bottle_amplifier": case "base_color": case "provides_pottery_pattern":
                b.varInt(); break;
            case "max_damage": { int v = b.varInt(); if (info != null) info.maxDamage = v; break; }
            case "damage": { int v = b.varInt(); if (info != null) info.damage = v; break; }
            case "dyed_color": b.i32(); break;
            case "minimum_attack_charge": case "potion_duration_scale": b.f32(); break;
            case "enchantment_glint_override": { boolean v = b.bool(); if (info != null) info.enchanted = v; break; }
            case "unbreakable": case "creative_slot_lock": case "glider": case "waxed": break;
            case "custom_data": case "intangible_projectile": case "map_decorations": case "debug_stick_state":
            case "bucket_entity_data": case "lock": case "container_loot": case "recipes":
                Nbt.readAnonymous(b); break;
            case "custom_name": { String t = Nbt.formatted(Nbt.readAnonymous(b)); if (info != null) info.customName = t; break; }
            case "item_name": { String t = Nbt.formatted(Nbt.readAnonymous(b)); if (info != null) info.itemName = t; break; }
            case "item_model": case "tooltip_style": case "note_block_sound": b.str(); break;
            case "lore": {
                int n = b.varInt();
                List<String> lines = new ArrayList<>();
                for (int i = 0; i < n; i++) lines.add(Nbt.formatted(Nbt.readAnonymous(b)));
                if (info != null) info.lore = lines;
                break;
            }
            case "enchantments": case "stored_enchantments": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) { b.varInt(); b.varInt(); }
                if (info != null && n > 0) info.enchanted = true;
                break;
            }
            case "tooltip_display": {
                boolean hide = b.bool();
                int n = b.varInt();
                for (int i = 0; i < n; i++) b.varInt();
                if (info != null) info.hideTooltip = hide;
                break;
            }
            // ---- gameplay data
            case "use_effects": b.bool(); b.bool(); b.f32(); break;
            case "can_place_on": case "can_break": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) blockPredicate(b, itemId, depth);
                break;
            }
            case "attribute_modifiers": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) {
                    b.varInt(); b.str(); b.f64(); b.varInt(); b.varInt();
                    int display = b.varInt();
                    if (display == 2) Nbt.readAnonymous(b); // override text
                }
                break;
            }
            case "custom_model_data": {
                int n = b.varInt(); for (int i = 0; i < n; i++) b.f32();
                n = b.varInt(); for (int i = 0; i < n; i++) b.bool();
                n = b.varInt(); for (int i = 0; i < n; i++) b.str();
                n = b.varInt(); for (int i = 0; i < n; i++) b.i32();
                break;
            }
            case "food": b.varInt(); b.f32(); b.bool(); break;
            case "consumable": {
                b.f32(); b.varInt(); sound(b); b.bool();
                int n = b.varInt();
                for (int i = 0; i < n; i++) consumeEffect(b);
                break;
            }
            case "use_remainder": case "sulfur_cube_content": template(b, depth); break;
            case "use_cooldown": b.f32(); if (b.bool()) b.str(); break;
            case "damage_resistant": case "repairable": case "provides_banner_patterns": holderSet(b); break;
            case "tool": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) { holderSet(b); if (b.bool()) b.f32(); if (b.bool()) b.bool(); }
                b.f32(); b.varInt(); b.bool();
                break;
            }
            case "weapon": b.varInt(); b.f32(); break;
            case "attack_range": for (int i = 0; i < 6; i++) b.f32(); break;
            case "equippable": {
                b.varInt(); sound(b);
                if (b.bool()) b.str();
                if (b.bool()) b.str();
                if (b.bool()) holderSet(b);
                b.bool(); b.bool(); b.bool(); b.bool(); b.bool();
                sound(b);
                break;
            }
            case "death_protection": { int n = b.varInt(); for (int i = 0; i < n; i++) consumeEffect(b); break; }
            case "blocks_attacks": {
                b.f32(); b.f32();
                int n = b.varInt();
                for (int i = 0; i < n; i++) { b.f32(); if (b.bool()) holderSet(b); b.f32(); b.f32(); }
                b.f32(); b.f32(); b.f32();
                if (b.bool()) holderSet(b);
                if (b.bool()) sound(b);
                if (b.bool()) sound(b);
                break;
            }
            case "piercing_weapon": b.bool(); b.bool(); if (b.bool()) sound(b); if (b.bool()) sound(b); break;
            case "kinetic_weapon": {
                b.varInt(); b.varInt();
                for (int i = 0; i < 3; i++) if (b.bool()) { b.varInt(); b.f32(); b.f32(); }
                b.f32(); b.f32();
                if (b.bool()) sound(b);
                if (b.bool()) sound(b);
                break;
            }
            case "attack_animation": case "interact_animation": b.varInt(); b.varInt(); break;
            // ---- items inside items
            case "charged_projectiles": case "bundle_contents": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) template(b, depth);
                break;
            }
            case "container": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) if (b.bool()) template(b, depth);
                break;
            }
            case "pot_decorations": for (int i = 0; i < 4; i++) if (b.bool()) template(b, depth); break;
            // ---- potions, books, fireworks ...
            case "potion_contents": {
                if (b.bool()) b.varInt();
                if (b.bool()) b.i32();
                int n = b.varInt();
                for (int i = 0; i < n; i++) { b.varInt(); effectDetails(b, 0); }
                if (b.bool()) b.str();
                break;
            }
            case "suspicious_stew_effects": { int n = b.varInt(); for (int i = 0; i < n; i++) { b.varInt(); b.varInt(); } break; }
            case "writable_book_content": { int n = b.varInt(); for (int i = 0; i < n; i++) { b.str(); if (b.bool()) b.str(); } break; }
            case "written_book_content": {
                b.str(); if (b.bool()) b.str();
                b.str(); b.varInt();
                int n = b.varInt();
                for (int i = 0; i < n; i++) { Nbt.readAnonymous(b); if (b.bool()) Nbt.readAnonymous(b); }
                b.bool();
                break;
            }
            case "trim": {
                if (b.varInt() == 0) { b.str(); Nbt.readAnonymous(b); }        // material
                if (b.varInt() == 0) { b.str(); Nbt.readAnonymous(b); b.bool(); } // pattern
                break;
            }
            case "entity_data": case "block_entity_data": b.varInt(); Nbt.readAnonymous(b); break;
            case "instrument": if (b.varInt() == 0) { sound(b); b.f32(); b.f32(); b.varInt(); Nbt.readAnonymous(b); } break;
            case "provides_trim_material": if (b.varInt() == 0) { b.str(); Nbt.readAnonymous(b); } break;
            case "jukebox_playable": if (b.varInt() == 0) { sound(b); Nbt.readAnonymous(b); b.f32(); b.varInt(); } break;
            case "lodestone_tracker": if (b.bool()) { b.str(); b.i64(); } b.bool(); break;
            case "firework_explosion": fireworkExplosion(b); break;
            case "fireworks": { b.varInt(); int n = b.varInt(); for (int i = 0; i < n; i++) fireworkExplosion(b); break; }
            case "profile": profile(b); break;
            case "banner_patterns": {
                int n = b.varInt();
                for (int i = 0; i < n; i++) { if (b.varInt() == 0) { b.str(); b.str(); } b.varInt(); }
                break;
            }
            case "block_state": { int n = b.varInt(); for (int i = 0; i < n; i++) { b.str(); b.str(); } break; }
            case "bees": { int n = b.varInt(); for (int i = 0; i < n; i++) { b.varInt(); Nbt.readAnonymous(b); b.varInt(); b.varInt(); } break; }
            case "break_sound": sound(b); break;
            case "compostable": resolvableInt(b); break;
            case "cooking_fuel": case "brewing_fuel": resolvableInt(b); resolvableFloat(b); break;
            case "mob_visibility": holderSet(b); b.f32(); break;
            case "painting/variant":
                if (b.varInt() == 0) { b.varInt(); b.varInt(); b.str(); if (b.bool()) Nbt.readAnonymous(b); if (b.bool()) Nbt.readAnonymous(b); }
                break;
            case "sign_text_front": case "sign_text_back": {
                for (int i = 0; i < 4; i++) Nbt.readAnonymous(b);
                if (b.bool()) for (int i = 0; i < 4; i++) Nbt.readAnonymous(b);
                b.varInt(); b.bool();
                break;
            }
            default:
                // every "mob/variant", "mob/color", "salmon/size" ... is a single VarInt
                if (name.indexOf('/') > 0) { b.varInt(); break; }
                throw new UnreadableItemException(itemId, name);
        }
    }

    // ------------------------------------------------------------------ shared pieces

    private static void holderSet(Buf b) {
        int len = b.varInt() - 1;
        if (len == -1) { b.str(); return; }      // a tag like #minecraft:logs
        for (int i = 0; i < len; i++) b.varInt();
    }

    /** Sound: registry id + 1, or 0 followed by a custom sound (name, has fixed range, range). */
    private static void sound(Buf b) {
        if (b.varInt() == 0) { b.str(); if (b.bool()) b.f32(); }
    }

    private static void consumeEffect(Buf b) {
        int t = b.varInt();
        switch (t) {
            case 0: { int n = b.varInt(); for (int i = 0; i < n; i++) { b.varInt(); effectDetails(b, 0); } b.f32(); break; }
            case 1: holderSet(b); break;
            case 2: break;
            case 3: b.f32(); b.bool(); break;
            case 4: sound(b); break;
            default: throw new UnreadableItemException(-1, "consume effect " + t);
        }
    }

    private static void effectDetails(Buf b, int depth) {
        if (depth > 8) throw new UnreadableItemException(-1, "effects nested too deep");
        b.varInt(); b.varInt(); b.bool(); b.bool(); b.bool();
        if (b.bool()) effectDetails(b, depth + 1);
    }

    private static void fireworkExplosion(Buf b) {
        b.varInt();
        int n = b.varInt(); for (int i = 0; i < n; i++) b.i32();
        n = b.varInt(); for (int i = 0; i < n; i++) b.i32();
        b.bool(); b.bool();
    }

    /** Player-head profile: complete (uuid, name, properties) or partial (optional name/uuid, properties), then skin overrides. */
    private static void profile(Buf b) {
        boolean complete = b.bool();
        if (complete) { b.uuid(); b.str(); }
        else { if (b.bool()) b.str(); if (b.bool()) b.uuid(); }
        int n = b.varInt();
        for (int i = 0; i < n; i++) { b.str(); b.str(); if (b.bool()) b.str(); }
        if (b.bool()) b.str();   // body texture
        if (b.bool()) b.str();   // cape
        if (b.bool()) b.str();   // elytra
        if (b.bool()) b.bool();  // model (slim/wide)
    }

    private static void resolvableInt(Buf b) { if (b.bool()) b.i32(); else b.str(); }

    private static void resolvableFloat(Buf b) { if (b.bool()) b.f32(); else b.str(); }

    private void blockPredicate(Buf b, int itemId, int depth) {
        if (b.bool()) holderSet(b);
        if (b.bool()) {
            int n = b.varInt();
            for (int i = 0; i < n; i++) {
                b.str();
                if (b.bool()) b.str(); else { b.str(); b.str(); }
            }
        }
        if (b.bool()) Nbt.readAnonymous(b);
        // exact component matchers: type + full component data
        int exact = b.varInt();
        for (int i = 0; i < exact; i++) component(b, b.varInt(), itemId, null, depth + 1);
        // partial matchers: (bool, varint, nbt)
        int partial = b.varInt();
        for (int i = 0; i < partial; i++) { b.bool(); b.varInt(); Nbt.readAnonymous(b); }
    }

    /** Writes a plain item (no components), for creative-mode slots. */
    public static void writePlain(Out o, ItemStack s) {
        if (s == null || s.count <= 0) { o.varInt(0); return; }
        o.varInt(s.count).varInt(s.id).varInt(0).varInt(0);
    }

    private static int guessMaxDamage(String n) {
        if (n.startsWith("wooden_") || n.startsWith("golden_")) return n.startsWith("golden_") ? 32 : 59;
        if (n.startsWith("stone_")) return 131;
        if (n.startsWith("iron_")) return 250;
        if (n.startsWith("diamond_")) return 1561;
        if (n.startsWith("netherite_")) return 2031;
        return 0;
    }
}
