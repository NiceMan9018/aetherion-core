package com.NiceMan9018.AetherionCore.aetherion_core.compat.iris;

import com.NiceMan9018.AetherionCore.aetherion_core.AetherionConfig;
import com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options.AetherionOptionsScreen;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisApiConfig;
import net.irisshaders.iris.api.v0.IrisTextVertexSink;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.IntFunction;

/**
 * Answers the public Iris API from Aetherion's own state, so mods written for Iris take their
 * shader-pack paths under Aetherion's packs: {@link #isShaderPackInUse()} while a pack is loaded,
 * {@link #isRenderingShadowPass()} while the pack's shadow pass draws.
 */
public final class IrisApiBridge implements IrisApi, IrisApiConfig {
    public static final IrisApiBridge INSTANCE = new IrisApiBridge();

    /** Revision of the public API this matches (Iris 1.8 reports 2). */
    static final int MINOR_REVISION = 2;

    /** The pack turned off through {@link #setShadersEnabledAndApply}, to turn back on. */
    private String lastPack = "";

    private IrisApiBridge() {
    }

    @Override
    public int getMinorApiRevision() {
        return MINOR_REVISION;
    }

    @Override
    public boolean isShaderPackInUse() {
        return ShaderPackManager.currentName() != null;
    }

    @Override
    public boolean isRenderingShadowPass() {
        return PackPipelines.renderingShadowPass();
    }

    @Override
    public Object openMainIrisScreenObj(Object parent) {
        return new AetherionOptionsScreen(parent instanceof Screen screen ? screen : null);
    }

    @Override
    public String getMainScreenLanguageKey() {
        return "aetherion_core.options.page.shader_packs";
    }

    @Override
    public IrisApiConfig getConfig() {
        return this;
    }

    @Override
    public IrisTextVertexSink createTextVertexSink(int maxQuadCount, IntFunction<ByteBuffer> bufferProvider) {
        return new TextSink(bufferProvider.apply(maxQuadCount * 4 * GlyphQuads.VERTEX_SIZE));
    }

    @Override
    public float getSunPathRotation() {
        return PackPipelines.sunPathRotation();
    }

    @Override
    public boolean areShadersEnabled() {
        return isShaderPackInUse();
    }

    @Override
    public void setShadersEnabledAndApply(boolean enabled) {
        Minecraft.getInstance().execute(() -> {
            if (enabled) {
                String name = !AetherionConfig.shaderPack.isEmpty() ? AetherionConfig.shaderPack : lastPack;
                if (!name.isEmpty() && ShaderPackManager.currentName() == null) {
                    ShaderPackManager.select(name, message -> { });
                }
            } else if (ShaderPackManager.currentName() != null) {
                lastPack = AetherionConfig.shaderPack;
                ShaderPackManager.disable();
            }
        });
    }

    /** Glyph quads in vanilla's text format (position, color, uv, light), which Aetherion's packs read. */
    static final class TextSink implements IrisTextVertexSink {
        static final VertexFormat FORMAT = DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP;

        private final ByteBuffer buffer;

        TextSink(ByteBuffer buffer) {
            this.buffer = buffer.order(ByteOrder.nativeOrder());
        }

        @Override
        public VertexFormat getUnderlyingVertexFormat() {
            return FORMAT;
        }

        @Override
        public ByteBuffer getUnderlyingByteBuffer() {
            return buffer;
        }

        @Override
        public void quad(float x1, float y1, float x2, float y2, float z, int color, float u1, float v1, float u2, float v2, int light) {
            GlyphQuads.quad(buffer, x1, y1, x2, y2, z, color, u1, v1, u2, v2, light);
        }
    }
}
