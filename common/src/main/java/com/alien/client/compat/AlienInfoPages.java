package com.alien.client.compat;

import com.alien.Alien;
import com.blib.api.client.viewer.v1.BLibViewers;
import com.blib.api.client.viewer.v1.ViewerInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Nov 2 - the avp_alien information pages from the approved recipe-viewer draft (recipe_viewer_info_pages_DRAFT.txt),
 * shown in JEI, REI and EMI through BLib's shared viewer pages. [stated] Oct 24: "whenever we add new blocks items or
 * whatever we build them to be recognized by these mods".
 * <p>
 * Each page names its items by selector, resolved against the item registry when the viewer asks - an exact id,
 * {@code prefix*} / {@code *suffix}, {@code @id} for an item and its W-Y / USCM editions, {@code !id} to leave one out.
 * An item that does not exist is skipped, never an error, and a page that finds none shows nothing.
 * </p>
 */
public final class AlienInfoPages {

    private static final String NS = Alien.MOD_ID;

    private AlienInfoPages() {}

    public static void register() {
        page(
            "xenomorph_head_0",
            new String[] { "*_head" },
            "Xenomorph Head",
            "Cut a xenomorph's head off in combat - heads are a limb that can be severed - and it drops as this item. It can be placed as a trophy."
        );
        page(
            "alien_pottery_sherds_1",
            new String[] { "ovoid_pottery_sherd", "parasite_pottery_sherd", "royalty_pottery_sherd", "vector_pottery_sherd" },
            "Alien Pottery Sherds",
            "Found by brushing Suspicious Sand and Suspicious Gravel."
        );
        page(
            "alien_music_disc_fragment_2",
            new String[] { "alien_music_disc_1_fragment" },
            "Alien Music Disc Fragment",
            "Found in ancient city chests (1-3) and dungeon chests (1-2). Collect 9 to craft the music disc."
        );
        page(
            "plated_chitin_3",
            new String[] { "plated_aberrant_chitin", "plated_irradiated_chitin", "plated_nether_chitin" },
            "Plated Chitin",
            "Dropped from severed xenomorph limbs of that strain (aberrant, irradiated or nether)."
        );
        page(
            "resin_vent_4",
            new String[] { "resin_vent", "aberrant_resin_vent", "irradiated_resin_vent", "nether_resin_vent" },
            "Resin Vent",
            "Built by xenomorph hives - xenomorphs travel through vents and call for help from them. Break one with Silk Touch to get the vent itself (otherwise it drops resin). A vent you place inside a hive's territory joins that hive."
        );
        page(
            "jelly_vat_5",
            new String[] { "jelly_vat" },
            "Jelly Vat",
            "Built by xenomorph hives to hold royal jelly. Only obtainable with Silk Touch."
        );
        page(
            "tracker_tag_6",
            new String[] { "tracker" },
            "Tracker Tag",
            "Right-click any queen to clamp a tracking device to her. A Tracking PDA can then find her."
        );
        page(
            "tracking_pda_7",
            new String[] { "tracking_pda" },
            "Tracking PDA",
            "Right-click to open its screen: every queen you've tagged with a Tracker, where she is and which dimension she is in. Never used up."
        );
        page(
            "inhibitor_8",
            new String[] { "inhibitor" },
            "Inhibitor",
            "Right-click a queen who can't resist to clamp it to her crest. She's cut off from her hive and holds no territory, but can still fight. Chain her afterwards and she lays eggs from a ridable chained eggsack. If she refuses, she hisses and the action bar says why."
        );
        page(
            "capture_chain_9",
            new String[] { "capture_chain" },
            "Capture Chain",
            "Right-click a mob to take hold of it - it's reeled toward you and can't wander far. Right-click it again to let go. Bind a held mob to a Capture Anchor to chain it there (uses up one chain); sneak + right-click the anchor to release the mob and get the chain back. Just holding or letting go uses nothing."
        );
        page(
            "field_manual_10",
            new String[] { "field_manual" },
            "Field Manual",
            "Right-click to open the in-game guide to xenomorphs and hives."
        );
        page(
            "raw_royal_jelly_11",
            new String[] { "raw_royal_jelly" },
            "Raw Royal Jelly",
            "Eat for Speed II, Jump Boost II and Regeneration II for 30 seconds - but it costs hunger, and eating jelly too often makes you sick. Right-click an ovomorph with it to make the egg royal. Brew it to make Metamorphosis."
        );
        page(
            "raw_scourge_jelly_12",
            new String[] { "raw_scourge_jelly" },
            "Raw Scourge Jelly",
            "Eat for Strength II, Resistance II and total knockback immunity for 30 seconds. Costs hunger and shares royal jelly's sickness. Only the harbinger makes it, so it's rare."
        );
        page(
            "raw_irradiated_jelly_13",
            new String[] { "raw_irradiated_jelly" },
            "Raw Irradiated Jelly",
            "Eat for Strength IV, Speed IV, Night Vision and Regeneration - the strongest jelly - but it also gives you radiation sickness on top of jelly sickness."
        );
        page(
            "poison_jelly_14",
            new String[] { "poison_jelly" },
            "Poison Jelly",
            "Don't eat it: Harming, then Slowness II and Nausea. Brew it (Awkward + Poison Jelly) into the Growth Suppression potion, which stops a xenomorph growing."
        );
        page(
            "head_shields_15",
            new String[] { "*_head_shield" },
            "Head Shields",
            "A shield crafted from a xenomorph head trophy and a vanilla shield. Works like a normal shield."
        );
        page(
            "nether_chitin_armour_16",
            new String[] {
                "nether_chitin_helmet",
                "nether_chitin_chestplate",
                "nether_chitin_leggings",
                "nether_chitin_boots",
                "plated_nether_chitin_helmet",
                "plated_nether_chitin_chestplate",
                "plated_nether_chitin_leggings",
                "plated_nether_chitin_boots" },
            "Nether Chitin Armour",
            "Wear all four pieces - nether chitin and plated nether chitin can be mixed - for Fire Resistance."
        );
        BLibViewers.hide(() -> select(new String[] { "debug_limb_stick" }).stream().map(ItemStack::new).toList());
    }

    private static void page(String key, String[] selectors, String title, String... text) {
        var lines = new ArrayList<Component>();
        lines.add(Component.literal(title).withStyle(ChatFormatting.BOLD));
        for (var line : text) {
            lines.add(Component.literal(line));
        }
        BLibViewers.registerInfo(
            new ViewerInfo(
                ResourceLocation.fromNamespaceAndPath(NS, "info/" + key),
                () -> select(selectors).stream().map(ItemStack::new).toList(),
                List.copyOf(lines)
            )
        );
    }

    /** This mod's items matching the selectors, in selector order, each once. */
    static List<Item> select(String[] selectors) {
        var out = new LinkedHashSet<Item>();
        var excluded = new java.util.HashSet<String>();
        for (var s : selectors) {
            if (s.startsWith("!")) {
                excluded.add(s.substring(1));
            }
        }
        for (var s : selectors) {
            if (s.startsWith("!")) {
                continue;
            }
            if (s.startsWith("@")) {
                var id = s.substring(1);
                for (var name : new String[] { id, "wy_" + id, "uscm_" + id }) {
                    add(out, name, excluded);
                }
            } else if (s.startsWith("*") || s.endsWith("*")) {
                var prefix = s.endsWith("*") ? s.substring(0, s.length() - 1) : null;
                var suffix = s.startsWith("*") ? s.substring(1) : null;
                var matched = new ArrayList<String>();
                for (var key : BuiltInRegistries.ITEM.keySet()) {
                    if (!key.getNamespace().equals(NS)) {
                        continue;
                    }
                    var path = key.getPath();
                    if ((prefix == null || path.startsWith(prefix)) && (suffix == null || path.endsWith(suffix))) {
                        matched.add(path);
                    }
                }
                matched.sort(null);
                for (var name : matched) {
                    add(out, name, excluded);
                }
            } else {
                add(out, s, excluded);
            }
        }
        return List.copyOf(out);
    }

    private static void add(LinkedHashSet<Item> out, String name, java.util.Set<String> excluded) {
        if (excluded.contains(name)) {
            return;
        }
        BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath(NS, name)).ifPresent(out::add);
    }
}
