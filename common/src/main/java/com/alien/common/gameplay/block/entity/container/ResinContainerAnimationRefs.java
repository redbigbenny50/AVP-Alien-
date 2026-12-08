package com.alien.common.gameplay.block.entity.container;

import com.blib.api.client.animation.v1.track.AzTrackHandle;

/**
 * The container's four clips: {@code closed} and {@code open} are resting loops, {@code opening} and {@code closing}
 * the one-shots between them. Both transitions hold their last frame, so a lid caught mid-swing by a chunk unload
 * settles on its target pose.
 */
public final class ResinContainerAnimationRefs {

    /**
     * Its own track handle: {@code AzAlienAnimationUtil.BODY} is typed {@code AzTrackHandle<Alien>} and will not accept
     * a block entity.
     */
    public static final AzTrackHandle<ResinContainerBlockEntity> BODY = AzTrackHandle.declare("body");

    public static final String OPENING = "opening";

    public static final String OPEN = "open";

    public static final String CLOSING = "closing";

    public static final String CLOSED = "closed";

    /** Both transition clips are 0.5s in the art. */
    public static final int TRANSITION_TICKS = 10;

    private ResinContainerAnimationRefs() {}
}
