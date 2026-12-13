package com.alien.neoforge.client.render;

import com.alien.AlienResources;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class ResinAlphaBakedModel extends BakedModelWrapper<BakedModel> {

    private static final int RESIN_ALPHA = (int) (0.75F * 255.0F);

    private static final int RESIN_ALPHA_MASK = RESIN_ALPHA << 24;

    // Keyed by block id: getModels() holds one top-level model per block state (id = block id) and one per item
    // (variant "inventory"). Only the block states are wrapped, so placed veins and webs are see-through while their
    // items stay opaque flat icons, the same as on Fabric.
    private static final Set<ResourceLocation> RESIN_BLOCK_IDS = Set.of(
        AlienResources.location("aberrant_resin_vein"),
        AlienResources.location("aberrant_resin_web"),
        AlienResources.location("irradiated_resin_vein"),
        AlienResources.location("irradiated_resin_web"),
        AlienResources.location("nether_resin_vein"),
        AlienResources.location("nether_resin_web"),
        AlienResources.location("resin_vein"),
        AlienResources.location("resin_web")
    );

    private static final IQuadTransformer RESIN_ALPHA_TRANSFORMER = quad -> {
        var vertices = quad.getVertices();

        for (var vertex = 0; vertex < 4; vertex++) {
            var offset = vertex * IQuadTransformer.STRIDE + IQuadTransformer.COLOR;
            vertices[offset] = (vertices[offset] & 0x00FFFFFF) | RESIN_ALPHA_MASK;
        }
    };

    // Faded copy of each source quad, made once instead of on every chunk rebuild. Per wrapper, so a resource reload
    // (which bakes new wrappers) drops the old quads. Concurrent because sections are meshed on worker threads.
    private final Map<BakedQuad, BakedQuad> fadedQuads = new ConcurrentHashMap<>();

    public ResinAlphaBakedModel(BakedModel originalModel) {
        super(originalModel);
    }

    public static void modifyBakingResult(ModelEvent.ModifyBakingResult event) {
        event.getModels().replaceAll(ResinAlphaBakedModel::wrapResinModel);
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand) {
        return transform(originalModel.getQuads(state, side, rand));
    }

    @Override
    public List<BakedQuad> getQuads(
        @Nullable BlockState state,
        @Nullable Direction side,
        RandomSource rand,
        ModelData extraData,
        @Nullable RenderType renderType
    ) {
        return transform(originalModel.getQuads(state, side, rand, extraData, renderType));
    }

    private static BakedModel wrapResinModel(ModelResourceLocation location, BakedModel model) {
        if (
            model instanceof ResinAlphaBakedModel
                || ModelResourceLocation.INVENTORY_VARIANT.equals(location.getVariant())
                || !RESIN_BLOCK_IDS.contains(location.id())
        ) {
            return model;
        }

        return new ResinAlphaBakedModel(model);
    }

    private List<BakedQuad> transform(List<BakedQuad> quads) {
        if (quads.isEmpty()) {
            return quads;
        }

        var faded = new ArrayList<BakedQuad>(quads.size());
        for (var quad : quads) {
            faded.add(fadedQuads.computeIfAbsent(quad, RESIN_ALPHA_TRANSFORMER::process));
        }
        return faded;
    }
}
