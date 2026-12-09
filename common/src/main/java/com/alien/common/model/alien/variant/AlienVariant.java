package com.alien.common.model.alien.variant;

import com.just.core.functional.option.Option;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum AlienVariant {

    NORMAL(0, ""),
    NETHER(1, "nether_"),
    ABERRANT(2, "aberrant_"),
    IRRADIATED(3, "irradiated_");

    public static final AlienVariant[] VALUES = values();

    private static final Map<Integer, AlienVariant> BY_ID = Arrays.stream(values())
        .collect(Collectors.toMap(AlienVariant::getId, Function.identity()));

    public static Option<AlienVariant> getById(int id) {
        return Option.ofNullable(BY_ID.get(id));
    }

    private final int id;

    private final String resourcePrefix;

    AlienVariant(int id, String resourcePrefix) {
        this.id = id;
        this.resourcePrefix = resourcePrefix;
    }

    /**
     * What goes in front of a name for this strain's own ids and files: "" for normal, "nether_" and so on. Entity ids,
     * item ids and texture files all use it (nether_drone, nether_chitin, nether_ovipositor.png).
     */
    public String resourcePrefix() {
        return resourcePrefix;
    }

    public int getId() {
        return id;
    }
}
