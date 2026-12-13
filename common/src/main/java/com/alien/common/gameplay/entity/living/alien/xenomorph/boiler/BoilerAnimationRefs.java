package com.alien.common.gameplay.entity.living.alien.xenomorph.boiler;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.blib.api.client.animation.v1.track.AzTrackHandle;

public class BoilerAnimationRefs {

    /**
     * The boiler's one track. Named "body" like every other caste's, because shared code (the cocoon, net and
     * resonator-sleep clips) plays on that name; a track the animator lacks is skipped silently.
     */
    public static final AzTrackHandle<Alien> FULL_BODY = AzTrackHandle.declare("body");

    // The boiler has no attacks (it is blind and tracks players by sound only), so it has no attack clips.
    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String JUMP_ANIMATION_NAME = "jump";

    public static final String LAND_ANIMATION_NAME = "land";

    /** There is no molt.emerge, so the tracker reverses this clip for the exit. */
    public static final String MOLT_ENTER_ANIMATION_NAME = "molt.enter";

    /** The in-cocoon loop, also held while netted or resonance-asleep. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";
}
