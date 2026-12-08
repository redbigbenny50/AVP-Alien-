package com.alien.common.registry.tag;

import com.alien.AlienResources;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

public class AlienBlockTags {

    public static final TagKey<Block> ABERRANT_CHITIN = create("aberrant_chitin");

    public static final TagKey<Block> ABERRANT_RESIN = create("aberrant_resin");

    public static final TagKey<Block> ABERRANT_RESIN_REPLACEABLE = create("aberrant_resin_replaceable");

    /**
     * Blocks the hive salvages instead of deleting when a carve or stamp clears them. A block tag, because the block
     * itself is stored (iron ore, not raw iron) via {@code asItem()}, bypassing loot tables. Most entries come from
     * {@code c:ores}; gilded blackstone is in no ore tag and is named directly.
     */
    public static final TagKey<Block> HIVE_SALVAGE = create("hive_salvage");

    public static final TagKey<Block> ACID_IMMUNE = create("acid_immune");

    public static final TagKey<Block> CHITIN = create("chitin");

    /**
     * Blocks the harbinger's front kick refuses to break. Her kick breaks more than normal xeno digging, so it gets its
     * own short blacklist instead of {@link #XENOMORPH_IMMUNE}. Unbreakable blocks need no entry; this is for breakable
     * ones that should never fall to a mob, such as reinforced deepslate. Extend by datapack.
     */
    public static final TagKey<Block> HARBINGER_UNBREAKABLE = create("harbinger_unbreakable");

    public static final TagKey<Block> IRRADIATED_ACID_IMMUNE = create("irradiated_acid_immune");

    public static final TagKey<Block> IRRADIATED_CHITIN = create("irradiated_chitin");

    public static final TagKey<Block> IRRADIATED_RESIN = create("irradiated_resin");

    public static final TagKey<Block> IRRADIATED_RESIN_REPLACEABLE = create("irradiated_resin_replaceable");

    public static final TagKey<Block> NETHER_ACID_IMMUNE = create("nether_acid_immune");

    public static final TagKey<Block> NETHER_CHITIN = create("nether_chitin");

    public static final TagKey<Block> NETHER_RESIN = create("nether_resin");

    public static final TagKey<Block> NETHER_RESIN_REPLACEABLE = create("nether_resin_replaceable");

    public static final TagKey<Block> NORMAL_CHITIN = create("normal_chitin");

    public static final TagKey<Block> NORMAL_RESIN = create("normal_resin");

    public static final TagKey<Block> NORMAL_RESIN_REPLACEABLE = create("normal_resin_replaceable");

    public static final TagKey<Block> RESIN = create("resin");

    public static final TagKey<Block> RESIN_BLOCKS = create("resin_blocks");

    public static final TagKey<Block> RESIN_NODES = create("resin_nodes");

    public static final TagKey<Block> RESIN_REPLACEABLE = create("resin_replaceable");

    public static final TagKey<Block> RESIN_VEINS = create("resin_veins");

    /** Every strain's floor tendril. Chamber furniture (egg beds, jelly vats) only grows on these. */
    public static final TagKey<Block> RESIN_TENDRILS = create("resin_tendrils");

    public static final TagKey<Block> RESIN_VENTS = create("resin_vents");

    public static final TagKey<Block> RESIN_WEBS = create("resin_webs");

    public static final TagKey<Block> XENOMORPH_FRENZY_BREAKABLE = create("xenomorph_frenzy_breakable");

    public static final TagKey<Block> XENOMORPH_IMMUNE = create("xenomorph_immune");

    public static final TagKey<Block> HUMAN_RAZOR_WIRE = TagKey.create(
        Registries.BLOCK,
        ResourceLocation.fromNamespaceAndPath("avp_human", "razor_wire")
    );

    private static TagKey<Block> create(String name) {
        return TagKey.create(Registries.BLOCK, AlienResources.location(name));
    }
}
