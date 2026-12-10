package com.alien.mixin;

import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Opens a template's palettes, so the hive salvage can sweep only the cells a stamp really writes (HiveSalvage):
 * sweeping the whole box copied ores the stamp left in place and drained chests it never touched.
 */
@Mixin(StructureTemplate.class)
public interface StructureTemplateAccessor {

    @Accessor("palettes")
    List<StructureTemplate.Palette> avp_alien$palettes();
}
