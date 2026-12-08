package com.alien.common.model.parasite;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;

/**
 * Datapack description of where a facehugger sits on a host's face, loaded from
 * {@code data/<namespace>/head_data/<name>.json} by {@code HeadAttachmentReloadListener}, synced via
 * {@code S2CHeadAttachmentDataPayload} and used by {@code FacehuggerModelRenderer}. Values are in model pixels:
 * {@code entity}, head {@code size}, {@code pivot}, and optional {@code vertical_offset} / {@code face_offset}.
 * Optional {@code reference_height} (blocks) scales placement by each host's actual hitbox height (e.g. MCA villagers);
 * leave it out for mobs whose hitbox changes with pose.
 */
public record HeadAttachmentProfile(
    ResourceLocation entity,
    Vec3 size,
    Vec3 pivot,
    Optional<Double> verticalOffset,
    Optional<Double> faceOffset,
    Optional<Double> referenceHeight
) {

    private static final Codec<Vec3> VEC3_CODEC = Codec.DOUBLE.listOf()
        .comapFlatMap(
            list -> list.size() == 3
                ? DataResult.success(new Vec3(list.get(0), list.get(1), list.get(2)))
                : DataResult.error(() -> "Expected exactly 3 elements, got " + list.size()),
            vec -> List.of(vec.x, vec.y, vec.z)
        );

    public static final Codec<HeadAttachmentProfile> CODEC = RecordCodecBuilder.create(
        instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("entity").forGetter(HeadAttachmentProfile::entity),
            VEC3_CODEC.fieldOf("size").forGetter(HeadAttachmentProfile::size),
            VEC3_CODEC.fieldOf("pivot").forGetter(HeadAttachmentProfile::pivot),
            Codec.DOUBLE.optionalFieldOf("vertical_offset").forGetter(HeadAttachmentProfile::verticalOffset),
            Codec.DOUBLE.optionalFieldOf("face_offset").forGetter(HeadAttachmentProfile::faceOffset),
            Codec.DOUBLE.optionalFieldOf("reference_height").forGetter(HeadAttachmentProfile::referenceHeight)
        ).apply(instance, HeadAttachmentProfile::new)
    );
}
