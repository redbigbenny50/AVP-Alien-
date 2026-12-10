package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.parasite.Parasite;
import com.alien.common.gameplay.hive.structure.HostParking;
import com.alien.common.model.alien.Host;
import com.alien.common.registry.InfectionRegistry;
import com.alien.common.util.AlienEmbryoUtil;
import com.alien.compatibility.avp_human.GeneContainerProxy;
import com.just.core.functional.option.Option;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_Host extends Entity implements Host {

    @Unique
    private static final String NBT_PARASITE_GENES = "parasiteGenes";

    @Unique
    private static final String NBT_EMBRYO_GROWTH_TIME_IN_TICKS = "embryoGrowthTimeInTicks";

    @Unique
    private static final String NBT_EMBRYO_TYPE = "embryoType";

    @Unique
    private int embryoGrowthTimeInTicks;

    @Unique
    private static final String NBT_HOST_EMBED_GAME_TIME = "hostEmbedGameTime";

    @Unique
    private long hostEmbedGameTime = Long.MIN_VALUE;

    @Unique
    private Option<EntityType<?>> embryoTypeOption = Option.none();

    @Unique
    private static final String NBT_SUPPRESSION_DOSE_COUNT = "suppressionDoseCount";

    @Unique
    private int suppressionDoseCount;

    @Unique
    private static final String NBT_JELLY_TOXICITY = "jellyToxicity";

    @Unique
    private int jellyToxicity;

    @Unique
    private static final String NBT_SUPPRESSION_SPENT = "suppressionSpent";

    @Unique
    private boolean suppressionSpent;

    @Unique
    private static final String NBT_EMBRYO_WITHERED = "embryoWithered";

    @Unique
    private boolean embryoWithered;

    @Unique
    private static final String NBT_EMBRYO_IRRADIATED = "embryoIrradiated";

    /** Jelly Sickness IV, the lethal tier (amplifier 3). */
    @Unique
    private static final int LETHAL_JELLY_SICKNESS_AMPLIFIER = 3;

    @Unique
    private boolean embryoIrradiated;

    @Unique
    private GeneContainerProxy parasiteGeneContainer;

    public MixinLivingEntity_Host(EntityType<?> entityType, Level level) {
        super(entityType, level);
    }

    /**
     * Hosts can't deal damage, and don't suffocate while parked in webbing or carried home. Hosts larger than a block
     * clip into resin and walls and would die of IN_WALL damage. Scoped to {@link HostParking#isParked} (noAi plus the
     * hive's embed stamp) and the captor's recorded cargo, so it can't make an ordinary mob suffocation-proof.
     */
    @Inject(at = @At("HEAD"), method = "hurt", cancellable = true)
    public void avp_alien$parkedHostsDoNotSuffocate(
        DamageSource source,
        float amount,
        CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        var self = LivingEntity.class.cast(this);
        // A carried or parked host can't harm anyone. Checked by the causing entity (the shooter for projectiles), so
        // melee, projectiles and hitscan from any mod are all covered, including attacks a mod drives outside the AI.
        if (
            source.getEntity() instanceof LivingEntity attacker
                && attacker != self
                && (com.alien.common.gameplay.hive.party.HostCaptureTask.isBeingCarriedHome(attacker)
                    || HostParking.isParked(attacker))
        ) {
            callbackInfo.setReturnValue(false); // no damage dealt
            return;
        }
        if (!source.is(DamageTypes.IN_WALL)) {
            return;
        }
        if (HostParking.isParked(self)) {
            callbackInfo.setReturnValue(false); // no damage dealt
            return;
        }
        // Carried home: the captor drags it through gaps sized for itself. Only while HostCaptureTask names this exact
        // entity as the cargo; parking takes over once it is set down.
        if (com.alien.common.gameplay.hive.party.HostCaptureTask.isBeingCarriedHome(self)) {
            callbackInfo.setReturnValue(false); // no damage dealt
        }
    }

    @Inject(at = @At("HEAD"), method = "tick")
    public void tick(CallbackInfo callbackInfo) {
        var self = LivingEntity.class.cast(this);
        AlienEmbryoUtil.runAlienEmbryoRoutines(self);
    }

    // After the entity's own tick (where mods like MineColonies run their AI), hold a webbed host in place; see
    // HostParking#holdInPlace.
    @Inject(at = @At("TAIL"), method = "tick")
    public void avp_alien$holdParkedHost(CallbackInfo callbackInfo) {
        com.alien.common.gameplay.hive.structure.HostParking.holdInPlace(LivingEntity.class.cast(this));
    }

    @org.spongepowered.asm.mixin.Unique
    private static final String NBT_CHAIN_PARTNER = "avp_alien:ChainPartner";

    @org.spongepowered.asm.mixin.Unique
    private static final String NBT_CHAIN_METAL = "avp_alien:ChainMetal";

    @Inject(at = @At("HEAD"), method = "readAdditionalSaveData")
    public void readAdditionalSaveData(CompoundTag compoundTag, CallbackInfo callbackInfo) {
        this.embryoGrowthTimeInTicks = compoundTag.getInt(NBT_EMBRYO_GROWTH_TIME_IN_TICKS);

        if (compoundTag.contains(NBT_EMBRYO_TYPE)) {
            var resourceLocationString = compoundTag.getString(NBT_EMBRYO_TYPE);
            // tryParse: a broken name must not stop the mob loading.
            var resourceLocation = ResourceLocation.tryParse(resourceLocationString);

            if (resourceLocation != null) {
                BuiltInRegistries.ENTITY_TYPE.getOptional(resourceLocation)
                    .ifPresent(type -> this.embryoTypeOption = Option.some(type));
            }
        }

        avp_alien$unreadParasiteGenes = null;

        // A mob-to-mob capture chain, saved in both mobs so the pair comes back together after an unload or restart.
        if (compoundTag.hasUUID(NBT_CHAIN_PARTNER) && (Object) this instanceof net.minecraft.world.entity.Mob self) {
            com.alien.common.gameplay.capture.MobChainManager.restore(
                self.getUUID(),
                compoundTag.getUUID(NBT_CHAIN_PARTNER),
                compoundTag.getInt(NBT_CHAIN_METAL)
            );
        }

        if (compoundTag.contains(NBT_PARASITE_GENES)) {
            var tag = compoundTag.getCompound(NBT_PARASITE_GENES);

            // Without avp_human there is nothing to load the genes into: kept as saved and written back, so removing
            // avp_human for a while does not wipe every host's inherited genes.
            if (com.alien.compatibility.avp_human.AVPHuman.MOD.isLoaded()) {
                getOrCreateParasiteGeneContainer().load(tag);
            } else if (!tag.isEmpty()) {
                avp_alien$unreadParasiteGenes = tag.copy();
            }
        }
        if (compoundTag.contains(NBT_HOST_EMBED_GAME_TIME)) {
            this.hostEmbedGameTime = compoundTag.getLong(NBT_HOST_EMBED_GAME_TIME);
        }

        this.suppressionDoseCount = compoundTag.getInt(NBT_SUPPRESSION_DOSE_COUNT);
        this.jellyToxicity = compoundTag.getInt(NBT_JELLY_TOXICITY);
        this.suppressionSpent = compoundTag.getBoolean(NBT_SUPPRESSION_SPENT);
        this.embryoWithered = compoundTag.getBoolean(NBT_EMBRYO_WITHERED);
        this.embryoIrradiated = compoundTag.getBoolean(NBT_EMBRYO_IRRADIATED);
    }

    /** The saved parasite genes, kept unread while avp_human is not installed. */
    @org.spongepowered.asm.mixin.Unique
    private @org.jetbrains.annotations.Nullable CompoundTag avp_alien$unreadParasiteGenes;

    // Only state that is set is written: every living entity is saved through here, and the defaults (0, false, no
    // genes) read back the same when a key is missing.
    @Inject(at = @At("HEAD"), method = "addAdditionalSaveData")
    public void addAdditionalSaveData(CompoundTag compoundTag, CallbackInfo callbackInfo) {
        if (embryoGrowthTimeInTicks != 0) {
            compoundTag.putInt(NBT_EMBRYO_GROWTH_TIME_IN_TICKS, embryoGrowthTimeInTicks);
        }

        embryoTypeOption.ifSome(embryoType -> {
            var resourceLocation = BuiltInRegistries.ENTITY_TYPE.getKey(embryoType);
            compoundTag.putString(NBT_EMBRYO_TYPE, resourceLocation.toString());
        });

        var tag = new CompoundTag();
        getOrCreateParasiteGeneContainer().save(tag);

        if (tag.isEmpty() && avp_alien$unreadParasiteGenes != null) {
            tag = avp_alien$unreadParasiteGenes.copy();
        }

        if (!tag.isEmpty()) {
            compoundTag.put(NBT_PARASITE_GENES, tag);
        }

        var self = (net.minecraft.world.entity.LivingEntity) (Object) this;
        var chainPartner = self.level().isClientSide()
            ? null
            : com.alien.common.gameplay.capture.MobChainManager.savedPartnerOf(self.getUUID());

        if (chainPartner != null) {
            compoundTag.putUUID(NBT_CHAIN_PARTNER, chainPartner);
            compoundTag.putInt(
                NBT_CHAIN_METAL,
                self instanceof net.minecraft.world.entity.Mob mob
                    ? com.alien.common.gameplay.capture.MobChainManager.metalOf(mob)
                    : 0
            );
        }
        if (this.hostEmbedGameTime != Long.MIN_VALUE) {
            compoundTag.putLong(NBT_HOST_EMBED_GAME_TIME, this.hostEmbedGameTime);
        }

        if (suppressionDoseCount != 0) {
            compoundTag.putInt(NBT_SUPPRESSION_DOSE_COUNT, suppressionDoseCount);
        }

        if (jellyToxicity != 0) {
            compoundTag.putInt(NBT_JELLY_TOXICITY, jellyToxicity);
        }

        if (suppressionSpent) {
            compoundTag.putBoolean(NBT_SUPPRESSION_SPENT, true);
        }

        if (embryoWithered) {
            compoundTag.putBoolean(NBT_EMBRYO_WITHERED, true);
        }

        if (embryoIrradiated) {
            compoundTag.putBoolean(NBT_EMBRYO_IRRADIATED, true);
        }
    }

    /**
     * A marked embryo bursts on its host's death, whatever killed them, so poisoning the host never cheats the birth.
     * Marks: the jelly death sentence ({@code embryoWithered}), Jelly Sickness IV (marks the embryo withered here), and
     * radiation ({@code embryoIrradiated}, the burster keeps its boiler destiny).
     */
    @Inject(at = @At("HEAD"), method = "die")
    public void avp_alien$witheredEmbryoDeathBurst(DamageSource damageSource, CallbackInfo callbackInfo) {
        var self = LivingEntity.class.cast(this);

        if (self.level().isClientSide || getEmbryoType().isNone()) {
            return;
        }

        // Dying while the lethal sickness tier is on the host counts as the death sentence landing.
        var jellySickness = self.getEffect(com.alien.common.registry.init.AlienMobEffects.getJellySicknessHolder());
        if (jellySickness != null && jellySickness.getAmplifier() >= LETHAL_JELLY_SICKNESS_AMPLIFIER) {
            setEmbryoWithered(true);
        }

        if (!isEmbryoWithered() && !isEmbryoIrradiated()) {
            return;
        }

        AlienEmbryoUtil.birthEmbryos(self);
        self.level()
            .playSound(
                null,
                self,
                com.alien.common.registry.init.AlienSoundEvents.ENTITY_CHESTBURSTER_BURST.get(),
                net.minecraft.sounds.SoundSource.HOSTILE,
                0.25F,
                1
            );
        removeEmbryo();
    }

    @Override
    public void implantEmbryo(Parasite parasite) {
        var infectionOption = InfectionRegistry.get(getType(), parasite.getType());

        infectionOption.ifSome(infection -> {
            setEmbryoType(infection.embryoType());

            // Give the embryo the parasite's active genes.
            parasite.getGeneManager()
                .transfer(getOrCreateParasiteGeneContainer(), false);

            var self = LivingEntity.class.cast(this);

            if (self instanceof Mob mob) {
                // Don't let a mob carrying an embryo despawn.
                mob.setPersistenceRequired();
            }
        });
    }

    @Override
    public GeneContainerProxy getOrCreateParasiteGeneContainer() {
        if (parasiteGeneContainer == null) {
            this.parasiteGeneContainer = GeneContainerProxy.create();
        }

        return parasiteGeneContainer;
    }

    @Override
    public Option<EntityType<?>> getEmbryoType() {
        return embryoTypeOption;
    }

    @Override
    public void setEmbryoType(@Nullable EntityType<?> embryoType) {
        this.embryoTypeOption = Option.ofNullable(embryoType);
    }

    @Override
    public int getEmbryoGrowthTimeInTicks() {
        return embryoGrowthTimeInTicks;
    }

    @Override
    public void setEmbryoGrowthTimeInTicks(int embryoGrowthTimeInTicks) {
        this.embryoGrowthTimeInTicks = embryoGrowthTimeInTicks;
    }

    @Override
    public int getSuppressionDoseCount() {
        return suppressionDoseCount;
    }

    @Override
    public void setSuppressionDoseCount(int doseCount) {
        this.suppressionDoseCount = doseCount;
    }

    @Override
    public int getJellyToxicity() {
        return jellyToxicity;
    }

    @Override
    public void setJellyToxicity(int toxicity) {
        this.jellyToxicity = toxicity;
    }

    @Override
    public boolean isSuppressionSpent() {
        return suppressionSpent;
    }

    @Override
    public void setSuppressionSpent(boolean spent) {
        this.suppressionSpent = spent;
    }

    @Override
    public boolean isEmbryoWithered() {
        return embryoWithered;
    }

    @Override
    public void setEmbryoWithered(boolean withered) {
        this.embryoWithered = withered;
    }

    @Override
    public boolean isEmbryoIrradiated() {
        return embryoIrradiated;
    }

    @Override
    public void setEmbryoIrradiated(boolean irradiated) {
        this.embryoIrradiated = irradiated;
    }

    @Override
    public long getEmbedGameTime() {
        return this.hostEmbedGameTime;
    }

    @Override
    public void setEmbedGameTime(long gameTime) {
        this.hostEmbedGameTime = gameTime;
    }
}
