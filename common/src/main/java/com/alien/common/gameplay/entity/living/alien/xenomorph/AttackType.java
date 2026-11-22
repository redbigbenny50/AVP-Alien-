package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import com.just.codec.stream.schema.StreamCodecSchema;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;

// TODO(refactor): the static REGISTRY is keyed by id only — multiple xenomorphs that declare attacks with
// the same id (e.g. "claw") overwrite each other. The codec round-trip resolves to whichever instance
// registered last, which works only because all instances of a given id currently agree on their fields.
// A proper fix is per-xenomorph namespacing or a global registry that rejects conflicts.
public record AttackType(
    String id,
    int defaultDurationInTicks,
    float damageThresholdPercent,
    int weight,
    int cooldownInTicks,
    @Nullable Supplier<SoundEvent> sound,
    DamageApplicator damageApplicator,
    Supplier<? extends AttackExecutor> executorFactory,
    Predicate<Xenomorph> activationCondition,
    Set<XenomorphAttackLimbRequirement> limbRequirements,
    boolean crawlAttack
) {

    private static final Map<String, AttackType> REGISTRY = new ConcurrentHashMap<>();

    public static final AttackType NONE = builder("none")
        .defaultDurationInTicks(0)
        .damageApplicator(DamageApplicator.NOOP)
        .build();

    public AttackType {
        limbRequirements = Set.copyOf(limbRequirements);
        REGISTRY.put(id, this);
    }

    public static AttackType byId(String id) {
        return REGISTRY.getOrDefault(id, NONE);
    }

    public boolean isNone() {
        return this == NONE;
    }

    public boolean canUse(Xenomorph xenomorph) {
        // POSTURE GATE - DELIBERATELY HALF-STRENGTH FOR NOW (Aug 1 decision). The full rule is "a crawling
        // xenomorph may use ONLY crawl attacks", but crawl-attack clips exist for just three castes (ravager,
        // harbinger, queen), so the strict gate would leave every other caste unable to attack while crawling -
        // and the rule-3 retreat behaviour that is supposed to catch a disarmed crawler is not built yet. Until
        // the missing clips are authored, only the SAFE half is enforced:
        // - a crawl attack can never be used while standing (nothing plays a prone clip upright);
        // - a crawling caste WITH no crawl attacks still falls through to its standing attacks, i.e. today's
        // live behaviour of standing up to strike. The ravager is unaffected: its selectAttack crawl branch
        // picks CRAWL_ATTACK before the standing set is ever considered.
        // TO RESTORE THE FULL RULE once every caste has crawl attacks + retreat exists, change this back to:
        // if (xenomorph.getCrawlingManager().isCrawling() != crawlAttack) return false;
        // Nov 9 - prone includes holding a wall or ceiling: [stated] attacks from a wall "use crawl attack".
        if (crawlAttack && !xenomorph.isProne()) {
            return false;
        }

        // 🚨 Nov 13 - ON A WALL OR CEILING, THE FULL RULE. [stated] "we've been over this all xenos have crawl attacks
        // ... when on the wall and ceiling they should never stand up to attack cooldown or not."
        // Every caste's animation file has crawl.attack.left, crawl.attack.right and crawl.attack.bite (checked, all
        // sixteen), so the reason given above for the half-strength gate is gone - for a body holding a surface.
        // Read from the code, what could still stand a body up off a wall: (1) a SPECIAL attack - the razor claw's
        // spin and charge, the ravager's cleave, the crusher's charge, the harbinger's slam and kicks - which the
        // crawl preference in XenomorphAttackConfig.selectRegular never saw, because it only sorts the regular
        // attacks; (2) a standing swing already under way when the body took hold. (Regular attacks were already kept
        // to the crawl set while prone: no crawl attack has a cooldown, so one is always ready.)
        // Holding a wall or ceiling an attack may be used only if it is drawn prone: a crawl attack, or one this
        // caste's animator draws with a crawl clip when prone (Xenomorph.isAttackDrawnProne - the razor claw,
        // chrysalis, crusher and ravager swap clips rather than having separate crawl attack types). Nothing else
        // starts, whatever is or is not on cooldown, and Xenomorph.tick ends a standing attack already running the
        // tick the body takes hold. A crawl on the GROUND is unchanged.
        if (!crawlAttack && xenomorph.isClimbingSurface() && !xenomorph.isAttackDrawnProne(this)) {
            return false;
        }

        // POSTURE TRANSITION GATE. While a drop/rise clip plays (CrawlingManager's block window) no attack of any
        // kind may start - [stated] the transitions are "blocking while they play". Attacks already running when
        // the posture flips are not cancelled; this only stops NEW ones from starting mid-clip.
        if (xenomorph.getCrawlingManager().isPostureTransitioning()) {
            return false;
        }

        if (!activationCondition.test(xenomorph)) {
            return false;
        }

        for (var requirement : limbRequirements) {
            if (!requirement.isSatisfiedBy(xenomorph)) {
                return false;
            }
        }

        return true;
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    public static final class Builder {

        private final String id;

        private int defaultDurationInTicks = 10;

        private float damageThresholdPercent = 0.5F;

        private int weight = 1;

        private int cooldownInTicks = 0;

        private @Nullable Supplier<SoundEvent> sound = null;

        private DamageApplicator damageApplicator = DamageApplicator.DEFAULT;

        private Supplier<? extends AttackExecutor> executorFactory = AttackExecutor.DEFAULT_FACTORY;

        private Predicate<Xenomorph> activationCondition = xenomorph -> true;

        private final EnumSet<XenomorphAttackLimbRequirement> limbRequirements = EnumSet.noneOf(XenomorphAttackLimbRequirement.class);

        private boolean crawlAttack;

        private Builder(String id) {
            this.id = id;
        }

        public Builder defaultDurationInTicks(int defaultDurationInTicks) {
            this.defaultDurationInTicks = defaultDurationInTicks;
            return this;
        }

        public Builder damageThresholdPercent(float damageThresholdPercent) {
            this.damageThresholdPercent = damageThresholdPercent;
            return this;
        }

        public Builder weight(int weight) {
            this.weight = weight;
            return this;
        }

        public Builder cooldownInTicks(int cooldownInTicks) {
            this.cooldownInTicks = cooldownInTicks;
            return this;
        }

        public Builder sound(Supplier<SoundEvent> sound) {
            this.sound = sound;
            return this;
        }

        public Builder damageApplicator(DamageApplicator damageApplicator) {
            this.damageApplicator = damageApplicator;
            return this;
        }

        public Builder executorFactory(Supplier<? extends AttackExecutor> executorFactory) {
            this.executorFactory = executorFactory;
            return this;
        }

        public Builder activationCondition(Predicate<Xenomorph> activationCondition) {
            this.activationCondition = activationCondition;
            return this;
        }

        /** Usable ONLY while crawling. Everything else is a standing attack and is barred while prone. */
        public Builder crawlAttack() {
            this.crawlAttack = true;
            return this;
        }

        public Builder requiresHead() {
            return requires(XenomorphAttackLimbRequirement.HEAD);
        }

        public Builder requiresTail() {
            return requires(XenomorphAttackLimbRequirement.TAIL);
        }

        public Builder requiresLeftArm() {
            limbRequirements.add(XenomorphAttackLimbRequirement.LEFT_ARM);
            return this;
        }

        public Builder requiresRightArm() {
            limbRequirements.add(XenomorphAttackLimbRequirement.RIGHT_ARM);
            return this;
        }

        public Builder requiresAnyArm() {
            return requires(XenomorphAttackLimbRequirement.ANY_ARM);
        }

        public Builder requiresBothArms() {
            return requires(XenomorphAttackLimbRequirement.BOTH_ARMS);
        }

        public Builder requiresAllLegs() {
            return requires(XenomorphAttackLimbRequirement.ALL_LEGS);
        }

        private Builder requires(XenomorphAttackLimbRequirement limbRequirement) {
            limbRequirements.add(limbRequirement);
            return this;
        }

        public AttackType build() {
            return new AttackType(
                id,
                defaultDurationInTicks,
                damageThresholdPercent,
                weight,
                cooldownInTicks,
                sound,
                damageApplicator,
                executorFactory,
                activationCondition,
                limbRequirements,
                crawlAttack
            );
        }
    }

    public static final StreamCodec<AttackType> CODEC = new StreamCodec<>() {

        @Override
        public <T> @NotNull AttackType decode(@NotNull StreamCodecSchema<T> schema, @NotNull T input) {
            return byId(StreamCodecs.STRING_UTF8.decode(schema, input));
        }

        @Override
        public <T> void encode(@NotNull StreamCodecSchema<T> schema, @NotNull T input, @NotNull AttackType value) {
            StreamCodecs.STRING_UTF8.encode(schema, input, value.id());
        }
    };
}
