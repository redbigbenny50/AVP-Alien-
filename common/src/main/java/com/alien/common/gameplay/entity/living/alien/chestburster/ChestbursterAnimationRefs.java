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
     * One "slither" clip for head and tail. It plays on the tail track over the head track's idle; BLib applies tracks
     * in registration order, tail last, so the slither wins on shared bones while head and neck keep idle and
     * head-look.
     */
    public static final String SLITHER_TAIL_ANIMATION_NAME = "slither";
}
