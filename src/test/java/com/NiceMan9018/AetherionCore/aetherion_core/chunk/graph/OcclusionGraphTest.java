package com.NiceMan9018.AetherionCore.aetherion_core.chunk.graph;

import static org.junit.jupiter.api.Assertions.*;

import com.NiceMan9018.AetherionCore.aetherion_core.sight.SightGrid;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.client.renderer.chunk.VisibilitySet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/** The search from the camera's own space must still find every section a sightline touches. */
class OcclusionGraphTest {
    private static final int RADIUS = 4;
    private static final int WIDTH = (RADIUS * 2 + 1) * 16;
    private static final int HEIGHT = 5 * 16;
    private final boolean[] solid = new boolean[WIDTH * HEIGHT * WIDTH];
    private final RenderSection[] sections = new RenderSection[(RADIUS * 2 + 1) * 5 * (RADIUS * 2 + 1)];

    private static int cell(int x, int y, int z) {
        return (y * WIDTH + z) * WIDTH + x;
    }

    private RenderSection section(int x, int y, int z) {
        return x < 0 || y < 0 || z < 0 || x > RADIUS * 2 || y > 4 || z > RADIUS * 2 ? null : sections[(y * 9 + z) * 9 + x];
    }

    /** Hollow balls joined by nothing but chance, in stone. */
    private void caves(Random random, int balls, int eyeX, int eyeY, int eyeZ) {
        java.util.Arrays.fill(solid, true);
        for (int i = 0; i <= balls; i++) {
            int cx = i == 0 ? eyeX : random.nextInt(WIDTH), cy = i == 0 ? eyeY : random.nextInt(HEIGHT), cz = i == 0 ? eyeZ : random.nextInt(WIDTH);
            int r = 2 + random.nextInt(i == 0 ? 4 : 9);
            for (int x = Math.max(0, cx - r); x <= Math.min(WIDTH - 1, cx + r); x++) {
                for (int y = Math.max(0, cy - r); y <= Math.min(HEIGHT - 1, cy + r); y++) {
                    for (int z = Math.max(0, cz - r); z <= Math.min(WIDTH - 1, cz + r); z++) {
                        if ((x - cx) * (x - cx) + (y - cy) * (y - cy) + (z - cz) * (z - cz) <= r * r) {
                            solid[cell(x, y, z)] = false;
                        }
                    }
                }
            }
        }
        for (int i = 0; i < sections.length; i++) {
            int sx = i % 9, sz = i / 9 % 9, sy = i / 81;
            RenderSection section = new RenderSection(sx, sy, sz, new RenderRegion(0, 0, 0));
            VisGraph graph = new VisGraph();
            section.opaque = new long[64];
            for (int b = 0; b < 4096; b++) {
                int x = b & 15, z = b >> 4 & 15, y = b >> 8;
                if (solid[cell(sx * 16 + x, sy * 16 + y, sz * 16 + z)]) {
                    graph.setOpaque(new BlockPos(x, y, z));
                    SightGrid.setOpaque(section.opaque, x, y, z);
                }
            }
            VisibilitySet set = graph.resolve();
            section.visibility = 0L;
            for (Direction from : Direction.values()) {
                for (Direction to : Direction.values()) {
                    if (set.visibilityBetween(from, to)) {
                        section.visibility |= 1L << from.ordinal() * 6 + to.ordinal();
                    }
                }
            }
            section.built = true;
            sections[i] = section;
        }
    }

    private Set<RenderSection> search(int ex, int ey, int ez, boolean space) {
        OcclusionGraph graph = new OcclusionGraph();
        if (space) {
            graph.space.fill(ex >> 4, ey >> 4, ez >> 4, ex, ey, ez, (x, y, z) -> {
                RenderSection section = section(x, y, z);
                return section == null ? null : section.opaque;
            });
            assertTrue(graph.space.valid());
        }
        ObjectArrayList<RenderSection> out = new ObjectArrayList<>();
        graph.begin(ex >> 4, ey >> 4, ez >> 4, RADIUS, 0, 5, true, this::section, out);
        while (!graph.step(1000)) {
        }
        return new HashSet<>(out);
    }

    @Test
    void everySightlineIsFound() {
        Random random = new Random(3);
        int before = 0, after = 0, lines = 0;
        for (int round = 0; round < 40; round++) {
            int ex = 64 + random.nextInt(16), ey = 32 + random.nextInt(16), ez = 64 + random.nextInt(16);
            caves(random, 40 + random.nextInt(400), ex, ey, ez);
            Set<RenderSection> with = search(ex, ey, ez, true), without = search(ex, ey, ez, false);
            assertTrue(without.containsAll(with));
            before += without.size();
            after += with.size();
            for (int i = 0; i < 4000; i++) {
                double dx = random.nextGaussian(), dy = random.nextGaussian(), dz = random.nextGaussian();
                double length = Math.sqrt(dx * dx + dy * dy + dz * dz) * 20.0;
                double x = ex + random.nextDouble(), y = ey + random.nextDouble(), z = ez + random.nextDouble();
                while (true) {
                    x += dx / length;
                    y += dy / length;
                    z += dz / length;
                    if (x < 0 || y < 0 || z < 0 || x >= WIDTH || y >= HEIGHT || z >= WIDTH
                            || Math.hypot((int) x / 16 - 4, (int) z / 16 - 4) > RADIUS - 1) {
                        break;
                    }
                    RenderSection at = section((int) x >> 4, (int) y >> 4, (int) z >> 4);
                    assertTrue(with.contains(at) || !without.contains(at), "a line from " + ex + " " + ey + " " + ez + " to " + x + " " + y + " " + z);
                    if (solid[cell((int) x, (int) y, (int) z)]) {
                        lines++;
                        break;
                    }
                }
            }
        }
        System.out.println("occlusion search: " + before + " sections before, " + after + " from the camera's space, " + lines + " lines ended in stone");
        assertTrue(after < before);
    }
}
