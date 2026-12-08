package com.alien.common.gameplay.block.jelly;

import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;

/**
 * Which kind of jelly a vat holds, as a block-state property so the structure parser can read it from a palette. An
 * irradiated hive converts its royal and scourge vats to IRRADIATED and runs on that pool alone. Anything switching on
 * this must handle all three kinds; use switches, not {@code == SCOURGE ? scourge : royal} ternaries.
 */
public enum JellyType implements StringRepresentable {

    ROYAL("royal"),
    SCOURGE("scourge"),
    IRRADIATED("irradiated");

    private final String name;

    JellyType(String name) {
        this.name = name;
    }

    @Override
    public @NotNull String getSerializedName() {
        return name;
    }
}
