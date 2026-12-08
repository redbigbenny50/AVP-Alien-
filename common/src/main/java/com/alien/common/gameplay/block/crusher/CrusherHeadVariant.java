package com.alien.common.gameplay.block.crusher;

/**
 * Crusher texture variant of a placed crusher head. {@link #entityTextureName()} is the stem of
 * {@code textures/entity/<name>.png}, the same stem the item renderer configs use.
 */
public enum CrusherHeadVariant {

    CRUSHER("crusher"),
    ABERRANT("aberrant_crusher"),
    IRRADIATED("irradiated_crusher"),
    NETHER("nether_crusher");

    private final String entityTextureName;

    CrusherHeadVariant(String entityTextureName) {
        this.entityTextureName = entityTextureName;
    }

    public String entityTextureName() {
        return entityTextureName;
    }
}
