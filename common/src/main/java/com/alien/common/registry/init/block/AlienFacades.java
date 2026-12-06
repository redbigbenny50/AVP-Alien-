package com.alien.common.registry.init.block;

import com.alien.Alien;
import com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.block.v1.BlockPropertyBuilder;
import com.blib.api.common.block.v1.facade.FacadeBlockEntity;
import com.blib.api.common.block.v1.facade.FacadeShape;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.MapColor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * ⭐ RESIN FACADES - the 14 BLib facade shapes in resin, one neutral set plus one per strain (see
 * {@link ResinFacadeBlock}). [stated] Nov 3 recipes, stonecutter only: any full resin block gives 4 neutral Resin
 * Facades ({@link #FACADE_SOURCES}); a Resin Facade gives 2 of each half-height shape or 1 of each full-height shape.
 * <p>
 * ⚠ THE NAMES ARE LOAD-BEARING. The hive maps resin between strains BY NAME ({@code HiveStrainNormalisation} turns
 * {@code resin_x} into {@code <strain>_resin_x}; the irradiation sweep builds {@code irradiated_resin_x}), so the
 * normal set is {@code resin_facade_<shape>} and the others {@code <strain>_resin_facade_<shape>}. The neutral set is
 * {@code neutral_resin_facade_<shape>}: it carries no strain tag, so no strain rule ever picks it up.
 * </p>
 */
public final class AlienFacades {

    private static final BLibRegistry<Block> BLOCKS = Alien.MOD.registries().create(BuiltInRegistries.BLOCK);

    private static final BLibRegistry<Item> ITEMS = Alien.MOD.registries().create(BuiltInRegistries.ITEM);

    private static final BLibRegistry<BlockEntityType<?>> BLOCK_ENTITY_TYPES = Alien.MOD.registries()
        .create(BuiltInRegistries.BLOCK_ENTITY_TYPE);

    /** Every full resin block, the stonecutter source for neutral facades. Filled by AlienItemTagProvider. */
    public static final TagKey<Item> FACADE_SOURCES = TagKey.create(
        Registries.ITEM,
        ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, "resin_facade_sources")
    );

    private static final Map<FacadeShape, BLibHolder<Block>> NEUTRAL = new EnumMap<>(FacadeShape.class);

    private static final Map<FacadeShape, BLibHolder<Item>> NEUTRAL_ITEMS = new EnumMap<>(FacadeShape.class);

    private static final Map<AlienVariant, Map<FacadeShape, BLibHolder<Block>>> BY_STRAIN = new EnumMap<>(AlienVariant.class);

    private static final List<BLibHolder<Block>> ALL = new ArrayList<>();

    static {
        for (var shape : FacadeShape.values()) {
            // Dec 6 - the bent stair forms are geometry a Stairs facade takes on, not blocks of their own.
            if (!shape.isGeometryOnly()) {
                createNeutral(shape);
            }
        }

        for (var variant : AlienVariant.VALUES) {
            var shapes = new EnumMap<FacadeShape, BLibHolder<Block>>(FacadeShape.class);

            for (var shape : FacadeShape.values()) {
                if (shape.isGeometryOnly()) {
                    continue;
                }

                BLibHolder<Block> holder = BLOCKS.createHolder(
                    path(variant, shape),
                    () -> new ResinFacadeBlock(
                        shape,
                        variant,
                        () -> AlienFacades.RESIN_FACADE_BLOCK_ENTITY.get(),
                        () -> NEUTRAL_ITEMS.get(shape).get(),
                        properties(variant).build()
                    )
                );
                shapes.put(shape, holder);
                ALL.add(holder);
            }

            BY_STRAIN.put(variant, shapes);
        }
    }

    /** What a disguised resin facade is disguised as. Only disguised facades have one. */
    public static final BLibHolder<BlockEntityType<FacadeBlockEntity>> RESIN_FACADE_BLOCK_ENTITY = BLOCK_ENTITY_TYPES
        .createHolder(
            "resin_facade",
            () -> BlockEntityType.Builder.<FacadeBlockEntity>of(
                (pos, state) -> new FacadeBlockEntity(AlienFacades.RESIN_FACADE_BLOCK_ENTITY.get(), pos, state),
                ALL.stream().map(BLibHolder::get).toArray(Block[]::new)
            ).build(null)
        );

    private AlienFacades() {}

    /**
     * Registry path: {@code neutral_resin_facade[_shape]} for neutral, {@code resin_facade[_shape]} for normal, and
     * {@code <strain>_resin_facade[_shape]} for the rest.
     */
    public static String path(@Nullable AlienVariant variant, FacadeShape shape) {
        var prefix = variant == null
            ? "neutral_"
            : variant == AlienVariant.NORMAL ? "" : variant.name().toLowerCase(java.util.Locale.ROOT) + "_";
        var suffix = shape == FacadeShape.BLOCK ? "" : "_" + shape.getSerializedName();

        return prefix + "resin_facade" + suffix;
    }

    /** The facade block of a strain (null = neutral) and shape. */
    public static Block block(@Nullable AlienVariant variant, FacadeShape shape) {
        return (variant == null ? NEUTRAL : BY_STRAIN.get(variant)).get(shape).get();
    }

    public static Map<FacadeShape, BLibHolder<Block>> neutralBlocks() {
        return Collections.unmodifiableMap(NEUTRAL);
    }

    public static Map<FacadeShape, BLibHolder<Item>> neutralItems() {
        return Collections.unmodifiableMap(NEUTRAL_ITEMS);
    }

    public static Map<FacadeShape, BLibHolder<Block>> strainBlocks(AlienVariant variant) {
        return Collections.unmodifiableMap(BY_STRAIN.get(variant));
    }

    /** All 55 resin facade blocks: the neutral set, then each strain's. */
    public static List<BLibHolder<Block>> all() {
        return Collections.unmodifiableList(ALL);
    }

    private static void createNeutral(FacadeShape shape) {
        var path = path(null, shape);
        BLibHolder<Block> block = BLOCKS.createHolder(
            path,
            () -> new ResinFacadeBlock(
                shape,
                null,
                () -> AlienFacades.RESIN_FACADE_BLOCK_ENTITY.get(),
                () -> NEUTRAL_ITEMS.get(shape).get(),
                properties(null).build()
            )
        );
        NEUTRAL.put(shape, block);
        ALL.add(block);
        NEUTRAL_ITEMS.put(shape, ITEMS.createHolder(path, () -> new BlockItem(block.get(), new Item.Properties())));
    }

    /**
     * Resin's own values (AlienBlockProperties: strength 4, needs the right tool, honey-block sound, only that strain's
     * aliens spawn on it), built FRESH - the shared builders are mutable. Neutral facades let any alien spawn. ⚠ NO
     * noOcclusion(): the BLib facade switches its occlusion with the disguise.
     */
    private static BlockPropertyBuilder properties(@Nullable AlienVariant variant) {
        var spawnTag = variant == null ? AlienEntityTypeTags.ALIENS : switch (variant) {
            case NORMAL -> AlienEntityTypeTags.NORMAL_ALIENS;
            case NETHER -> AlienEntityTypeTags.NETHER_ALIENS;
            case ABERRANT -> AlienEntityTypeTags.ABERRANT_ALIENS;
            case IRRADIATED -> AlienEntityTypeTags.IRRADIATED_ALIENS;
        };
        // Each strain's resin map colour (AlienBlockProperties): aberrant green, nether red, the rest black.
        var mapColor = variant == AlienVariant.ABERRANT
            ? MapColor.TERRACOTTA_GREEN
            : variant == AlienVariant.NETHER ? MapColor.COLOR_RED : MapColor.COLOR_BLACK;

        return BlockPropertyBuilder.of()
            .mapColor(mapColor)
            .requiresCorrectToolForDrops()
            .strength(4F)
            .sound(SoundType.HONEY_BLOCK)
            .isValidSpawn((state, level, pos, entityType) -> entityType.is(spawnTag))
            .isViewBlocking((state, level, pos) -> false)
            .isSuffocating((state, level, pos) -> false)
            .isRedstoneConductor((state, level, pos) -> false);
    }

    public static void initialize() {
        BLOCKS.registerAll();
        ITEMS.registerAll();
        BLOCK_ENTITY_TYPES.registerAll();
    }
}
