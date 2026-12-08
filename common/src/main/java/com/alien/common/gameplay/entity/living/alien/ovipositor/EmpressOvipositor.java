package com.alien.common.gameplay.entity.living.alien.ovipositor;

import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

/**
 * The empress's eggsack: bigger than a queen's, with its own model and textures and no chained form (she can't be
 * chained or inhibited). A separate type so it never carries the queen's captive branch. Inherits the rest from
 * {@link Ovipositor}, including discarding itself once no living royal is under it.
 */
public class EmpressOvipositor extends Ovipositor {

    /**
     * Her eggsack's attributes. Every LivingEntity type needs a supplier registered or creating one throws. Tougher
     * than the queen's sack.
     */
    public static AttributeSupplier.Builder createEmpressOvipositorAttributes() {
        return createMobAttributes()
            .add(Attributes.MAX_HEALTH, 200)
            .add(Attributes.MOVEMENT_SPEED, 0);
    }

    public EmpressOvipositor(EntityType<? extends EmpressOvipositor> entityType, Level level) {
        super(entityType, level);
    }

    /** Empresses only. The QUEENS tag includes empresses, so without this an empress sack could ride a queen. */
    @Override
    protected final boolean canRide(@NotNull Entity vehicle) {
        return super.canRide(vehicle) && vehicle.getType().is(AlienEntityTypeTags.EMPRESSES);
    }
}
