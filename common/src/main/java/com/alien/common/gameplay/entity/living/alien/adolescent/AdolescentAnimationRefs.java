package com.alien.common.gameplay.entity.living.alien.adolescent;

/**
 * Clip names for the adolescent skeleton. These are whole-body clips; dotted names are sub-names, not limb tracks, so
 * everything dispatches on {@code AzAlienAnimationUtil.BODY}. The royal adolescent uses the same {@link Adolescent}
 * class and the same clip names except the molt clips (see the form lists below), so one dispatcher drives both.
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

    /*
     * The molt forms each animation file has clips for; the first is the fallback. Keep in step with the art: an
     * unresolved clip name fails silently every frame. The fallback is used when the adolescent is netted or asleep
     * rather than cocooning (no target form), so each file needs one of its own.
     */

    /** adolescent.animation.json. */
    public static final java.util.List<String> ADOLESCENT_FORMS = java.util.List.of("drone", "runner", "spitter");

    /** royal_adolescent.animation.json - same class and animator, only the file differs (isRoyal()). */
    public static final java.util.List<String> ROYAL_ADOLESCENT_FORMS = java.util.List.of("praetorian", "crusher");

    /** predalien_adolescent.animation.json - its own animator, same names. */
    public static final java.util.List<String> PREDALIEN_ADOLESCENT_FORMS = java.util.List.of("predalien");

    /** Wrapping up, holding on its last frame until the loop takes over. */
    public static String moltEnterFor(String form, java.util.List<String> fileForms) {
        return MOLT_PREFIX + resolveForm(form, fileForms) + MOLT_ENTER_SUFFIX;
    }

    /** The in-cocoon loop, which on this caste covers the whole molt - see GrowthManager's destination collapse. */
    public static String moltLoopFor(String form, java.util.List<String> fileForms) {
        return MOLT_PREFIX + resolveForm(form, fileForms) + MOLT_LOOP_SUFFIX;
    }

    private static String resolveForm(String form, java.util.List<String> fileForms) {
        return form != null && fileForms.contains(form) ? form : fileForms.get(0);
    }
}
