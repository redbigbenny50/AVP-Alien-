package com.alien.common.registry.init;

import com.alien.Alien;
import com.alien.common.gameplay.block.sign.AlienCeilingHangingSignBlock;
import com.alien.common.gameplay.block.sign.AlienHangingSignBlockEntity;
import com.alien.common.gameplay.block.sign.AlienSignBlockEntity;
import com.alien.common.gameplay.block.sign.AlienStandingSignBlock;
import com.alien.common.gameplay.block.sign.AlienWallHangingSignBlock;
import com.alien.common.gameplay.block.sign.AlienWallSignBlock;
import com.alien.mixin.WoodTypeInvoker;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.HangingSignItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SignItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.WoodType;
import net.minecraft.world.level.material.MapColor;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Resin and chitin signs and hanging signs.
 * <p>
 * [stated] Oct 23 - "also ones made out of resin block and chitin block. hanging versions too", one resin sign per
 * strain (normal, aberrant, irradiated, nether), and they are "just a decorative sign": NOT hive resin. They are in no
 * resin tag, so the hive never claims, repairs, converts or burns them, and placing one is not placing resin.
 * </p>
 * <ul>
 * <li>Each material has a standing sign, a wall sign, a hanging sign and a wall-mounted hanging sign, behind two items
 * (a sign and a hanging sign) exactly as vanilla wood does. They sound like the block they are made of (resin like
 * resin, chitin like chitin) and, like those blocks, do not burn.</li>
 * <li><b>Their own block entity types.</b> Vanilla's sign and hanging-sign types only accept vanilla's blocks, so ours
 * carry their own two types, drawn by vanilla's own sign renderers.</li>
 * <li><b>Textures by sign type name.</b> Every loader looks a sign's art up from its WoodType's name: the board at
 * {@code minecraft:textures/entity/signs/<name>.png}, the hanging board at {@code .../signs/hanging/<name>.png}, the
 * hanging-sign edit screen at {@code minecraft:textures/gui/hanging_signs/<name>.png}. Vanilla (and so Fabric) builds
 * those paths in the {@code minecraft} namespace whatever the name, so the names carry our mod id as a prefix
 * ({@code avp_alien_resin}) rather than a namespace - one set of files that works on both loaders.</li>
 * </ul>
 */
public final class AlienSigns {

    private static final BLibRegistry<Block> BLOCKS = Alien.MOD.registries().create(BuiltInRegistries.BLOCK);

    private static final BLibRegistry<Item> ITEMS = Alien.MOD.registries().create(BuiltInRegistries.ITEM);

    private static final BLibRegistry<BlockEntityType<?>> BLOCK_ENTITY_TYPES = Alien.MOD.registries()
        .create(BuiltInRegistries.BLOCK_ENTITY_TYPE);

    private static final List<SignSet> SETS = new ArrayList<>();

    public static final SignSet RESIN = set("resin", MapColor.COLOR_BLACK, SoundType.SLIME_BLOCK);

    public static final SignSet ABERRANT_RESIN = set("aberrant_resin", MapColor.COLOR_PURPLE, SoundType.SLIME_BLOCK);

    public static final SignSet IRRADIATED_RESIN = set("irradiated_resin", MapColor.COLOR_LIGHT_GREEN, SoundType.SLIME_BLOCK);

    public static final SignSet NETHER_RESIN = set("nether_resin", MapColor.COLOR_RED, SoundType.SLIME_BLOCK);

    public static final SignSet CHITIN = set("chitin", MapColor.COLOR_BLACK, SoundType.HONEY_BLOCK);

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static final BLibHolder<BlockEntityType<SignBlockEntity>> SIGN_BLOCK_ENTITY = BLOCK_ENTITY_TYPES.createHolder(
        "sign",
        () -> (BlockEntityType) BlockEntityType.Builder.of(
            AlienSignBlockEntity::new,
            SETS.stream().flatMap(set -> Stream.of(set.sign().get(), set.wallSign().get())).toArray(Block[]::new)
        ).build(null)
    );

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static final BLibHolder<BlockEntityType<SignBlockEntity>> HANGING_SIGN_BLOCK_ENTITY = BLOCK_ENTITY_TYPES.createHolder(
        "hanging_sign",
        () -> (BlockEntityType) BlockEntityType.Builder.of(
            AlienHangingSignBlockEntity::new,
            SETS.stream().flatMap(set -> Stream.of(set.hangingSign().get(), set.wallHangingSign().get())).toArray(Block[]::new)
        ).build(null)
    );

    /** One material's signs: the four blocks and their two items. {@code material} is the id prefix, e.g. "resin". */
    public record SignSet(
        String material,
        WoodType woodType,
        BLibHolder<Block> sign,
        BLibHolder<Block> wallSign,
        BLibHolder<Block> hangingSign,
        BLibHolder<Block> wallHangingSign,
        BLibHolder<Item> signItem,
        BLibHolder<Item> hangingSignItem
    ) {

        /** All four blocks: standing, wall, hanging, wall hanging. */
        public List<BLibHolder<Block>> blocks() {
            return List.of(sign, wallSign, hangingSign, wallHangingSign);
        }
    }

    public static List<SignSet> all() {
        return List.copyOf(SETS);
    }

    private static SignSet set(String material, MapColor color, SoundType sound) {
        // Registered at once, while this class loads during mod setup - before any renderer, model layer or texture
        // sheet is built from WoodType.values().
        var woodType = WoodTypeInvoker.avp_alien$register(
            new WoodType(
                Alien.MOD_ID + "_" + material,
                BlockSetType.OAK,
                sound,
                sound,
                SoundEvents.FENCE_GATE_CLOSE,
                SoundEvents.FENCE_GATE_OPEN
            )
        );

        BLibHolder<Block> sign = BLOCKS.createHolder(material + "_sign", () -> new AlienStandingSignBlock(woodType, properties(color)));
        BLibHolder<Block> wallSign = BLOCKS.createHolder(
            material + "_wall_sign",
            () -> new AlienWallSignBlock(woodType, properties(color).dropsLike(sign.get()))
        );
        BLibHolder<Block> hangingSign = BLOCKS.createHolder(
            material + "_hanging_sign",
            () -> new AlienCeilingHangingSignBlock(woodType, properties(color))
        );
        BLibHolder<Block> wallHangingSign = BLOCKS.createHolder(
            material + "_wall_hanging_sign",
            () -> new AlienWallHangingSignBlock(woodType, properties(color).dropsLike(hangingSign.get()))
        );

        BLibHolder<Item> signItem = ITEMS.createHolder(
            material + "_sign",
            () -> new SignItem(new Item.Properties().stacksTo(16), sign.get(), wallSign.get())
        );
        BLibHolder<Item> hangingSignItem = ITEMS.createHolder(
            material + "_hanging_sign",
            () -> new HangingSignItem(hangingSign.get(), wallHangingSign.get(), new Item.Properties().stacksTo(16))
        );

        var set = new SignSet(material, woodType, sign, wallSign, hangingSign, wallHangingSign, signItem, hangingSignItem);
        SETS.add(set);
        return set;
    }

    /** Vanilla's sign properties, minus the wood: no burning and no bass note. The sound comes from the sign type. */
    private static BlockBehaviour.Properties properties(MapColor color) {
        return BlockBehaviour.Properties.of()
            .mapColor(color)
            .forceSolidOn()
            .noCollission()
            .strength(1.0F);
    }

    private AlienSigns() {}

    public static void initialize() {
        BLOCKS.registerAll();
        ITEMS.registerAll();
        BLOCK_ENTITY_TYPES.registerAll();
    }
}
