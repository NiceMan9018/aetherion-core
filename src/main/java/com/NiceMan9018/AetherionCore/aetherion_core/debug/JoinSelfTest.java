package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.slf4j.Logger;

/**
 * {@code -PjoinTest=<pack>}: joins a world the way a player does, from the title screen with a pack already selected and
 * loaded, leaves it and joins it again. The pack must draw both times. The other self-tests never
 * see the first frames after a start with a pack: they join at once and choose their packs later.
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class JoinSelfTest {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String PACK = System.getProperty("aetherion.joinTest", "");
    private static final String WORLD = "New World";
    private static final int IN_WORLD_TICKS = 100;
    private static final int TIMEOUT_TICKS = 2400;

    private static int joins;
    private static int ticks;
    private static int waited;
    private static int failed;
    private static boolean selected;
    private static boolean joining;
    private static boolean done;

    private JoinSelfTest() {
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (PACK.isEmpty() || done) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (++waited > TIMEOUT_TICKS) {
            check("joined within " + TIMEOUT_TICKS + " ticks", false);
            finish(minecraft);
            return;
        }
        if (minecraft.level == null) {
            if (joining || !(minecraft.screen instanceof TitleScreen) || minecraft.getOverlay() != null) {
                return;
            }
            if (!PACK.equals(ShaderPackManager.currentName())) {
                // Once: every further call would cancel the load before it.
                if (!selected && !PACK.equals(AetherionConfig.shaderPack)) {
                    selected = true;
                    ShaderPackManager.select(PACK, message -> LOGGER.info("[join test] {}", message));
                }
                return;
            }
            joining = true;
            ticks = 0;
            minecraft.createWorldOpenFlows().openWorld(WORLD, () -> check("world opened", false));
            return;
        }
        if (minecraft.player == null || ++ticks < IN_WORLD_TICKS) {
            return;
        }
        joins++;
        boolean ownFormat = NativePacks.current() != null;
        String running = ownFormat ? NativePacks.describe() : PackPipelines.describe();
        check("join " + joins + ": the selected pack " + AetherionConfig.shaderPack + " draws the world (" + running + ")", running != null
                && (ownFormat ? NativePacks.current().id().equals(PACK) : PackPipelines.isActive() && running.startsWith(PACK)));
        if (joins == 2) {
            finish(minecraft);
            return;
        }
        joining = false;
        waited = 0;
        // As the pause menu's Save and Quit to Title.
        minecraft.level.disconnect();
        minecraft.disconnect(new GenericMessageScreen(Component.translatable("menu.savingLevel")));
        minecraft.setScreen(new TitleScreen());
    }

    private static void check(String what, boolean passed) {
        failed += passed ? 0 : 1;
        LOGGER.info("[join test] {} {}", passed ? "PASS" : "FAIL", what);
    }

    private static void finish(Minecraft minecraft) {
        done = true;
        LOGGER.info("[join test] RESULT: {}", failed == 0 ? "ALL PASSED" : failed + " FAILED");
        minecraft.stop();
    }
}
