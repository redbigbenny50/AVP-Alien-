package com.alien.client.render;

import com.blib.api.client.render.v1.lod.AzLodConfig;

/**
 * Distance LOD shared by every adult and adolescent xenomorph renderer (not eggs, facehuggers, chestbursters, cocoons
 * or eggsacks): animation LOD only. Bone LOD stays off because BLib's default hides bones more than 3 levels deep past
 * 40 blocks, which on our deep rigs removes the head, arms, legs and tail.
 */
public final class AlienLod {

    /** Animate every other tick past 48 blocks; never hide bones. */
    public static final AzLodConfig CONFIG = AzLodConfig.builder()
        .animLod(48, 2)
        .build();

    private AlienLod() {}
}
