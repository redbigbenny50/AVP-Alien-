package com.alien.common.gameplay.entity.living.alien.xenomorph.boiler;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.blib.api.client.animation.v1.track.AzTrackHandle;

public class BoilerAnimationRefs {

    public static final AzTrackHandle<Alien> FULL_BODY = AzTrackHandle.declare("full_body");

    // The boiler has no attacks (it tracks players by sound and sight), so it has no attack clips.
    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String JUMP_ANIMATION_NAME = "jump";

    public static final String LAND_ANIMATION_NAME = "land";

    /** Enter only: there is no molt.loop or molt.emerge, so the tracker reverses this clip for the exit. */
    public static final String MOLT_ENTER_ANIMATION_NAME = "molt.enter";

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";
}
