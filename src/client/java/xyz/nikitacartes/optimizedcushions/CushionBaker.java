package xyz.nikitacartes.optimizedcushions;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
//? if >=26.4 {
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
//?}
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Util;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.LightLayer;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Captures the vanilla cushion entity model geometry (with the exact PoseStack transforms
 * {@code CushionRenderer.submit} applies) once per model bake, and emits it into chunk
 * section buffers with entity-style lighting: a flat lightmap sampled at the entity's
 * light probe position and the fixed two-directional diffuse the entity shader would apply.
 */
public final class CushionBaker {
    private record QuadTemplate(Vector3f[] positions, float[] u, float[] v, Direction face) {
    }

    private record CaptureSet(EntityModelSet source, Map<Direction, List<QuadTemplate>> byDirection) {
    }

    // Inlined from com.mojang.blaze3d.platform.Lighting: that class is client-only,
    // so no access widener is needed and a Mojang descriptor change cannot break boot.
    private static final Vector3fc LIGHT_0 = new Vector3f(0.2F, 1.0F, -0.7F).normalize();
    private static final Vector3fc LIGHT_1 = new Vector3f(-0.2F, 1.0F, 0.7F).normalize();
    private static final Vector3fc NETHER_LIGHT_0 = new Vector3f(0.2F, 1.0F, -0.7F).normalize();
    private static final Vector3fc NETHER_LIGHT_1 = new Vector3f(-0.2F, -1.0F, 0.7F).normalize();
    private static final float[] DIFFUSE_DEFAULT = diffuseByFace(LIGHT_0, LIGHT_1);
    private static final float[] DIFFUSE_NETHER = diffuseByFace(NETHER_LIGHT_0, NETHER_LIGHT_1);
    private static final EnumMap<DyeColor, Identifier> SPRITE_IDS = Util.make(new EnumMap<>(DyeColor.class), sprites -> {
        for (DyeColor color : DyeColor.values()) {
            sprites.put(color, Identifier.withDefaultNamespace("entity/cushion/" + color.getName() + "_cushion"));
        }
    });

    private static volatile CaptureSet captured;

    private CushionBaker() {
    }

    /** Called on section meshing worker threads (vanilla and Sodium alike: both regions expose block/sky brightness and cardinal lighting). */
    public static void emit(final VertexConsumer buffer, final CushionTracker.Snapshot cushion, final SectionPos sectionPos, final BlockAndTintGetter region) {
        Prepared prepared = prepare(cushion, sectionPos, region);
        if (prepared.quads().isEmpty()) {
            return;
        }
        QuadInstance instance = new QuadInstance();
        instance.setLightCoords(prepared.light());

        // 26.4 removed VertexConsumer.putBlockBakedQuad; emulate the offset via a translated pose.
        //? if >=26.4 {
        PoseStack offsetStack = new PoseStack();
        offsetStack.translate(prepared.offsetX(), prepared.offsetY(), prepared.offsetZ());
        PoseStack.Pose offsetPose = offsetStack.last();
        //?}

        for (ColoredQuad colored : prepared.quads()) {
            instance.setColor(colored.color());
            //? if >=26.4 {
            buffer.putBakedQuad(offsetPose, colored.quad(), instance);
            //?} else {
            /*buffer.putBlockBakedQuad(prepared.offsetX(), prepared.offsetY(), prepared.offsetZ(), colored.quad(), instance);
            *///?}
        }
    }

    // 26.4: SectionCompiler meshes into SectionBufferBuilder via native addQuad.
    // The VertexConsumer overload above stays for the Sodium path.
    //? if >=26.4 {
    public static void emit(final SectionBufferBuilder buffer, final CushionTracker.Snapshot cushion, final SectionPos sectionPos, final BlockAndTintGetter region) {
        Prepared prepared = prepare(cushion, sectionPos, region);
        if (prepared.quads().isEmpty()) {
            return;
        }
        QuadInstance instance = new QuadInstance();
        instance.setLightCoords(prepared.light());
        for (ColoredQuad colored : prepared.quads()) {
            instance.setColor(colored.color());
            buffer.addQuad(prepared.offsetX(), prepared.offsetY(), prepared.offsetZ(), colored.quad(), instance);
        }
    }
    //?}

    private record ColoredQuad(BakedQuad quad, int color) {
    }

    private record Prepared(List<ColoredQuad> quads, int light, float offsetX, float offsetY, float offsetZ) {
        static Prepared empty() {
            return new Prepared(List.of(), 0, 0.0F, 0.0F, 0.0F);
        }
    }

    /** Builds every quad for one cushion snapshot; the two emit overloads differ only in the sink call. */
    private static Prepared prepare(final CushionTracker.Snapshot cushion, final SectionPos sectionPos, final BlockAndTintGetter region) {
        // Worker threads can race atlas reload / init / disconnect: isolate per cushion
        // so one bad lookup never aborts the whole section.
        Minecraft mc = Minecraft.getInstance();
        List<QuadTemplate> quads;
        try {
            quads = templates(cushion.dir());
        } catch (Exception e) {
            return Prepared.empty();
        }
        TextureAtlasSprite sprite;
        try {
            var atlasManager = mc.getAtlasManager();
            sprite = atlasManager.getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(SPRITE_IDS.get(cushion.color()));
        } catch (Exception e) {
            return Prepared.empty();
        }
        int light = LightCoordsUtil.pack(
            region.getBrightness(LightLayer.BLOCK, cushion.lightPos()),
            region.getBrightness(LightLayer.SKY, cushion.lightPos())
        );
        float[] diffuse = CardinalLighting.NETHER.equals(region.cardinalLighting()) ? DIFFUSE_NETHER : DIFFUSE_DEFAULT;
        // 26.4 SectionBufferBuilder packs the quad offset in 1/15-block steps, so a fractional
        // offset moves the cushion by up to half a pixel. Keep the offset on whole blocks and
        // put the fraction into the vertex positions, which stay full floats.
        double blockX = Math.floor(cushion.x());
        double blockY = Math.floor(cushion.y());
        double blockZ = Math.floor(cushion.z());
        Vector3f fraction = new Vector3f((float)(cushion.x() - blockX), (float)(cushion.y() - blockY), (float)(cushion.z() - blockZ));
        float offsetX = (float)(blockX - sectionPos.minBlockX());
        float offsetY = (float)(blockY - sectionPos.minBlockY());
        float offsetZ = (float)(blockZ - sectionPos.minBlockZ());
        BakedQuad.MaterialInfo materialInfo = new BakedQuad.MaterialInfo(sprite, ChunkSectionLayer.CUTOUT, null, null, null, -1, null, 0);
        List<ColoredQuad> colored = new ArrayList<>(quads.size());
        for (QuadTemplate template : quads) {
            BakedQuad quad = new BakedQuad(
                template.positions()[0].add(fraction, new Vector3f()),
                template.positions()[1].add(fraction, new Vector3f()),
                template.positions()[2].add(fraction, new Vector3f()),
                template.positions()[3].add(fraction, new Vector3f()),
                UVPair.pack(sprite.getU(template.u()[0]), sprite.getV(template.v()[0])),
                UVPair.pack(sprite.getU(template.u()[1]), sprite.getV(template.v()[1])),
                UVPair.pack(sprite.getU(template.u()[2]), sprite.getV(template.v()[2])),
                UVPair.pack(sprite.getU(template.u()[3]), sprite.getV(template.v()[3])),
                template.face(),
                materialInfo
            );
            colored.add(new ColoredQuad(quad, ARGB.gray(diffuse[template.face().get3DDataValue()])));
        }
        return new Prepared(colored, light, offsetX, offsetY, offsetZ);
    }

    private static List<QuadTemplate> templates(final Direction direction) {
        Minecraft mc = Minecraft.getInstance();
        EntityModelSet models = mc.getEntityModels();
        CaptureSet set = captured;
        if (set == null || set.source() != models) {
            synchronized (CushionBaker.class) {
                set = captured;
                if (set == null || set.source() != models) {
                    set = new CaptureSet(models, capture(models));
                    captured = set;
                }
            }
        }

        return set.byDirection().get(direction);
    }

    /** Replays the transforms of CushionRenderer.submit for each horizontal facing. */
    private static Map<Direction, List<QuadTemplate>> capture(final EntityModelSet models) {
        ModelPart root = models.bakeLayer(ModelLayers.CUSHION);
        Map<Direction, List<QuadTemplate>> byDirection = new EnumMap<>(Direction.class);

        for (Direction direction : Direction.Plane.HORIZONTAL) {
            List<QuadTemplate> quads = new ArrayList<>();
            PoseStack poseStack = new PoseStack();
            poseStack.rotateDegrees(Axis.YP, 180.0F - direction.toYRot());
            poseStack.rotateDegrees(Axis.XP, 180.0F);
            poseStack.translate(0.0F, -0.25F, 0.0F);
            root.visit(poseStack, (pose, path, cubeIndex, cube) -> {
                for (ModelPart.Polygon polygon : cube.polygons) {
                    if (polygon.vertices().length != 4) {
                        continue;
                    }

                    Vector3f normal = pose.transformNormal(polygon.normal(), new Vector3f());
                    Direction face = Direction.getApproximateNearest(normal.x(), normal.y(), normal.z());
                    Vector3f[] positions = new Vector3f[4];
                    float[] u = new float[4];
                    float[] v = new float[4];

                    for (int i = 0; i < 4; i++) {
                        ModelPart.Vertex vertex = polygon.vertices()[i];
                        positions[i] = pose.pose().transformPosition(vertex.worldX(), vertex.worldY(), vertex.worldZ(), new Vector3f());
                        u[i] = vertex.u();
                        v[i] = vertex.v();
                    }

                    quads.add(new QuadTemplate(positions, u, v, face));
                }
            });
            byDirection.put(direction, quads);
        }

        return byDirection;
    }

    /** Entity shader diffuse: min(1, 0.4 + 0.6 * (max(0, L0·N) + max(0, L1·N))) per axis face. */
    private static float[] diffuseByFace(final Vector3fc light0, final Vector3fc light1) {
        float[] byFace = new float[6];
        for (Direction direction : Direction.values()) {
            Vector3f normal = new Vector3f(direction.getUnitVec3f());
            float accum = Math.max(0.0F, light0.dot(normal)) + Math.max(0.0F, light1.dot(normal));
            byFace[direction.get3DDataValue()] = Math.min(1.0F, 0.4F + 0.6F * accum);
        }

        return byFace;
    }
}
