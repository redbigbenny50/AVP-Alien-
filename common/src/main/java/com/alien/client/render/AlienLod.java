package com.alien.client.render;

import com.blib.api.client.render.v1.lod.AzLodConfig;

/**
 * The distance level-of-detail every xenomorph renderer uses (Azure's LOD work, AVP-Alien PR #5).
 * <p>
 * Oct 9 - ANIMATION LOD ONLY. Past 48 blocks a xenomorph's animation updates every other tick instead of every frame,
 * which is invisible at that range and saves the animation work for every far-away alien.
 * <p>
 * ⚠ BLib's {@link AzLodConfig#DEFAULT} also has BONE LOD: past 40 blocks it hides every bone more than 3 levels below
 * the model's root. Measured on our geo models, that is 85-90% of a xenomorph's bones - the HEAD, JAWS, ARMS, LEGS,
 * crests and tail - so a xeno at 40+ blocks would render as a bare torso. Our rigs are deep (root, body, torso, chest,
 * neck, head...), so a depth cut that suits shallow models removes whole body parts here. Bone LOD stays off until it
 * can be tuned per model (a much higher depth, or a list of bones safe to drop such as inner jaws and teeth).
 */
public final class AlienLod {

    /** Animate every other tick past 48 blocks; never hide bones. */
    public static final AzLodConfig CONFIG = AzLodConfig.builder()
        .animLod(48, 2)
        .build();

    private AlienLod() {}
}
