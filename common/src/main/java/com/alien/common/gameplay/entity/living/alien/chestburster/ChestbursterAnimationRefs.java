package com.alien.common.gameplay.entity.living.alien.chestburster;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.blib.api.client.animation.v1.track.AzTrackHandle;

public class ChestbursterAnimationRefs {

    public static final AzTrackHandle<Alien> HEAD = AzTrackHandle.declare("head");

    public static final AzTrackHandle<Alien> TAIL = AzTrackHandle.declare("tail");

    public static final String BITE_HEAD_ANIMATION_NAME = "bite";

    public static final String IDLE_HEAD_ANIMATION_NAME = "idle";

    public static final String LOOK_HEAD_ANIMATION_NAME = "look";

    /**
     * [stated] Oct 19 - the head and tail slithers are now ONE clip, "slither" (tail and body). It still plays on the
     * tail track over the head track's idle: BLib applies tracks in the order they are registered, the tail track last,
     * so on any bone both touch the slither wins and the head and neck keep the idle and head-look.
     */
    public static final String SLITHER_TAIL_ANIMATION_NAME = "slither";
}
