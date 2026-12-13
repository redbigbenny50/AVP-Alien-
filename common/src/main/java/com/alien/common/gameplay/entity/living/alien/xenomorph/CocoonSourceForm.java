package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.blib.api.common.codec.v1.stream.impl.EnumStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.mojang.serialization.Codec;

/**
 * Which creature a metamorphosing xenomorph came from, recorded on the destination entity so the client can pick a
 * source-specific emerge clip. Only the queen uses it ({@code molt.prae} or {@code molt.crusher}); {@link #NONE} keeps
 * the shared {@code molt.emerge}. Synced like {@link CocoonState}.
 */
public enum CocoonSourceForm {

    NONE,
    PRAETORIAN,
    CRUSHER;

    public static final Codec<CocoonSourceForm> PERSISTENT_CODEC = Codec.STRING.xmap(
        name -> {
            // An unknown saved name (renamed or removed later, or edited data) reads as NONE instead of failing.
            for (var value : CocoonSourceForm.values()) {
                if (value.name().equals(name)) {
                    return value;
                }
            }

            return NONE;
        },
        CocoonSourceForm::name
    );

    public static final StreamCodec<CocoonSourceForm> STREAM_CODEC = EnumStreamCodec.of(CocoonSourceForm.class, NONE);
}
