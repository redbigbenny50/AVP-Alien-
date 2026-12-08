package com.alien.common.util;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.hive.faction.FactionMembershipTransfer;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.entity.v1.EntityTransitionUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;

public class AlienTransitionUtil {

    public static <T extends Alien> AlienTransitionResult transitionIntoVariant(T alien, AlienVariant alienVariant) {
        var level = alien.level();

        if (level.isClientSide) {
            // Entities can't be created client-side.
            return AlienTransitionResult.ClientSide.INSTANCE;
        }

        if (alien.getVariant() == alienVariant) {
            return AlienTransitionResult.AlreadyDesiredVariant.INSTANCE;
        }

        @SuppressWarnings("unchecked")
        var variantType = (EntityType<T>) alien.getTypeForVariant(alienVariant);

        if (variantType == null) {
            return AlienTransitionResult.NoTypeForVariant.INSTANCE;
        }

        // Snapshot hive faction membership before transitionInto discards the old entity, and re-apply it to the new
        // one; the lineage invariant task evicts any resulting variant mismatch.
        var factionSnapshot = FactionMembershipTransfer.snapshot(alien);

        var result = EntityTransitionUtil.transitionInto(alien, variantType);

        if (
            result instanceof EntityTransitionUtil.EntityTransitionResult.Success<?> success
                && level instanceof ServerLevel serverLevel
        ) {
            FactionMembershipTransfer.apply(factionSnapshot, success.newEntity());
            LocationMembership.autoJoinAtPosition(success.newEntity(), serverLevel);
        }

        return new AlienTransitionResult.Result(result);
    }

    public sealed interface AlienTransitionResult {

        enum ClientSide implements AlienTransitionResult {
            INSTANCE
        }

        enum AlreadyDesiredVariant implements AlienTransitionResult {
            INSTANCE
        }

        enum NoTypeForVariant implements AlienTransitionResult {
            INSTANCE
        }

        record Result(EntityTransitionUtil.EntityTransitionResult result) implements AlienTransitionResult {}
    }
}
