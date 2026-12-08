package com.alien.common.gameplay.entity.living.alien.adolescent;

/**
 * Clip names for the adolescent skeleton. These are whole-body clips; dotted names are sub-names, not limb tracks, so
 * everything dispatches on {@code AzAlienAnimationUtil.BODY}. The royal adolescent uses the same {@link Adolescent}
 * class and an identical clip set, so one dispatcher drives both.
 */
public class AdolescentAnimationRefs {

    // #####################
    // ## ANIMATION NAMES ##
    // #####################

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String WALK_ANIMATION_NAME = "walk";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String POUNCE_ANIMATION_NAME = "pounce";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    /** Replaces the old per-arm claw clip: the rework animates the whole swipe in one clip. */
    public static final String ATTACK_SWIPE_ANIMATION_NAME = "attack.swipe";

    /** Bite used while swimming - the land bite reads wrong with no ground contact. */
    public static final String SWIM_ATTACK_BITE_ANIMATION_NAME = "swim.attack.bite";

    // ## MOLT ##
    // Molt clips are keyed by destination (molt.drone.*, molt.runner.*, ...), picked through the per-entity selector on
    // CocoonAnimationStateTracker. The adolescent is only ever a molt source, so the pair is enter-oriented and there
    // is
    // no emerge clip.

    private static final String MOLT_PREFIX = "molt.";

    private static final String MOLT_ENTER_SUFFIX = ".enter";

    private static final String MOLT_LOOP_SUFFIX = ".loop";

    /**
     * Forms the adolescent has molt clips for. Keep in step with the art: an unlisted form falls back to the drone
     * pair, since an unresolved clip name fails silently every frame.
     */
    private static final java.util.Set<String> MOLT_FORMS = java.util.Set.of(
        // adolescent.animation.json
        "drone",
        "runner",
        "spitter",
        // royal_adolescent.animation.json - same class and animator, only the file differs (getAnimationLocation checks
        // isRoyal()), so names must agree across all three files.
        "praetorian",
        "crusher",
        // predalien_adolescent.animation.json - its own dispatcher and animator, but the same names.
        "predalien"
    );

    private static final String MOLT_FALLBACK_FORM = "drone";

    /** Wrapping up, holding on its last frame until the loop takes over. */
    public static String moltEnterFor(String form) {
        return MOLT_PREFIX + resolveForm(form) + MOLT_ENTER_SUFFIX;
    }

    /** The in-cocoon loop, which on this caste covers the whole molt - see GrowthManager's destination collapse. */
    public static String moltLoopFor(String form) {
        return MOLT_PREFIX + resolveForm(form) + MOLT_LOOP_SUFFIX;
    }

    private static String resolveForm(String form) {
        return form != null && MOLT_FORMS.contains(form) ? form : MOLT_FALLBACK_FORM;
    }
}
