package xyz.nikitacartes.optimizedcushions.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
//? if >=26.4 {
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
//?}
import java.util.ArrayList;
//? if neoforge {
/*import java.util.List;
*///?}
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xyz.nikitacartes.optimizedcushions.CushionBaker;
import xyz.nikitacartes.optimizedcushions.CushionSectionTasks;
import xyz.nikitacartes.optimizedcushions.CushionTracker;

@Mixin(SectionCompiler.class)
public abstract class SectionCompilerMixin {
    // 26.4: getOrBeginLayer now returns SectionBufferBuilder (native addQuad).
    //? if >=26.4 {
    @Shadow
    protected abstract SectionBufferBuilder getOrBeginLayer(Map<ChunkSectionLayer, SectionBufferBuilder> startedLayers, SectionBufferBuilderPack builders, ChunkSectionLayer layer);
    //?} else {
    /*@Shadow
    protected abstract BufferBuilder getOrBeginLayer(Map<ChunkSectionLayer, BufferBuilder> startedLayers, SectionBufferBuilderPack builders, ChunkSectionLayer layer);
    *///?}

    private static final Logger optimizedcushions$LOGGER = LoggerFactory.getLogger("optimizedcushions");
    /**
     * Appends this section's baked cushions to CUTOUT after the block loop, before
     * meshes build. NeoForge shims 4-arg {@code compile} into a 5-arg overload: targeted explicitly.
     */
    @Inject(
        //? if neoforge {
        /*method = "compile(Lnet/minecraft/core/SectionPos;Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;Lcom/mojang/blaze3d/vertex/VertexSorting;Lnet/minecraft/client/renderer/SectionBufferBuilderPack;Ljava/util/List;)Lnet/minecraft/client/renderer/chunk/SectionCompiler$Results;",
        *///?} else {
        method = "compile",
        //?}
        at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;", ordinal = 0),
        slice = @Slice(
            from = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;betweenClosed(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)Ljava/lang/Iterable;"),
            to = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;")
        )
    )
    private void optimizedcushions$bakeCushions(
        final SectionPos sectionPos,
        final RenderSectionRegion region,
        final VertexSorting vertexSorting,
        final SectionBufferBuilderPack builders,
        //? if neoforge {
        /*final List<?> additionalRenderers,
        *///?}
        final CallbackInfoReturnable<SectionCompiler.Results> cir,
        // 26.4: startedLayers values are SectionBufferBuilder, not BufferBuilder.
        //? if >=26.4 {
        final @Local(name = "startedLayers") Map<ChunkSectionLayer, SectionBufferBuilder> startedLayers
        //?} else {
        /*final @Local(name = "startedLayers") Map<ChunkSectionLayer, BufferBuilder> startedLayers
        *///?}
    ) {
        Map<Integer, CushionTracker.Snapshot> cushions = CushionTracker.getForSection(sectionPos.asLong());
        if (cushions == null || cushions.isEmpty()) {
            return;
        }

        //? if >=26.4 {
        SectionBufferBuilder builder = getOrBeginLayer(startedLayers, builders, ChunkSectionLayer.CUTOUT);
        //?} else {
        /*BufferBuilder builder = getOrBeginLayer(startedLayers, builders, ChunkSectionLayer.CUTOUT);
        *///?}

        // Copy: inner maps are live, direct iteration could bake a torn set.
        Level clientLevel = Minecraft.getInstance().level;
        for (CushionTracker.Snapshot cushion : new ArrayList<>(cushions.values())) {
            // Foreign level: bake, flag flip, and eviction each skip/handle it elsewhere.
            if (cushion.level() != clientLevel) {
                continue;
            }
            try {
                CushionBaker.emit(builder, cushion, sectionPos, region);
            } catch (Exception e) {
                optimizedcushions$LOGGER.warn("Failed to bake cushion {}", cushion, e);
            }
        }

        CushionSectionTasks.addTask(sectionPos.asLong(), () -> CushionTracker.commitBakedSection(sectionPos.asLong()));
    }
}
