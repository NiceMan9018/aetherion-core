package com.NiceMan9018.AetherionCore.aetherion_core.gpu.texture;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Maps side by side in a few large textures. Vanilla gives each map a texture of its own, and so each map on a wall a
 * draw of its own; from here all of them go in one. Every map has a border of its own edge pixels, so nothing of a
 * neighbour can show. Render thread only.
 */
public final class MapAtlas {
    /** Part of the textures' names; {@code EntityBatches} knows maps by it. */
    public static final String NAME = "aetherion_map_atlas";
    private static final int SIZE = 2048;
    private static final int MAP = 128;
    private static final int CELL = MAP + 2;
    private static final int PER_ROW = SIZE / CELL;

    /** One map's place. */
    public static final class Slot {
        private final Page page;
        private final int x;
        private final int y;

        private Slot(Page page, int index) {
            this.page = page;
            this.x = index % PER_ROW * CELL + 1;
            this.y = index / PER_ROW * CELL + 1;
        }

        public RenderType type() {
            return page.type;
        }

        public float u(float u) {
            return (x + u * MAP) / SIZE;
        }

        public float v(float v) {
            return (y + v * MAP) / SIZE;
        }

        public void upload(NativeImage map) {
            try (NativeImage cell = new NativeImage(CELL, CELL, false)) {
                for (int cy = 0; cy < CELL; cy++) {
                    int my = Math.clamp(cy - 1, 0, MAP - 1);
                    for (int cx = 0; cx < CELL; cx++) {
                        cell.setPixelRGBA(cx, cy, map.getPixelRGBA(Math.clamp(cx - 1, 0, MAP - 1), my));
                    }
                }
                page.bind();
                cell.upload(0, x - 1, y - 1, false);
            }
        }
    }

    private static final class Page extends AbstractTexture {
        final RenderType type;
        final ArrayDeque<Slot> free = new ArrayDeque<>();

        Page(int number) {
            ResourceLocation name = ResourceLocation.fromNamespaceAndPath(Aetherion_core.MODID, NAME + "/" + number);
            type = RenderType.text(name);
            TextureUtil.prepareImage(getId(), SIZE, SIZE);
            Minecraft.getInstance().getTextureManager().register(name, this);
            for (int i = 0; i < PER_ROW * PER_ROW; i++) {
                free.add(new Slot(this, i));
            }
        }

        @Override
        public void load(ResourceManager resources) {
            // Nothing in the resource packs: reloading them leaves the maps as they are.
        }
    }

    private static final List<Page> PAGES = new ArrayList<>();

    private MapAtlas() {
    }

    public static boolean enabled() {
        return AetherionConfig.mapAtlas;
    }

    public static Slot take() {
        for (Page page : PAGES) {
            if (!page.free.isEmpty()) {
                return page.free.poll();
            }
        }
        Page page = new Page(PAGES.size());
        PAGES.add(page);
        return page.free.poll();
    }

    public static void free(Slot slot) {
        slot.page.free.push(slot);
    }

    /** Large textures in use, for tests. */
    public static int pages() {
        return PAGES.size();
    }
}
