package com.alien.common.gameplay.item;

import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.lifecycle.QueenInhibitionService;
import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * The inhibitor: right-click a queen to clamp it to her crest. She becomes a contained breeder, severed from her hive
 * with no claim (see {@code QueenCaptivity}), though she can still fight. Chaining her later gives her the chained
 * eggsack. Only a queen who cannot resist may be inhibited ({@link Queen#canBeInhibited()}); a refusal hisses and shows
 * the reason on the action bar.
 */
public class InhibitorItem extends Item {

    private static final String NOT_SUBDUED_KEY = "message.avp_alien.inhibitor.not_subdued";

    private static final String ALREADY_ATTACHED_KEY = "message.avp_alien.inhibitor.already_attached";

    public InhibitorItem(Properties properties) {
        super(properties);
    }

    @Override
    public @NotNull InteractionResult interactLivingEntity(
        @NotNull ItemStack stack,
        @NotNull Player player,
        @NotNull LivingEntity target,
        @NotNull InteractionHand hand
    ) {
        if (!(target instanceof Queen queen)) {
            return super.interactLivingEntity(stack, player, target, hand);
        }

        // Every decision below is server-only: the client can't answer canBeInhibited() (anchors, lifecycle phase and
        // the
        // player-placed flag aren't synced). The client just reports SUCCESS so the arm swings.
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return InteractionResult.sidedSuccess(true);
        }

        if (queen.isInhibited()) {
            player.displayClientMessage(Component.translatable(ALREADY_ATTACHED_KEY), true);
            return InteractionResult.sidedSuccess(false);
        }

        if (!queen.canBeInhibited()) {
            player.displayClientMessage(Component.translatable(NOT_SUBDUED_KEY), true);
            serverLevel.playSound(
                null,
                queen.getX(),
                queen.getY(),
                queen.getZ(),
                AlienSoundEvents.ENTITY_XENOMORPH_HISS.get(),
                SoundSource.HOSTILE,
                1.2F,
                0.9F
            );
            return InteractionResult.sidedSuccess(false);
        }

        queen.setInhibited(true);
        QueenInhibitionService.onInhibited(serverLevel, queen);

        // The clamp locking on - deliberately not the bind anchors' chain sound, so the two are distinguishable by ear.
        serverLevel.playSound(
            null,
            queen.getX(),
            queen.getY(),
            queen.getZ(),
            SoundEvents.IRON_DOOR_CLOSE,
            SoundSource.HOSTILE,
            1.0F,
            0.8F
        );

        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }

        return InteractionResult.sidedSuccess(false);
    }
}
