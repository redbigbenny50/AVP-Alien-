package com.alien.common.data;

import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienEntityTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Which entity type each caste is in each strain: the one place a strain's castes are listed. Every caste's
 * {@code getType(variant)} reads this table, and {@link #variantOf} answers which strain an alien is.
 * <p>
 * To add a strain: give it an {@link AlienVariant}, an {@code AlienVariantType} in {@link AlienVariantTypes}, register
 * its entity types, then add one column here (null where the strain has no such caste, like irradiated juveniles).
 */
public final class StrainCastes {

    /** A caste, with the royal line kept apart where it is its own entity type. */
    public enum Caste {
        DRONE,
        RUNNER,
        WARRIOR,
        PRAETORIAN,
        CRUSHER,
        QUEEN,
        EMPRESS,
        HARBINGER,
        RAVAGER,
        RAZOR_CLAW,
        PROWLER,
        SPITTER,
        BOILER,
        BURSTER,
        CARRIER,
        CHRYSALIS,
        PREDALIEN,
        OVOMORPH,
        ROYAL_OVOMORPH,
        FACEHUGGER,
        ROYAL_FACEHUGGER,
        CHESTBURSTER,
        ROYAL_CHESTBURSTER,
        ADOLESCENT,
        ROYAL_ADOLESCENT,
        PREDALIEN_CHESTBURSTER,
        PREDALIEN_ADOLESCENT,
        ROYAL_COCOON;
    }

    private static final Map<Caste, EnumMap<AlienVariant, Supplier<? extends EntityType<?>>>> TABLE = new EnumMap<>(Caste.class);

    static {
        put(
            Caste.DRONE,
            AlienEntityTypes.DRONE,
            AlienEntityTypes.NETHER_DRONE,
            AlienEntityTypes.ABERRANT_DRONE,
            AlienEntityTypes.IRRADIATED_DRONE
        );
        put(
            Caste.RUNNER,
            AlienEntityTypes.RUNNER,
            AlienEntityTypes.NETHER_RUNNER,
            AlienEntityTypes.ABERRANT_RUNNER,
            AlienEntityTypes.IRRADIATED_RUNNER
        );
        put(
            Caste.WARRIOR,
            AlienEntityTypes.WARRIOR,
            AlienEntityTypes.NETHER_WARRIOR,
            AlienEntityTypes.ABERRANT_WARRIOR,
            AlienEntityTypes.IRRADIATED_WARRIOR
        );
        put(
            Caste.PRAETORIAN,
            AlienEntityTypes.PRAETORIAN,
            AlienEntityTypes.NETHER_PRAETORIAN,
            AlienEntityTypes.ABERRANT_PRAETORIAN,
            AlienEntityTypes.IRRADIATED_PRAETORIAN
        );
        put(
            Caste.CRUSHER,
            AlienEntityTypes.CRUSHER,
            AlienEntityTypes.NETHER_CRUSHER,
            AlienEntityTypes.ABERRANT_CRUSHER,
            AlienEntityTypes.IRRADIATED_CRUSHER
        );
        put(
            Caste.QUEEN,
            AlienEntityTypes.QUEEN,
            AlienEntityTypes.NETHER_QUEEN,
            AlienEntityTypes.ABERRANT_QUEEN,
            AlienEntityTypes.IRRADIATED_QUEEN
        );
        put(
            Caste.EMPRESS,
            AlienEntityTypes.EMPRESS,
            AlienEntityTypes.NETHER_EMPRESS,
            AlienEntityTypes.ABERRANT_EMPRESS,
            AlienEntityTypes.IRRADIATED_EMPRESS
        );
        put(
            Caste.HARBINGER,
            AlienEntityTypes.HARBINGER,
            AlienEntityTypes.NETHER_HARBINGER,
            AlienEntityTypes.ABERRANT_HARBINGER,
            AlienEntityTypes.IRRADIATED_HARBINGER
        );
        put(
            Caste.RAVAGER,
            AlienEntityTypes.RAVAGER,
            AlienEntityTypes.NETHER_RAVAGER,
            AlienEntityTypes.ABERRANT_RAVAGER,
            AlienEntityTypes.IRRADIATED_RAVAGER
        );
        put(
            Caste.RAZOR_CLAW,
            AlienEntityTypes.RAZOR_CLAW,
            AlienEntityTypes.NETHER_RAZOR_CLAW,
            AlienEntityTypes.ABERRANT_RAZOR_CLAW,
            AlienEntityTypes.IRRADIATED_RAZOR_CLAW
        );
        put(
            Caste.PROWLER,
            AlienEntityTypes.PROWLER,
            AlienEntityTypes.NETHER_PROWLER,
            AlienEntityTypes.ABERRANT_PROWLER,
            AlienEntityTypes.IRRADIATED_PROWLER
        );
        put(
            Caste.SPITTER,
            AlienEntityTypes.SPITTER,
            AlienEntityTypes.NETHER_SPITTER,
            AlienEntityTypes.ABERRANT_SPITTER,
            AlienEntityTypes.IRRADIATED_SPITTER
        );
        put(Caste.BOILER, AlienEntityTypes.BOILER, AlienEntityTypes.NETHER_BOILER, AlienEntityTypes.ABERRANT_BOILER, null);
        put(
            Caste.BURSTER,
            AlienEntityTypes.BURSTER,
            AlienEntityTypes.NETHER_BURSTER,
            AlienEntityTypes.ABERRANT_BURSTER,
            AlienEntityTypes.IRRADIATED_BURSTER
        );
        put(
            Caste.CARRIER,
            AlienEntityTypes.CARRIER,
            AlienEntityTypes.NETHER_CARRIER,
            AlienEntityTypes.ABERRANT_CARRIER,
            AlienEntityTypes.IRRADIATED_CARRIER
        );
        put(
            Caste.CHRYSALIS,
            AlienEntityTypes.CHRYSALIS,
            AlienEntityTypes.NETHER_CHRYSALIS,
            AlienEntityTypes.ABERRANT_CHRYSALIS,
            AlienEntityTypes.IRRADIATED_CHRYSALIS
        );
        put(
            Caste.PREDALIEN,
            AlienEntityTypes.PREDALIEN,
            AlienEntityTypes.NETHER_PREDALIEN,
            AlienEntityTypes.ABERRANT_PREDALIEN,
            AlienEntityTypes.IRRADIATED_PREDALIEN
        );
        put(
            Caste.OVOMORPH,
            AlienEntityTypes.OVOMORPH,
            AlienEntityTypes.NETHER_OVOMORPH,
            AlienEntityTypes.ABERRANT_OVOMORPH,
            AlienEntityTypes.IRRADIATED_OVOMORPH
        );
        put(
            Caste.ROYAL_OVOMORPH,
            AlienEntityTypes.ROYAL_OVOMORPH,
            AlienEntityTypes.ROYAL_NETHER_OVOMORPH,
            AlienEntityTypes.ROYAL_ABERRANT_OVOMORPH,
            null
        );
        put(
            Caste.FACEHUGGER,
            AlienEntityTypes.FACEHUGGER,
            AlienEntityTypes.NETHER_FACEHUGGER,
            AlienEntityTypes.ABERRANT_FACEHUGGER,
            AlienEntityTypes.IRRADIATED_FACEHUGGER
        );
        put(
            Caste.ROYAL_FACEHUGGER,
            AlienEntityTypes.ROYAL_FACEHUGGER,
            AlienEntityTypes.ROYAL_NETHER_FACEHUGGER,
            AlienEntityTypes.ROYAL_ABERRANT_FACEHUGGER,
            null
        );
        put(
            Caste.CHESTBURSTER,
            AlienEntityTypes.CHESTBURSTER,
            AlienEntityTypes.NETHER_CHESTBURSTER,
            AlienEntityTypes.ABERRANT_CHESTBURSTER,
            null
        );
        put(
            Caste.ROYAL_CHESTBURSTER,
            AlienEntityTypes.ROYAL_CHESTBURSTER,
            AlienEntityTypes.ROYAL_NETHER_CHESTBURSTER,
            AlienEntityTypes.ROYAL_ABERRANT_CHESTBURSTER,
            null
        );
        put(Caste.ADOLESCENT, AlienEntityTypes.ADOLESCENT, AlienEntityTypes.NETHER_ADOLESCENT, AlienEntityTypes.ABERRANT_ADOLESCENT, null);
        put(
            Caste.ROYAL_ADOLESCENT,
            AlienEntityTypes.ROYAL_ADOLESCENT,
            AlienEntityTypes.ROYAL_NETHER_ADOLESCENT,
            AlienEntityTypes.ROYAL_ABERRANT_ADOLESCENT,
            null
        );
        put(
            Caste.PREDALIEN_CHESTBURSTER,
            AlienEntityTypes.PREDALIEN_CHESTBURSTER,
            AlienEntityTypes.NETHER_PREDALIEN_CHESTBURSTER,
            AlienEntityTypes.ABERRANT_PREDALIEN_CHESTBURSTER,
            null
        );
        put(
            Caste.ROYAL_COCOON,
            AlienEntityTypes.ROYAL_COCOON,
            AlienEntityTypes.NETHER_ROYAL_COCOON,
            AlienEntityTypes.ABERRANT_ROYAL_COCOON,
            AlienEntityTypes.IRRADIATED_ROYAL_COCOON
        );
        put(
            Caste.PREDALIEN_ADOLESCENT,
            AlienEntityTypes.PREDALIEN_ADOLESCENT,
            AlienEntityTypes.NETHER_PREDALIEN_ADOLESCENT,
            AlienEntityTypes.ABERRANT_PREDALIEN_ADOLESCENT,
            null
        );
    }

    /** Built on first use, after registration: entity type to its strain and caste. */
    private static volatile Map<EntityType<?>, AlienVariant> variantByType;

    private static volatile Map<EntityType<?>, Caste> casteByType;

    private StrainCastes() {}

    /** One row, in {@link AlienVariant} order: normal, nether, aberrant, irradiated. Null for a missing caste. */
    @SafeVarargs
    private static void put(Caste caste, @Nullable Supplier<? extends EntityType<?>>... byVariant) {
        if (byVariant.length != AlienVariant.VALUES.length) {
            throw new IllegalStateException("StrainCastes row for " + caste + " needs one entry per strain");
        }

        var row = new EnumMap<AlienVariant, Supplier<? extends EntityType<?>>>(AlienVariant.class);

        for (var variant : AlienVariant.VALUES) {
            var holder = byVariant[variant.ordinal()];

            if (holder != null) {
                row.put(variant, holder);
            }
        }

        TABLE.put(caste, row);
    }

    /** {@return this caste in this strain, or null when the strain has none} */
    @SuppressWarnings("unchecked")
    public static <T extends Entity> @Nullable EntityType<T> type(Caste caste, AlienVariant variant) {
        var holder = TABLE.get(caste).get(variant);
        return holder == null ? null : (EntityType<T>) holder.get();
    }

    /** {@return the strain this entity type belongs to, or null when it is not in the table} */
    public static @Nullable AlienVariant variantOf(EntityType<?> type) {
        return reverseVariants().get(type);
    }

    /** {@return the caste this entity type is, or null when it is not in the table} */
    public static @Nullable Caste casteOf(EntityType<?> type) {
        reverseVariants();
        return casteByType.get(type);
    }

    private static Map<EntityType<?>, AlienVariant> reverseVariants() {
        var map = variantByType;

        if (map == null) {
            var variants = new IdentityHashMap<EntityType<?>, AlienVariant>();
            var castes = new IdentityHashMap<EntityType<?>, Caste>();

            TABLE.forEach((caste, row) -> row.forEach((variant, holder) -> {
                var type = holder.get();
                variants.put(type, variant);
                castes.put(type, caste);
            }));

            casteByType = castes;
            variantByType = map = variants;
        }

        return map;
    }
}
