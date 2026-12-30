package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.SignTextMesh;
import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.buffer.ImmediateUploads;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.geometry.EntityBatches;
import com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import com.NiceMan9018.AetherionCore.aetherion_core.material.AnimatedSprites;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;

/**
 * Phase 7.4b checks (first terrain mode of the terrain self-test).
 * <ul>
 *   <li>{@link FastQuadWriter} writes the same bytes as vanilla's {@code putBulkData}, for real item and
 *       block model quads and for made-up quads with baked colour, alpha, light and normals, into the
 *       two fast formats and one other, with random poses (scaled, so the normals are renormalised).</li>
 *   <li>Two armour stands in front of the camera (armour, a dyed helmet, stained glass and a sword in
 *       their hands, a visible name): with streamed uploads and fast quads off, then on, the frames
 *       match; the draws went through the ring (sorted translucent indices included) and none fell back.
 *       Below OpenGL 4.5 there is no ring: vanilla uploads all of them.</li>
 * </ul>
 */
final class UploadSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final BiConsumer<String, Boolean> check;
    private final boolean savedStreamed = AetherionConfig.streamedUploads;
    private final boolean savedFastQuads = AetherionConfig.fastQuadWriting;
    private final boolean savedBatches = AetherionConfig.batchEntities;
    private final boolean savedDecorations = AetherionConfig.decorationCulling;
    private final boolean savedMaps = AetherionConfig.mapAtlas;
    private final boolean savedSigns = AetherionConfig.signTextCache;
    private static final int SIGNS = 12;
    /** Blocks the signs stand in for, put back at the end. */
    private final java.util.Map<net.minecraft.core.BlockPos, net.minecraft.world.level.block.state.BlockState> signSpots = new java.util.LinkedHashMap<>();
    private volatile net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> signLevel;
    private final List<UUID> frames = new ArrayList<>();
    private static final int FRAMES = 12;
    private static final int MOBS = 12;
    private final List<UUID> stands = new ArrayList<>();
    /** Loose dropped items removed around the stands (reported with the comparison). */
    private volatile int clearedItems;
    private NativeImage before;
    private net.minecraft.client.CloudStatus savedClouds;

    UploadSelfTest(BiConsumer<String, Boolean> check) {
        this.check = check;
    }

    /**
     * The compared frames are rendered within one client tick, so animated textures (water) and
     * everything else that moves per tick are the same in both: a frame with the options off, then
     * the next frame with them on; when a tick passed in between, again.
     */
    private enum Capture { IDLE, ARMED, WAIT, DONE }

    private static boolean listening;
    @javax.annotation.Nullable
    private static volatile UploadSelfTest active;
    private static int tickSerial;
    private Capture capture = Capture.IDLE;
    private int beforeSerial;
    private NativeImage after;

    private static void onFrame(net.neoforged.neoforge.client.event.RenderFrameEvent.Post event) {
        UploadSelfTest test = active;
        if (test != null) {
            test.frame(Minecraft.getInstance());
        }
    }

    private void frame(Minecraft minecraft) {
        switch (capture) {
            case ARMED -> {
                if (before != null) {
                    before.close();
                }
                before = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                beforeSerial = tickSerial;
                AetherionConfig.streamedUploads = true;
                AetherionConfig.fastQuadWriting = true;
                AetherionConfig.batchEntities = true;
                AetherionConfig.decorationCulling = true;
                AetherionConfig.mapAtlas = true;
                AetherionConfig.signTextCache = true;
                capture = Capture.WAIT;
            }
            case WAIT -> {
                if (tickSerial == beforeSerial) {
                    after = Screenshot.takeScreenshot(minecraft.getMainRenderTarget());
                    capture = Capture.DONE;
                } else {
                    AetherionConfig.streamedUploads = false;
                    AetherionConfig.fastQuadWriting = false;
                    AetherionConfig.batchEntities = false;
                    AetherionConfig.decorationCulling = false;
                    AetherionConfig.mapAtlas = false;
                    AetherionConfig.signTextCache = false;
                    capture = Capture.ARMED;
                }
            }
            default -> {
            }
        }
    }

    /**
     * An animated texture nothing has used stays as it is on the GPU however long the atlas ticks; once something
     * asks for its coordinates, the next tick shows one of its other frames, whole.
     */
    private void unusedTexturesWait(Minecraft minecraft) {
        var atlas = minecraft.getModelManager().getAtlas(net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS);
        int idle = 0, used = 0, still = 0, resumed = 0, tried = 0;
        List<net.minecraft.client.renderer.texture.TextureAtlasSprite> waiting = new ArrayList<>();
        List<int[]> first = new ArrayList<>();
        for (var sprite : atlas.getTextures().values()) {
            var contents = sprite.contents();
            if (contents.getUniqueFrames().count() < 2) {
                continue;
            }
            if (AnimatedSprites.idle(contents)) {
                idle++;
                waiting.add(sprite);
            } else {
                used++;
            }
        }
        boolean water = !AnimatedSprites.idle(atlas.getSprite(net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_still")).contents());
        waiting = new ArrayList<>(waiting.subList(0, Math.min(8, waiting.size())));
        int[] pixels = atlasPixels(atlas);
        for (var sprite : waiting) {
            first.add(cut(pixels, atlas, sprite));
        }
        for (int i = 0; i < 7; i++) {
            atlas.cycleAnimationFrames();
        }
        pixels = atlasPixels(atlas);
        for (int i = 0; i < waiting.size(); i++) {
            still += java.util.Arrays.equals(first.get(i), cut(pixels, atlas, waiting.get(i))) ? 1 : 0;
            waiting.get(i).getU0();
        }
        boolean[] changed = new boolean[waiting.size()];
        for (int tick = 0; tick < 120; tick++) {
            atlas.cycleAnimationFrames();
            if (tick % 10 == 0) {
                pixels = atlasPixels(atlas);
                for (int i = 0; i < changed.length; i++) {
                    changed[i] |= !java.util.Arrays.equals(first.get(i), cut(pixels, atlas, waiting.get(i)));
                }
            }
        }
        for (boolean c : changed) {
            tried++;
            resumed += c ? 1 : 0;
        }
        check.accept(String.format(Locale.ROOT, "uploads: animated textures nothing uses stay off the GPU and start once used (%d waiting, %d in use, water %s; of %d tried %d stood still, then %d moved)",
                idle, used, water ? "in use" : "waiting", tried, still, resumed), water && tried > 0 && still == tried && resumed == tried);
    }

    private static int[] atlasPixels(net.minecraft.client.renderer.texture.TextureAtlas atlas) {
        var size = (com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.TextureAtlasAccessor) atlas;
        java.nio.IntBuffer buffer = MemoryUtil.memAllocInt(size.aetherion$width() * size.aetherion$height());
        try {
            atlas.bind();
            org.lwjgl.opengl.GL11C.glPixelStorei(org.lwjgl.opengl.GL11C.GL_PACK_ROW_LENGTH, 0);
            org.lwjgl.opengl.GL11C.glGetTexImage(org.lwjgl.opengl.GL11C.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11C.GL_RGBA,
                    org.lwjgl.opengl.GL11C.GL_UNSIGNED_BYTE, buffer);
            int[] out = new int[buffer.remaining()];
            buffer.get(out);
            return out;
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    private static int[] cut(int[] pixels, net.minecraft.client.renderer.texture.TextureAtlas atlas, net.minecraft.client.renderer.texture.TextureAtlasSprite sprite) {
        int width = ((com.NiceMan9018.AetherionCore.aetherion_core.mixin.accessor.TextureAtlasAccessor) atlas).aetherion$width();
        int w = sprite.contents().width(), h = sprite.contents().height();
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            System.arraycopy(pixels, (sprite.getY() + y) * width + sprite.getX(), out, y * w, w);
        }
        return out;
    }

    /** One client tick ({@code ticks} counts from 1); returns true when done. */
    boolean tick(Minecraft minecraft, int ticks, Vec3 cameraPos, float yaw) {
        tickSerial++;
        if (ticks == 1) {
            quadWriterMatchesVanilla(minecraft);
            unusedTexturesWait(minecraft);
            // Clouds drift between the two frames; nothing else in view moves.
            savedClouds = minecraft.options.cloudStatus().get();
            minecraft.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
            spawnStands(minecraft, cameraPos, yaw);
            AetherionConfig.streamedUploads = false;
            AetherionConfig.fastQuadWriting = false;
            AetherionConfig.batchEntities = false;
            AetherionConfig.decorationCulling = false;
            AetherionConfig.mapAtlas = false;
            AetherionConfig.signTextCache = false;
        } else if (ticks == 40) {
            ImmediateUploads.streamedDraws = 0;
            ImmediateUploads.fallbackDraws = 0;
            ImmediateUploads.ringIndexDraws = 0;
            EntityBatches.draws = EntityBatches.changes = 0;
            SignTextMesh.recorded = SignTextMesh.replayed = SignTextMesh.sidesLeftOut = 0;
            com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesLeftOut = com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesKept = 0;
            if (!listening) {
                listening = true;
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(UploadSelfTest::onFrame);
            }
            capture = Capture.ARMED;
            active = this;
        } else if (ticks > 40 && capture != Capture.DONE && ticks > 400) {
            active = null;
            check.accept("uploads: two frames captured within one client tick", false);
            finish(minecraft);
            return true;
        } else if (ticks >= 60 && capture == Capture.DONE) {
            active = null;
            int visible = 0;
            for (UUID id : stands) {
                visible += minecraft.level != null && clientEntity(minecraft, id) != null ? 1 : 0;
            }
            check.accept("uploads: both armour stands and the mobs reached the client (" + visible + ")", visible == 2 + MOBS);
            long differing = differingPixels(before, after);
            saveDiff(minecraft, before, after);
            long total = (long) after.getWidth() * after.getHeight();
            check.accept(String.format(Locale.ROOT, "uploads: streamed uploads, fast quads and mobs drawn together give the same frame (%d of %d pixels differ; %d loose items cleared first)",
                    differing, total, clearedItems), differing <= total / 10000);
            check.accept(String.format(Locale.ROOT, "uploads: mobs are drawn together (%d batches, %d changes of texture)", EntityBatches.draws,
                    EntityBatches.changes), EntityBatches.draws > 0 && EntityBatches.changes > EntityBatches.draws * 3 / 2);
            int framesThere = 0;
            for (UUID id : frames) {
                framesThere += clientEntity(minecraft, id) != null ? 1 : 0;
            }
            check.accept(String.format(Locale.ROOT, "uploads: faces of item frames and items that point away are left out (%d of %d frames there; %d faces left out, %d kept)",
                            framesThere, FRAMES, com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesLeftOut, com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesKept),
                    framesThere == FRAMES && com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesLeftOut > 0 && com.NiceMan9018.AetherionCore.aetherion_core.gpu.vertex.FastQuadWriter.facesKept > 0);
            check.accept(String.format(Locale.ROOT, "uploads: text on signs is prepared once, the far side left out (%d signs; %d sides recorded, %d drawn from it, %d left out)",
                    signSpots.size(), SignTextMesh.recorded, SignTextMesh.replayed, SignTextMesh.sidesLeftOut),
                    signSpots.size() >= SIGNS * 3 / 4 && SignTextMesh.recorded > 0 && SignTextMesh.replayed > SignTextMesh.recorded && SignTextMesh.sidesLeftOut > 0);
            check.accept(String.format(Locale.ROOT, "uploads: maps share a texture (%d in use)", com.NiceMan9018.AetherionCore.aetherion_core.gpu.texture.MapAtlas.pages()), com.NiceMan9018.AetherionCore.aetherion_core.gpu.texture.MapAtlas.pages() == 1);
            if (org.lwjgl.opengl.GL.getCapabilities().OpenGL45 && com.NiceMan9018.AetherionCore.aetherion_core.core.MappedMemory.works()) {
                check.accept(String.format(Locale.ROOT, "uploads: immediate draws read the stream ring (%d streamed, %d with sorted indices, %d fell back; %s)",
                                ImmediateUploads.streamedDraws, ImmediateUploads.ringIndexDraws, ImmediateUploads.fallbackDraws, ImmediateUploads.describe()),
                        ImmediateUploads.streamedDraws > 0 && ImmediateUploads.ringIndexDraws > 0 && ImmediateUploads.fallbackDraws == 0);
            } else {
                check.accept(String.format(Locale.ROOT, "uploads: below OpenGL 4.5 vanilla uploads the immediate draws (%d streamed; %s)",
                        ImmediateUploads.streamedDraws, ImmediateUploads.describe()),
                        ImmediateUploads.streamedDraws == 0 && ImmediateUploads.describe().equals("off"));
            }
            Screenshot.grab(minecraft.gameDirectory, "aetherion_uploads.png", minecraft.getMainRenderTarget(), message -> {
            });
            before.close();
            after.close();
            finish(minecraft);
            return true;
        }
        return false;
    }

    /** Restores the options and removes the stands (also when the test is cut short). */
    void finish(Minecraft minecraft) {
        active = null;
        AetherionConfig.streamedUploads = savedStreamed;
        AetherionConfig.fastQuadWriting = savedFastQuads;
        AetherionConfig.batchEntities = savedBatches;
        AetherionConfig.decorationCulling = savedDecorations;
        AetherionConfig.mapAtlas = savedMaps;
        AetherionConfig.signTextCache = savedSigns;
        if (savedClouds != null) {
            minecraft.options.cloudStatus().set(savedClouds);
            savedClouds = null;
        }
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server != null && !signSpots.isEmpty()) {
            var spots = new java.util.LinkedHashMap<>(signSpots);
            signSpots.clear();
            server.execute(() -> {
                ServerLevel level = server.getLevel(signLevel);
                if (level != null) {
                    spots.forEach((pos, state) -> level.setBlock(pos, state, 2 | 16));
                }
            });
        }
        if (server != null && !stands.isEmpty()) {
            List<UUID> ids = new ArrayList<>(stands);
            ids.addAll(frames);
            frames.clear();
            server.execute(() -> server.getAllLevels().forEach(level -> {
                for (UUID id : ids) {
                    Entity entity = level.getEntity(id);
                    if (entity != null) {
                        entity.discard();
                    }
                }
            }));
            stands.clear();
        }
    }

    /** Frames in the air with maps, items, blocks and nothing, turned to every side: some are seen from behind. */
    private void spawnFrames(ServerLevel level, Vec3 cameraPos, Vec3 forward, Vec3 right) {
        for (int i = 0; i < FRAMES; i++) {
            Vec3 at = cameraPos.add(forward.scale(4.5)).add(right.scale(i % 6 - 2.5)).add(0.0, 1.0 + i / 6, 0.0);
            var frame = new net.minecraft.world.entity.decoration.ItemFrame(level, net.minecraft.core.BlockPos.containing(at),
                    net.minecraft.core.Direction.from2DDataValue(i));
            ItemStack stack = switch (i % 3) {
                case 0 -> new ItemStack(i % 2 == 0 ? Items.DIAMOND_SWORD : Items.OAK_STAIRS);
                case 1 -> new ItemStack(Items.FILLED_MAP);
                default -> i % 2 == 0 ? ItemStack.EMPTY : new ItemStack(Items.RED_STAINED_GLASS);
            };
            if (stack.is(Items.FILLED_MAP)) {
                // The same ids every time: they are saved with the world.
                var id = new net.minecraft.world.level.saveddata.maps.MapId(9100 + i);
                var map = net.minecraft.world.level.saveddata.maps.MapItemSavedData.createFresh(at.x, at.z, (byte) 0, true, false, level.dimension());
                for (int x = 0; x < 128; x++) {
                    for (int z = 0; z < 128; z++) {
                        map.setColor(x, z, (byte) (4 + (x / 8 + z / 8 * 16 + i) % 200));
                    }
                }
                level.setMapData(id, map);
                stack.set(net.minecraft.core.component.DataComponents.MAP_ID, id);
            }
            frame.setItem(stack, false);
            // "Fixed": needs no wall behind it.
            var tag = new net.minecraft.nbt.CompoundTag();
            frame.addAdditionalSaveData(tag);
            tag.putBoolean("Fixed", true);
            frame.readAdditionalSaveData(tag);
            level.addFreshEntity(frame);
            frames.add(frame.getUUID());
        }
    }

    /** Signs in the air, standing and hanging, turned to every side: plain, coloured, glowing, underlined and empty text on both sides. */
    private void placeSigns(ServerLevel level, Vec3 cameraPos, Vec3 forward, Vec3 right, float yaw) {
        signLevel = level.dimension();
        for (int i = 0; i < SIGNS; i++) {
            var pos = net.minecraft.core.BlockPos.containing(cameraPos.add(forward.scale(6.5)).add(right.scale((i % 6 - 2.5) * 1.4)).add(0.0, i < 6 ? 3.0 : 0.0, 0.0));
            var old = level.getBlockState(pos);
            if (!old.isAir() || signSpots.containsKey(pos)) {
                continue;
            }
            var block = i % 3 == 2 ? net.minecraft.world.level.block.Blocks.CHERRY_HANGING_SIGN : net.minecraft.world.level.block.Blocks.OAK_SIGN;
            int turned = net.minecraft.world.level.block.state.properties.RotationSegment.convertToSegment(yaw + 180.0F) + new int[] {0, 8, 2, 14, 4, 6}[i % 6];
            signSpots.put(pos, old);
            level.setBlock(pos, block.defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.ROTATION_16, turned & 15), 2 | 16);
            if (level.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.SignBlockEntity sign) {
                for (boolean front : new boolean[] {true, false}) {
                    var text = new net.minecraft.world.level.block.entity.SignText()
                            .setMessage(0, Component.literal(front ? "Front " + i : "Back " + i))
                            .setMessage(1, Component.literal("bold").withStyle(net.minecraft.ChatFormatting.BOLD, net.minecraft.ChatFormatting.UNDERLINE))
                            .setMessage(2, Component.literal("slant").withStyle(net.minecraft.ChatFormatting.ITALIC, net.minecraft.ChatFormatting.RED))
                            .setColor(net.minecraft.world.item.DyeColor.byId(i))
                            .setHasGlowingText(i % 2 == 1);
                    sign.setText(text, front);
                }
                level.sendBlockUpdated(pos, sign.getBlockState(), sign.getBlockState(), 2);
            }
        }
    }

    private void spawnStands(Minecraft minecraft, Vec3 cameraPos, float yaw) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        if (server == null || minecraft.level == null) {
            check.accept("uploads: an integrated server to place the armour stands", false);
            return;
        }
        double radians = Math.toRadians(yaw);
        Vec3 forward = new Vec3(-Math.sin(radians), 0.0, Math.cos(radians));
        Vec3 right = new Vec3(-forward.z, 0.0, forward.x);
        var dimension = minecraft.level.dimension();
        server.submit(() -> {
            ServerLevel level = server.getLevel(dimension);
            if (level == null) {
                return;
            }
            // Loose dropped items spin and bob, so two pictures of them never match: clear them around the stands.
            Vec3 centre = cameraPos.add(forward.scale(3.5));
            List<net.minecraft.world.entity.item.ItemEntity> loose = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(centre, centre).inflate(8.0));
            loose.forEach(Entity::discard);
            clearedItems = loose.size();
            spawnFrames(level, cameraPos, forward, right);
            placeSigns(level, cameraPos, forward, right, yaw);
            for (int i = 0; i < 2; i++) {
                Vec3 at = cameraPos.add(forward.scale(3.5)).add(right.scale(i == 0 ? -0.8 : 0.8));
                int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(at.x), Mth.floor(at.z));
                ArmorStand stand = EntityType.ARMOR_STAND.create(level);
                if (stand == null) {
                    continue;
                }
                stand.moveTo(at.x, ground, at.z, yaw + 180.0F, 0.0F);
                stand.setNoGravity(true);
                stand.setInvulnerable(true);
                stand.setShowArms(true);
                ItemStack helmet = new ItemStack(Items.LEATHER_HELMET);
                helmet.set(net.minecraft.core.component.DataComponents.DYED_COLOR,
                        new net.minecraft.world.item.component.DyedItemColor(i == 0 ? 0x3366CC : 0xCC6633, true));
                stand.setItemSlot(EquipmentSlot.HEAD, helmet);
                stand.setItemSlot(EquipmentSlot.CHEST, new ItemStack(i == 0 ? Items.IRON_CHESTPLATE : Items.GOLDEN_CHESTPLATE));
                stand.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(i == 0 ? Items.RED_STAINED_GLASS : Items.LIGHT_BLUE_STAINED_GLASS));
                stand.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.DIAMOND_SWORD));
                stand.setCustomName(Component.literal("Upload test " + (i + 1)));
                stand.setCustomNameVisible(true);
                level.addFreshEntity(stand);
                stands.add(stand.getUUID());
            }
            // Mobs that wear one texture on the very same surface as another (villagers), alternating, so that a wrong
            // order shows; and ones that blend (slimes) in front of others. All of them stand still between ticks.
            var professions = new net.minecraft.world.entity.npc.VillagerProfession[] {net.minecraft.world.entity.npc.VillagerProfession.FARMER,
                    net.minecraft.world.entity.npc.VillagerProfession.LIBRARIAN, net.minecraft.world.entity.npc.VillagerProfession.BUTCHER};
            var types = new net.minecraft.world.entity.npc.VillagerType[] {net.minecraft.world.entity.npc.VillagerType.DESERT,
                    net.minecraft.world.entity.npc.VillagerType.SNOW, net.minecraft.world.entity.npc.VillagerType.PLAINS, net.minecraft.world.entity.npc.VillagerType.JUNGLE};
            for (int i = 0; i < MOBS; i++) {
                net.minecraft.world.entity.Mob mob;
                if (i % 4 == 3) {
                    var slime = EntityType.SLIME.create(level);
                    slime.setSize(2, true);
                    mob = slime;
                } else if (i % 4 == 1) {
                    var sheep = EntityType.SHEEP.create(level);
                    sheep.setColor(net.minecraft.world.item.DyeColor.byId(i));
                    mob = sheep;
                } else {
                    var villager = EntityType.VILLAGER.create(level);
                    villager.setVillagerData(new net.minecraft.world.entity.npc.VillagerData(types[i / 2 % 4], professions[i / 2 % 3], 1 + i / 2 % 5));
                    mob = villager;
                }
                Vec3 at = cameraPos.add(forward.scale(5.0 + i / 4 * 1.5))
                        // Slimes side by side: seen through each other, they are sorted together, which vanilla does not do.
                        .add(right.scale((i % 4 - 1.5) * 1.6 + (i % 4 == 3 ? i / 4 * 3.9 : 0.0)));
                int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(at.x), Mth.floor(at.z));
                mob.setNoAi(true);
                mob.setNoGravity(true);
                mob.setInvulnerable(true);
                mob.setSilent(true);
                mob.setPersistenceRequired();
                mob.moveTo(at.x, ground, at.z, yaw + 180.0F, 0.0F);
                mob.setYHeadRot(yaw + 180.0F);
                mob.setYBodyRot(yaw + 180.0F);
                level.addFreshEntity(mob);
                stands.add(mob.getUUID());
            }
        }).join();
    }

    // ------------------------------------------------------------------ quad writer

    private void quadWriterMatchesVanilla(Minecraft minecraft) {
        Random random = new Random(7407L);
        List<BakedQuad> quads = new ArrayList<>();
        for (ItemStack stack : new ItemStack[] {new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.GRASS_BLOCK),
                new ItemStack(Items.RED_STAINED_GLASS), new ItemStack(Items.SHIELD)}) {
            var model = minecraft.getItemRenderer().getModel(stack, null, null, 0);
            net.minecraft.util.RandomSource source = net.minecraft.util.RandomSource.create(42L);
            for (Direction side : Direction.values()) {
                quads.addAll(model.getQuads(null, side, source));
            }
            quads.addAll(model.getQuads(null, null, source));
        }
        int realQuads = quads.size();
        TextureAtlasSprite sprite = minecraft.getModelManager().getMissingModel().getParticleIcon();
        for (int i = 0; i < 24; i++) {
            quads.add(madeUpQuad(random, sprite));
        }
        VertexFormat[] formats = {DefaultVertexFormat.NEW_ENTITY, DefaultVertexFormat.BLOCK, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP};
        int compared = 0;
        int mismatches = 0;
        String firstMismatch = null;
        for (VertexFormat format : formats) {
            for (int q = 0; q < quads.size(); q++) {
                BakedQuad quad = quads.get(q);
                PoseStack.Pose pose = randomPose(random);
                float[] brightness = random.nextBoolean() ? null : new float[] {random.nextFloat(), random.nextFloat(), 1.0F, 0.5F};
                int[] lightmap = random.nextBoolean() ? null : new int[] {random.nextInt(), 0xF000F0, random.nextInt(), 0x00A00050};
                int light = random.nextInt() & 0x00F000F0;
                float red = random.nextFloat(), green = random.nextFloat(), blue = random.nextFloat();
                float alpha = random.nextBoolean() ? 1.0F : random.nextFloat();
                int overlay = random.nextInt() & 0x000F000F;
                boolean readAlpha = random.nextBoolean();
                byte[] vanilla = build(format, builder -> builder.putBulkData(pose, quad,
                        brightness == null ? new float[] {1.0F, 1.0F, 1.0F, 1.0F} : brightness, red, green, blue, alpha,
                        lightmap == null ? new int[] {light, light, light, light} : lightmap, overlay, readAlpha));
                boolean[] taken = new boolean[1];
                byte[] fast = build(format, builder -> taken[0] = FastQuadWriter.put(builder, pose, quad, brightness, red, green,
                        blue, alpha, lightmap, light, overlay, readAlpha));
                compared++;
                if (!taken[0] || !java.util.Arrays.equals(vanilla, fast)) {
                    mismatches++;
                    if (firstMismatch == null) {
                        firstMismatch = format + " quad " + q + (taken[0] ? " bytes differ" : " not taken");
                    }
                }
            }
        }
        check.accept(String.format(Locale.ROOT, "uploads: fast quad writer matches vanilla's putBulkData byte for byte (%d quads: %d from models, %d made up; 3 formats; %d mismatches%s)",
                compared, realQuads * 3, (quads.size() - realQuads) * 3, mismatches, firstMismatch == null ? "" : ", first: " + firstMismatch),
                mismatches == 0 && realQuads > 0);
    }

    private static byte[] build(VertexFormat format, java.util.function.Consumer<BufferBuilder> write) {
        try (ByteBufferBuilder memory = new ByteBufferBuilder(4096)) {
            BufferBuilder builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, format);
            write.accept(builder);
            try (MeshData mesh = builder.build()) {
                if (mesh == null) {
                    return new byte[0];
                }
                ByteBuffer vertices = mesh.vertexBuffer();
                byte[] bytes = new byte[vertices.remaining()];
                MemoryUtil.memByteBuffer(MemoryUtil.memAddress(vertices), bytes.length).get(bytes);
                return bytes;
            }
        }
    }

    /** Positions and UVs anywhere, colours with alpha, baked light, and baked normals on vertices 1 and 3 only. */
    private static BakedQuad madeUpQuad(Random random, TextureAtlasSprite sprite) {
        int[] data = new int[32];
        for (int v = 0; v < 4; v++) {
            int at = v * 8;
            data[at] = Float.floatToRawIntBits(random.nextFloat() * 2.0F - 0.5F);
            data[at + 1] = Float.floatToRawIntBits(random.nextFloat() * 2.0F - 0.5F);
            data[at + 2] = Float.floatToRawIntBits(random.nextFloat() * 2.0F - 0.5F);
            data[at + 3] = random.nextInt();
            data[at + 4] = Float.floatToRawIntBits(random.nextFloat());
            data[at + 5] = Float.floatToRawIntBits(random.nextFloat());
            data[at + 6] = random.nextBoolean() ? 0 : random.nextInt() & 0x00F000F0;
            data[at + 7] = v % 2 == 1 ? (random.nextInt() & 0x00FFFFFF) | 0x01 : 0;
        }
        Direction direction = Direction.values()[random.nextInt(6)];
        return new BakedQuad(data, random.nextInt(3) - 1, direction, sprite, random.nextBoolean());
    }

    private static PoseStack.Pose randomPose(Random random) {
        PoseStack stack = new PoseStack();
        stack.translate(random.nextFloat() * 10.0F - 5.0F, random.nextFloat() * 10.0F - 5.0F, random.nextFloat() * 10.0F - 5.0F);
        stack.mulPose(new org.joml.Quaternionf().rotationXYZ(random.nextFloat() * 6.3F, random.nextFloat() * 6.3F, random.nextFloat() * 6.3F));
        if (random.nextBoolean()) {
            stack.scale(0.5F + random.nextFloat(), 0.5F + random.nextFloat(), 0.5F + random.nextFloat());
        }
        return stack.last();
    }

    // ------------------------------------------------------------------ helpers

    private static long differingPixels(NativeImage a, NativeImage b) {
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) {
            return (long) b.getWidth() * b.getHeight();
        }
        long differing = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getPixelRGBA(x, y);
                int q = b.getPixelRGBA(x, y);
                for (int shift = 0; shift < 24; shift += 8) {
                    if (Math.abs((p >> shift & 255) - (q >> shift & 255)) > 3) {
                        differing++;
                        break;
                    }
                }
            }
        }
        return differing;
    }

    /** {@code screenshots/aetherion_uploads_{off,on,diff}.png}: differing pixels white in the diff. */
    private static void saveDiff(Minecraft minecraft, NativeImage off, NativeImage on) {
        java.nio.file.Path dir = minecraft.gameDirectory.toPath().resolve("screenshots");
        try (NativeImage diff = new NativeImage(on.getWidth(), on.getHeight(), false)) {
            for (int y = 0; y < on.getHeight(); y++) {
                for (int x = 0; x < on.getWidth(); x++) {
                    int p = off.getPixelRGBA(x, y);
                    int q = on.getPixelRGBA(x, y);
                    int d = 0;
                    for (int shift = 0; shift < 24; shift += 8) {
                        d = Math.max(d, Math.abs((p >> shift & 255) - (q >> shift & 255)));
                    }
                    int g = d > 3 ? 255 : (q & 255) / 4;
                    diff.setPixelRGBA(x, y, 0xFF000000 | g << 16 | g << 8 | g);
                }
            }
            off.writeToFile(dir.resolve("aetherion_uploads_off.png"));
            on.writeToFile(dir.resolve("aetherion_uploads_on.png"));
            diff.writeToFile(dir.resolve("aetherion_uploads_diff.png"));
        } catch (java.io.IOException e) {
            LOGGER.warn("[Aetherion self-test] could not save the upload comparison: {}", e.toString());
        }
    }

    @javax.annotation.Nullable
    private static Entity clientEntity(Minecraft minecraft, UUID id) {
        for (Entity entity : minecraft.level.entitiesForRendering()) {
            if (id.equals(entity.getUUID())) {
                return entity;
            }
        }
        return null;
    }
}
