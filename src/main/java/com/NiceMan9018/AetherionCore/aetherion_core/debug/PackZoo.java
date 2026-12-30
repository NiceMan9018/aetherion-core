package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.VariantHolder;
import net.minecraft.world.entity.animal.CatVariant;
import net.minecraft.world.entity.animal.FrogVariant;
import net.minecraft.world.entity.animal.Panda;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.animal.WolfVariant;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerDataHolder;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.slf4j.Logger;

/**
 * Everything the game can show, page by page, under several packs ({@code -PpackZoo=<pack>,<pack>,...}, {@code off} for
 * none): each look of each block, and the mobs with their colours, young and trades ({@code -PpackZooSet=blocks|mobs|all}, or {@code kinds} for one
 * look of each block and the mobs).
 * Pictures are {@code screenshots/zoo-<page>-<time>-<number of the pack>.png}; {@code zoo-cells.csv} next to them says
 * where in the pictures each thing is. It exists only in the client's copy of the world: nothing of it is ever saved.
 */
final class PackZoo {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int WIDTH = 40;
    private static final int DEPTH = 32;
    private static final double AWAY = 36.0;
    private static final int FOV = 30;
    private static final int[] TIMES = {3500, 18000};
    /** Properties that change nothing one can see in blocks which are not drawn from a model. */
    private static final Set<String> UNSEEN = Set.of("waterlogged", "powered", "occupied", "enabled", "triggered", "has_book");
    private static final Set<EntityType<?>> LEFT_OUT = Set.of(EntityType.LIGHTNING_BOLT, EntityType.AREA_EFFECT_CLOUD, EntityType.MARKER,
            EntityType.INTERACTION, EntityType.BLOCK_DISPLAY, EntityType.ITEM_DISPLAY, EntityType.TEXT_DISPLAY, EntityType.PLAYER,
            EntityType.FISHING_BOBBER, EntityType.LEASH_KNOT, EntityType.PAINTING, EntityType.ITEM_FRAME, EntityType.GLOW_ITEM_FRAME,
            EntityType.EXPERIENCE_ORB, EntityType.ITEM, EntityType.FALLING_BLOCK, EntityType.OMINOUS_ITEM_SPAWNER);

    private record Animal(String name, Entity entity) {
    }

    /** Blocks or mobs, {@code pitch} blocks apart. */
    private record Page(String name, int pitch, List<BlockState> blocks, List<Animal> animals) {
    }

    private enum Step { CHOOSE, LOAD, BUILD, SHOW }

    private final List<String> packs;
    private final List<Page> pages = new ArrayList<>();
    private final BlockPos middle;
    private final Vec3 start;
    private final float startYaw;
    private final Vec3 eye;
    private final Map<BlockPos, BlockState> before = new HashMap<>();
    private final List<BlockPos> shown = new ArrayList<>();
    private final List<Integer> alive = new ArrayList<>();
    private final StringBuilder cells = new StringBuilder("page,index,name,corners\n");
    private final List<Runnable> settings = new ArrayList<>();
    private Step step = Step.CHOOSE;
    private int pack;
    private int page;
    private int time;
    private int ticks;
    private int idle;

    PackZoo(String packs, String set, Minecraft minecraft) {
        this.packs = List.of(packs.split(","));
        start = minecraft.player.position();
        startYaw = minecraft.player.getYRot();
        middle = BlockPos.containing(start.x, Math.min(start.y + 70, 260), start.z);
        // From the south, 45 degrees down: tops and the sides towards the sun are seen alike.
        eye = middle.getBottomCenter().add(0.0, AWAY, AWAY + 4.0);
        keep(minecraft.options.renderDistance(), 12);
        keep(minecraft.options.fov(), FOV);
        keep(minecraft.options.fovEffectScale(), 0.0);
        keep(minecraft.options.entityDistanceScaling(), 5.0);
        keep(minecraft.options.bobView(), false);
        minecraft.options.hideGui = true;
        minecraft.options.pauseOnLostFocus = false;
        MinecraftServer server = minecraft.getSingleplayerServer();
        UUID id = minecraft.player.getUUID();
        server.execute(() -> {
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
            server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, server);
            server.tickRateManager().setFrozen(true);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.teleportTo(server.overworld(), eye.x, eye.y, eye.z, 180.0F, 45.0F);
        });
        pages.add(new Page("empty", 2, List.of(), List.of()));
        if (!set.equals("mobs")) {
            addBlocks(minecraft, set.equals("kinds"));
        }
        if (!set.equals("blocks")) {
            addMobs(minecraft);
        }
        LOGGER.info("[Aetherion zoo] {} pages, {} packs", pages.size(), this.packs.size());
        PackCompare.pin(eye.subtract(0.0, minecraft.player.getEyeHeight(), 0.0), 180.0F, 45.0F);
    }

    private <T> void keep(OptionInstance<T> option, T value) {
        T old = option.get();
        settings.add(() -> option.set(old));
        option.set(value);
    }

    private void addBlocks(Minecraft minecraft, boolean one) {
        List<BlockState> dark = new ArrayList<>();
        List<BlockState> bright = new ArrayList<>();
        int states = 0;
        Set<Object> looks = new HashSet<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            looks.clear();
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                states++;
                boolean liquid = block instanceof LiquidBlock;
                if (state.isAir() || !one && state.getOptionalValue(BlockStateProperties.WATERLOGGED).orElse(false) || state.getRenderShape() == RenderShape.INVISIBLE && !liquid && !state.hasBlockEntity()
                        || !one && !looks.add(look(minecraft, state, liquid))) {
                    continue;
                }
                // Of each kind only what it is by itself, and its brightest state.
                if (one && state != block.defaultBlockState() && state != block.getStateDefinition().getPossibleStates().stream()
                        .max(Comparator.comparingInt(BlockState::getLightEmission)).filter(lit -> lit.getLightEmission() > block.defaultBlockState().getLightEmission()).orElse(null)) {
                    continue;
                }
                (state.getLightEmission() > 0 ? bright : dark).add(state);
            }
        }
        LOGGER.info("[Aetherion zoo] {} block states, {} different looks, {} of them give light", states, dark.size() + bright.size(), bright.size());
        int count = WIDTH / 2 * (DEPTH / 2);
        split("blocks", dark, count, (name, part) -> pages.add(new Page(name, 2, part, List.of())));
        // Light reaches the neighbours, so these stand further apart.
        split("lights", bright, WIDTH / 4 * (DEPTH / 4), (name, part) -> pages.add(new Page(name, 4, part, List.of())));
    }

    private static <T> void split(String name, List<T> all, int count, java.util.function.BiConsumer<String, List<T>> to) {
        for (int i = 0; i < all.size(); i += count) {
            to.accept(name + String.format(Locale.ROOT, "%02d", i / count), List.copyOf(all.subList(i, Math.min(i + count, all.size()))));
        }
    }

    /** Equal for states of one block that are drawn alike. Water in a block is left out: water has cells of its own. */
    private static Object look(Minecraft minecraft, BlockState state, boolean liquid) {
        if (liquid) {
            return state;
        }
        List<Object> look = new ArrayList<>();
        look.add(state.getLightEmission());
        if (state.getRenderShape() == RenderShape.MODEL) {
            BakedModel model = minecraft.getBlockRenderer().getBlockModel(state);
            for (int side = 0; side <= 6; side++) {
                Direction direction = side == 6 ? null : Direction.from3DDataValue(side);
                for (BakedQuad quad : model.getQuads(state, direction, RandomSource.create(42L), ModelData.EMPTY, null)) {
                    look.add(Arrays.hashCode(quad.getVertices()));
                    look.add(quad.getTintIndex());
                }
                look.add(side);
            }
            if (!state.hasBlockEntity()) {
                return look;
            }
        }
        for (Map.Entry<Property<?>, Comparable<?>> value : state.getValues().entrySet()) {
            if (!UNSEEN.contains(value.getKey().getName())) {
                look.add(value.getValue());
            }
        }
        return look;
    }

    private void addMobs(Minecraft minecraft) {
        ClientLevel level = minecraft.level;
        List<Animal> all = new ArrayList<>();
        for (EntityType<?> type : BuiltInRegistries.ENTITY_TYPE) {
            if (LEFT_OUT.contains(type)) {
                continue;
            }
            String name = BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath();
            Entity first = add(all, name, type, level, entity -> { });
            if (first == null) {
                continue;
            }
            if (first instanceof AgeableMob || first instanceof net.minecraft.world.entity.monster.Zombie || first instanceof net.minecraft.world.entity.monster.piglin.Piglin) {
                add(all, name + "/baby", type, level, entity -> ((Mob) entity).setBaby(true));
            }
            if (first instanceof LivingEntity && !(first instanceof net.minecraft.world.entity.decoration.ArmorStand)) {
                add(all, name + "/hurt", type, level, entity -> ((LivingEntity) entity).hurtTime = 5);
            }
            if (first instanceof Slime) {
                for (int size : new int[] {1, 2, 4}) {
                    add(all, name + "/size" + size, type, level, entity -> ((Slime) entity).setSize(size, true));
                }
            }
            if (first instanceof Sheep) {
                for (DyeColor color : DyeColor.values()) {
                    add(all, name + "/" + color.getName(), type, level, entity -> ((Sheep) entity).setColor(color));
                }
                add(all, name + "/sheared", type, level, entity -> ((Sheep) entity).setSheared(true));
            }
            if (first instanceof Panda) {
                for (Panda.Gene gene : Panda.Gene.values()) {
                    add(all, name + "/" + gene.getSerializedName(), type, level, entity -> {
                        ((Panda) entity).setMainGene(gene);
                        ((Panda) entity).setHiddenGene(gene);
                    });
                }
            }
            if (first instanceof VillagerDataHolder) {
                for (VillagerProfession trade : BuiltInRegistries.VILLAGER_PROFESSION) {
                    add(all, name + "/" + trade.name(), type, level, entity -> ((VillagerDataHolder) entity).setVillagerData(new VillagerData(VillagerType.PLAINS, trade, 3)));
                }
                for (VillagerType home : BuiltInRegistries.VILLAGER_TYPE) {
                    add(all, name + "/" + home, type, level, entity -> ((VillagerDataHolder) entity).setVillagerData(new VillagerData(home, VillagerProfession.NONE, 1)));
                }
            }
            if (type == EntityType.CREEPER) {
                add(all, name + "/charged", type, level, entity -> load(entity, "powered"));
            }
            if (first instanceof VariantHolder<?> holder) {
                for (Object variant : variants(level, holder.getVariant())) {
                    add(all, name + "/" + variantName(variant), type, level, entity -> setVariant(entity, variant));
                }
            }
            if (first instanceof Shulker) {
                for (DyeColor color : DyeColor.values()) {
                    add(all, name + "/" + color.getName(), type, level, entity -> ((Shulker) entity).setVariant(Optional.of(color)));
                }
            }
        }
        all.sort(Comparator.comparingInt(animal -> pitch(animal.entity)));
        for (int pitch : new int[] {2, 4, 8, 16}) {
            List<Animal> same = all.stream().filter(animal -> pitch(animal.entity) == pitch).toList();
            split("mobs" + pitch + "x", same, WIDTH / pitch * (DEPTH / pitch), (name, part) -> pages.add(new Page(name, pitch, List.of(), part)));
        }
        LOGGER.info("[Aetherion zoo] {} mobs and other things", all.size());
    }

    private static int pitch(Entity entity) {
        float size = Math.max(entity.getBbWidth(), entity.getBbHeight() * 0.7F);
        return size <= 0.8F ? 2 : size <= 2.4F ? 4 : size <= 5.0F ? 8 : 16;
    }

    private static Entity add(List<Animal> all, String name, EntityType<?> type, ClientLevel level, Consumer<Entity> with) {
        try {
            Entity entity = type.create(level);
            if (entity == null) {
                return null;
            }
            entity.setUUID(new UUID(7L, name.hashCode())); // some looks are drawn by lot from it
            with.accept(entity);
            entity.setNoGravity(true);
            all.add(new Animal(name, entity));
            return entity;
        } catch (RuntimeException e) {
            LOGGER.warn("[Aetherion zoo] {} cannot be shown: {}", name, e.toString());
            return null;
        }
    }

    private static void load(Entity entity, String flag) {
        CompoundTag tag = entity.saveWithoutId(new CompoundTag());
        tag.putBoolean(flag, true);
        entity.load(tag);
    }

    private static List<?> variants(ClientLevel level, Object one) {
        if (one instanceof Enum<?> value) {
            return List.of(value.getDeclaringClass().getEnumConstants());
        }
        if (one instanceof Holder<?> holder) {
            Object value = holder.value();
            ResourceKey<? extends Registry<?>> key = value instanceof CatVariant ? Registries.CAT_VARIANT : value instanceof FrogVariant ? Registries.FROG_VARIANT
                    : value instanceof WolfVariant ? Registries.WOLF_VARIANT : null;
            if (key != null) {
                return level.registryAccess().registry(key).map(registry -> registry.holders().toList()).orElse(List.of());
            }
        }
        return List.of();
    }

    private static String variantName(Object variant) {
        return variant instanceof Holder<?> holder ? holder.unwrapKey().map(key -> key.location().getPath()).orElse("?") : variant.toString().toLowerCase(Locale.ROOT);
    }

    @SuppressWarnings("unchecked")
    private static void setVariant(Entity entity, Object variant) {
        ((VariantHolder<Object>) entity).setVariant(variant);
    }

    /** Advances by one client tick; returns true when finished. */
    boolean tick(Minecraft minecraft) {
        try {
            return advance(minecraft);
        } catch (RuntimeException e) {
            tidyUp(minecraft);
            throw e;
        }
    }

    private boolean advance(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            return true;
        }
        if (minecraft.screen != null) {
            minecraft.setScreen(null);
        }
        ticks++;
        String name = packs.get(pack);
        boolean none = name.equals("off");
        minecraft.level.setDayTime(TIMES[time]);
        PackCompare.heldTime = TIMES[time];
        minecraft.level.setRainLevel(0.0F);
        TerrainRenderer terrain = TerrainRenderer.primary();
        boolean quiet = terrain != null && terrain.isIdle() && terrain.pendingBuilds() == 0;
        switch (step) {
            case CHOOSE -> {
                if (none) {
                    ShaderPackManager.disable();
                } else {
                    ShaderPackManager.select(name, message -> LOGGER.info("[Aetherion zoo] {}", message));
                }
                next(Step.LOAD);
            }
            case LOAD -> {
                boolean running = none || name.equals(ShaderPackManager.currentName()) && (PackPipelines.isActive() || NativePacks.describe() != null);
                idle = running && quiet && terrain.stats.builtTotal > 0 ? idle + 1 : 0;
                if (ticks > 60 && idle >= 30) {
                    LOGGER.info("[Aetherion zoo] LOADED {}", name);
                    page = 0;
                    next(Step.BUILD);
                } else if (ticks > 1200) {
                    LOGGER.error("[Aetherion zoo] FAIL {} did not start", name);
                    return nextPack(minecraft);
                }
            }
            case BUILD -> {
                if (ticks == 1) {
                    build(minecraft, pages.get(page));
                }
                idle = quiet ? idle + 1 : 0;
                if (ticks > 15 && idle >= 8 || ticks > 300) {
                    next(Step.SHOW);
                }
            }
            case SHOW -> {
                // What a pack gathers over time has settled by then.
                if (ticks < 25) {
                    return false;
                }
                Screenshot.grab(minecraft.gameDirectory, "zoo-" + pages.get(page).name + "-" + TIMES[time] + "-" + pack + ".png",
                        minecraft.getMainRenderTarget(), message -> { });
                if (++time < TIMES.length) {
                    next(Step.SHOW);
                } else {
                    time = 0;
                    if (++page < pages.size()) {
                        next(Step.BUILD);
                    } else {
                        return nextPack(minecraft);
                    }
                }
            }
        }
        return false;
    }

    private void set(ClientLevel level, BlockPos pos, BlockState state) {
        BlockState old = level.getBlockState(pos);
        before.putIfAbsent(pos, old);
        if (old != state) {
            // Known shape: nothing around it changes, so torches and doors may stand on their own.
            level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    private void build(Minecraft minecraft, Page page) {
        ClientLevel level = minecraft.level;
        for (BlockPos pos : BlockPos.betweenClosed(middle.offset(-WIDTH / 2 - 2, -1, -DEPTH / 2 - 2), middle.offset(WIDTH / 2 + 1, -1, DEPTH / 2 + 1))) {
            set(level, pos.immutable(), Blocks.SMOOTH_STONE.defaultBlockState());
        }
        shown.forEach(pos -> set(level, pos, Blocks.AIR.defaultBlockState()));
        shown.clear();
        alive.forEach(id -> level.removeEntity(id, Entity.RemovalReason.DISCARDED));
        alive.clear();
        int columns = WIDTH / page.pitch;
        for (int i = 0; i < page.blocks.size(); i++) {
            BlockState state = page.blocks.get(i);
            BlockPos pos = cell(page, columns, i);
            set(level, pos, state);
            shown.add(pos);
            AABB box = new AABB(pos);
            try {
                var shape = state.getShape(level, pos);
                box = shape.isEmpty() ? box : shape.bounds().move(pos);
            } catch (RuntimeException e) {
                // a shape that needs what is not there
            }
            note(page, i, state.toString().replace("Block{minecraft:", "").replace("}", ""), box);
        }
        for (int i = 0; i < page.animals.size(); i++) {
            Animal animal = page.animals.get(i);
            Entity entity = animal.entity;
            if (entity.isRemoved()) {
                entity.revive();
            }
            Vec3 at = cell(page, columns, i).getBottomCenter();
            entity.moveTo(at.x, at.y, at.z, 25.0F, 0.0F); // towards the camera, a little aside
            entity.setYHeadRot(25.0F);
            entity.setYBodyRot(25.0F);
            entity.setOldPosAndRot();
            if (entity instanceof LivingEntity living) {
                living.yBodyRotO = living.yHeadRotO = 25.0F;
            }
            level.addEntity(entity);
            alive.add(entity.getId());
            note(page, i, animal.name, entity.getBoundingBox());
        }
    }

    private BlockPos cell(Page page, int columns, int i) {
        return middle.offset(i % columns * page.pitch - WIDTH / 2 + page.pitch / 2, 0, i / columns * page.pitch - DEPTH / 2 + page.pitch / 2);
    }

    /** Where the corners of its box are in the picture, from 0 to 1. */
    private void note(Page page, int i, String name, AABB box) {
        if (pack > 0) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        double tall = Math.tan(Math.toRadians(FOV) / 2.0);
        double wide = tall * minecraft.getWindow().getWidth() / minecraft.getWindow().getHeight();
        double half = Math.sqrt(0.5);
        cells.append(page.name).append(',').append(i).append(",\"").append(name).append("\",");
        for (int c = 0; c < 8; c++) {
            double x = ((c & 1) == 0 ? box.minX : box.maxX) - eye.x;
            double y = ((c & 2) == 0 ? box.minY : box.maxY) - eye.y;
            double z = ((c & 4) == 0 ? box.minZ : box.maxZ) - eye.z;
            double far = (-y - z) * half;
            double up = (y - z) * half;
            cells.append(String.format(Locale.ROOT, "%s%.5f %.5f", c == 0 ? "" : ";", 0.5 + 0.5 * x / far / wide, 0.5 - 0.5 * up / far / tall));
        }
        cells.append('\n');
    }

    private void next(Step next) {
        step = next;
        ticks = 0;
        idle = 0;
    }

    private boolean nextPack(Minecraft minecraft) {
        if (pack == 0) {
            try {
                Path file = minecraft.gameDirectory.toPath().resolve("screenshots").resolve("zoo-cells.csv");
                Files.createDirectories(file.getParent());
                Files.writeString(file, cells);
            } catch (IOException e) {
                LOGGER.error("[Aetherion zoo] FAIL the list of cells was not written", e);
            }
        }
        if (NativePacks.describe() != null) {
            LOGGER.info("[Aetherion zoo] {}, GL errors {}", NativePacks.describe(), NativePacks.glErrors);
        }
        time = 0;
        if (++pack < packs.size()) {
            next(Step.CHOOSE);
            return false;
        }
        LOGGER.info("[Aetherion zoo] DONE");
        tidyUp(minecraft);
        return true;
    }

    private void tidyUp(Minecraft minecraft) {
        PackCompare.release();
        settings.forEach(Runnable::run);
        settings.clear();
        ShaderPackManager.disable();
        if (minecraft.level == null || minecraft.player == null || minecraft.getSingleplayerServer() == null) {
            return;
        }
        alive.forEach(id -> minecraft.level.removeEntity(id, Entity.RemovalReason.DISCARDED));
        before.forEach((pos, state) -> minecraft.level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
        MinecraftServer server = minecraft.getSingleplayerServer();
        UUID id = minecraft.player.getUUID();
        server.submit(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            player.teleportTo(server.overworld(), start.x, start.y, start.z, startYaw, 0.0F);
            server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(true, server);
            server.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(true, server);
            server.tickRateManager().setFrozen(false);
        }).join();
    }
}
