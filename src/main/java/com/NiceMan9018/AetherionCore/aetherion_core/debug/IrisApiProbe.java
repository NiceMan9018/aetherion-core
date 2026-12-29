package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.lang.reflect.Method;

/**
 * Self-test: calls the Iris API the way mods written for Iris do (the class looked up by name,
 * methods by reflection) while living entities are drawn, and counts what it answers.
 */
final class IrisApiProbe {
    private final Object api;
    private final Method inUse;
    private final Method shadowPass;
    int shadowRenders;
    int mainRenders;
    int inUseAnswers;
    int notInUseAnswers;
    private boolean listening;
    private boolean registered;

    IrisApiProbe() throws ReflectiveOperationException {
        Class<?> type = Class.forName("net.irisshaders.iris.api.v0.IrisApi", false, Thread.currentThread().getContextClassLoader());
        api = type.getMethod("getInstance").invoke(null);
        inUse = type.getMethod("isShaderPackInUse");
        shadowPass = type.getMethod("isRenderingShadowPass");
    }

    boolean shaderPackInUse() {
        try {
            return (Boolean) inUse.invoke(api);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    void start() {
        shadowRenders = mainRenders = inUseAnswers = notInUseAnswers = 0;
        if (!registered) {
            NeoForge.EVENT_BUS.addListener(this::onRender); // registered once; counts only while listening
            registered = true;
        }
        listening = true;
    }

    void stop() {
        listening = false;
    }

    private void onRender(RenderLivingEvent.Pre<?, ?> event) {
        if (!listening) {
            return;
        }
        try {
            if ((Boolean) shadowPass.invoke(api)) {
                shadowRenders++;
            } else {
                mainRenders++;
            }
            if (shaderPackInUse()) {
                inUseAnswers++;
            } else {
                notInUseAnswers++;
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
