package com.NiceMan9018.AetherionCore.aetherion_core.particle;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * Particle culling P.6: updating particles costs more than drawing them, and nearly all of it is
 * block collision ({@code Particle.move} calling {@code Entity.collideBoundingBox}). Culling never
 * skips the update (a hidden particle that stopped updating would pop or drift when seen again, and
 * a hidden drip would not land and play its sound); instead this answers the common case, a particle
 * in open air, exactly and cheaply.
 *
 * <p>Vanilla ({@code BlockCollisions}) looks at every block the swept box touches, plus a ring one
 * block round it where only blocks whose shape leaves their block ({@code hasLargeCollisionShape})
 * and, at the ring's edges, moving pistons count; with no shapes the movement comes back unchanged.
 * So when every touched block has an empty collision shape (with the same empty collision context)
 * and no ring block can be one of those, the answer is the movement as it is: returned without
 * building shapes. Otherwise vanilla's own code runs. The ring is not read block by block: if any
 * section it reaches has such a block in its palette (cached for the length of one particle tick,
 * while blocks cannot change), vanilla decides. Unloaded chunks count as no blocks, as in vanilla.
 */
public final class ParticleCollision {
    private ParticleCollision() {
    }

    /** Self-test and benchmark: also run vanilla's check when the short way answers, and compare. */
    public static volatile boolean verifyForTest;
    /** Benchmark negative control: vanilla's check always. */
    public static volatile boolean offForTest;
    public static long shortWay;
    public static long vanillaWay;
    public static long mismatches;

    private static boolean inTick;
    /** Section (packed position) to 1 if its palette may hold a large-shape block or a moving piston, else 0. */
    private static final Long2ByteOpenHashMap EDGE_RISK = new Long2ByteOpenHashMap();
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    public static void beginTick() {
        inTick = true;
        EDGE_RISK.clear();
    }

    public static void endTick() {
        inTick = false;
        EDGE_RISK.clear();
    }

    public static void resetCounts() {
        shortWay = vanillaWay = mismatches = 0;
    }

    /** In place of {@code Entity.collideBoundingBox(null, motion, box, level, List.of())} in {@code Particle.move}. */
    public static Vec3 collide(Vec3 motion, AABB box, Level level, Operation<Vec3> original) {
        if (!inTick || offForTest || !AetherionConfig.fastParticlePhysics || level.isDebug()) {
            return original.call(null, motion, box, level, List.of());
        }
        if (!clear(level, box.expandTowards(motion))) {
            vanillaWay++;
            return original.call(null, motion, box, level, List.of());
        }
        shortWay++;
        if (verifyForTest) {
            Vec3 vanilla = original.call(null, motion, box, level, List.of());
            if (!vanilla.equals(motion)) {
                mismatches++;
            }
        }
        return motion;
    }

    /** Whether vanilla's collision search over this swept box can find no shape (render thread; public for the self-test). */
    public static boolean clear(Level level, AABB swept) {
        int x0 = Mth.floor(swept.minX - 1.0E-7);
        int x1 = Mth.floor(swept.maxX + 1.0E-7);
        int y0 = Mth.floor(swept.minY - 1.0E-7);
        int y1 = Mth.floor(swept.maxY + 1.0E-7);
        int z0 = Mth.floor(swept.minZ - 1.0E-7);
        int z1 = Mth.floor(swept.maxZ + 1.0E-7);
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) > 64) {
            return false; // a big box: leave it to vanilla
        }
        // The ring: in a section whose palette may hold a large-shape block or a moving piston, vanilla decides.
        for (int sx = (x0 - 1) >> 4; sx <= (x1 + 1) >> 4; sx++) {
            for (int sz = (z0 - 1) >> 4; sz <= (z1 + 1) >> 4; sz++) {
                BlockGetter getter = level.getChunkForCollisions(sx, sz);
                if (getter == null) {
                    continue; // unloaded: vanilla skips it too
                }
                if (!(getter instanceof LevelChunk chunk)) {
                    return false; // not a chunk this knows: vanilla decides
                }
                for (int sy = (y0 - 1) >> 4; sy <= (y1 + 1) >> 4; sy++) {
                    LevelChunkSection section = section(chunk, level, sy << 4);
                    if (section != null && edgeRisk(section, sx, sy, sz)) {
                        return false;
                    }
                }
            }
        }
        // The blocks the box touches: each must have no collision shape.
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                if (!(level.getChunkForCollisions(x >> 4, z >> 4) instanceof LevelChunk chunk)) {
                    continue; // unloaded (anything else was refused above)
                }
                for (int y = y0; y <= y1; y++) {
                    LevelChunkSection section = section(chunk, level, y);
                    if (section == null) {
                        continue; // outside the build height or only air
                    }
                    BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                    if (!state.isAir() && !state.getCollisionShape(level, POS.set(x, y, z), CollisionContext.empty()).isEmpty()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static LevelChunkSection section(LevelChunk chunk, Level level, int y) {
        int index = level.getSectionIndex(y);
        LevelChunkSection[] sections = chunk.getSections();
        if (index < 0 || index >= sections.length) {
            return null;
        }
        LevelChunkSection section = sections[index];
        return section.hasOnlyAir() ? null : section;
    }

    private static boolean edgeRisk(LevelChunkSection section, int sx, int sy, int sz) {
        long key = SectionPos.asLong(sx, sy, sz);
        byte risk = EDGE_RISK.getOrDefault(key, (byte) -1);
        if (risk < 0) {
            risk = section.maybeHas(s -> s.hasLargeCollisionShape() || s.is(Blocks.MOVING_PISTON)) ? (byte) 1 : (byte) 0;
            EDGE_RISK.put(key, risk);
        }
        return risk == 1;
    }
}
