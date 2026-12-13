package com.alien.common.gameplay.hive;

import com.alien.Alien;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.codec.v1.BLibCodecs;
import com.blib.api.common.entity.v1.EntityReserves;
import com.blib.api.common.faction.v1.FactionData;
import com.blib.api.common.nbt.v1.CompoundTagUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Minimal legacy-hive faction data, kept only so {@code OldHiveMigrator} can read old worlds; once migrated, the
 * {@code avp_alien:hive/*} factions are dropped. Loads only what the migrator needs: variant, dimension, centerPos,
 * leaderId and reserves.
 */
public class HiveFactionData extends FactionData {

    private static final String NBT_CENTER_POS = "CenterPos";

    private static final String NBT_DIMENSION = "Dimension";

    private static final String NBT_VARIANT_ID = "VariantId";

    private static final String NBT_LEADER_ID = "HiveLeaderId";

    private static final String NBT_RESERVES_ROOT = "hiveMemberReserves";

    private static final AlienVariant DEFAULT_VARIANT = AlienVariant.NORMAL;

    private final EntityReserves reserves;

    private BlockPos centerPos;

    private ResourceKey<Level> dimension;

    private AlienVariant variant;

    private @Nullable UUID leaderId;

    // The tag exactly as loaded. A faction the migrator could not move yet is kept for a later boot, so its data must
    // be written back unchanged whenever its save shard is rewritten, or the hive would come back as an empty default.
    private @Nullable CompoundTag rawTag;

    public HiveFactionData() {
        this.reserves = new EntityReserves();
        this.centerPos = BlockPos.ZERO;
        this.dimension = Level.OVERWORLD;
        this.variant = DEFAULT_VARIANT;
        this.leaderId = null;
    }

    public BlockPos getCenterPos() {
        return centerPos;
    }

    public ResourceKey<Level> getDimension() {
        return dimension;
    }

    public AlienVariant getVariant() {
        return variant;
    }

    public @Nullable UUID getLeaderId() {
        return leaderId;
    }

    public EntityReserves getReserves() {
        return reserves;
    }

    @Override
    public void load(CompoundTag tag) {
        this.rawTag = tag.copy();

        if (tag.contains(NBT_CENTER_POS)) {
            var components = tag.getIntArray(NBT_CENTER_POS);
            if (components.length >= 3) {
                this.centerPos = new BlockPos(components[0], components[1], components[2]);
            }
        }

        if (tag.contains(NBT_DIMENSION)) {
            this.dimension = ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION,
                net.minecraft.resources.ResourceLocation.parse(tag.getString(NBT_DIMENSION))
            );
        }

        if (tag.contains(NBT_VARIANT_ID)) {
            this.variant = AlienVariant.getById(tag.getByte(NBT_VARIANT_ID)).unwrapOr(DEFAULT_VARIANT);
        }

        this.leaderId = CompoundTagUtil.getUUIDOrNull(tag, NBT_LEADER_ID);

        if (tag.contains(NBT_RESERVES_ROOT)) {
            EntityReserves.CODEC.decode(BLibCodecs.Schema.NBT, tag.getCompound(NBT_RESERVES_ROOT))
                .inspectErr(failure -> Alien.LOGGER.error("Failed to load legacy hive reserves: {}", failure))
                .ifOk(loaded -> reserves.putAll(loaded.getBackingMap()));
        }
    }

    @Override
    public void save(CompoundTag tag) {
        // Read-only: write back what was loaded, so a legacy hive waiting to be migrated survives every save.
        if (rawTag != null) {
            for (var key : rawTag.getAllKeys()) {
                tag.put(key, rawTag.get(key).copy());
            }
        }
    }
}
