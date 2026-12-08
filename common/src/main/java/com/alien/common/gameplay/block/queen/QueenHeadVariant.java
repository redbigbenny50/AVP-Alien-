package com.alien.common.gameplay.block.queen;

/**
 * Queen texture variant of a placed queen head. {@link #entityTextureName()} is the stem of
 * {@code textures/entity/<name>.png}, the same stem the item renderer configs use.
 */
public enum QueenHeadVariant {

    QUEEN("queen"),
    ABERRANT("aberrant_queen"),
    IRRADIATED("irradiated_queen"),
    NETHER("nether_queen");

    private final String entityTextureName;

    QueenHeadVariant(String entityTextureName) {
        this.entityTextureName = entityTextureName;
    }

    public String entityTextureName() {
        return entityTextureName;
    }
}
