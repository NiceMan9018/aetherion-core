package com.NiceMan9018.AetherionCore.aetherion_core.compat.dh;

import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackPipelines;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiRenderPass;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiFramebuffer;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiGenericObjectShaderProgram;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiShadowCullingFrustum;
import com.seibel.distanthorizons.api.interfaces.world.IDhApiLevelWrapper;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeApplyShaderRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeBufferRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeDeferredRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeFogRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeGenericObjectRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeGenericRenderSetupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderCleanupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderSetupEvent;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeTextureClearEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.core.dependencyInjection.ModAccessorInjector;
import com.seibel.distanthorizons.core.wrapperInterfaces.modAccessor.IIrisAccessor;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import java.lang.ref.WeakReference;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL30C;

/**
 * Everything that talks to DH. Loaded only when DH is installed ({@link DhCompat}).
 *
 * <p>Under a pack with {@code dh_terrain} DH draws its solid terrain into the pack's targets with that
 * program (DH.3), and leaves out what the pack does itself: ambient occlusion, fog, the copy to the
 * screen. Its water follows after the solid world, with {@code dh_water} (DH.4). For the shadow maps
 * Aetherion asks it to draw once more ({@link #drawShadow}, DH.5). Its clouds and beacon beams are
 * drawn with {@code dh_generic} (DH.6), the clouds only if the pack wants them.
 * Under any other pack it draws nothing.
 */
public final class DhBridge {
    private static final String CALLER = "Aetherion";
    /** Passes DH drew and passes stopped because of a shader pack, for the self-test. */
    public static int drawnPasses;
    public static int stoppedPasses;
    /** Buffers drawn with a pack's program, for the self-test. */
    public static int packBuffers;
    public static int packWaterBuffers;
    /** Buffers drawn into the shadow maps, for the self-test. */
    public static int packShadowBuffers;
    /** Groups of boxes let through under a pack, by name, for the self-test. */
    public static final java.util.Map<String, Integer> packBoxes = new java.util.TreeMap<>();
    private static final DhBoxProgram BOX_PROGRAM = new DhBoxProgram();
    private static boolean boxProgramBound;
    private static boolean inWater;
    private static final DhShadowFrustum SHADOW_FRUSTUM = new DhShadowFrustum();
    /**
     * DH's object for the client's world, from its last render event: the API's own list holds the
     * server's in singleplayer, which {@code renderLodPass} refuses.
     */
    private static WeakReference<IDhApiLevelWrapper> level = new WeakReference<>(null);
    /** Whether DH's settings are set for a pack that draws its terrain. */
    private static boolean settingsForPack;

    private DhBridge() {
    }

    static void connect() {
        if (ModAccessorInjector.INSTANCE.get(IIrisAccessor.class) == null) {
            ModAccessorInjector.INSTANCE.bind(IIrisAccessor.class, new DhIrisAccessor());
        }
        DhApi.overrides.bind(IDhApiFramebuffer.class, new PackFramebuffer());
        DhApi.overrides.bind(IDhApiShadowCullingFrustum.class, SHADOW_FRUSTUM);
        DhApi.events.bind(DhApiBeforeRenderEvent.class, new BeforeRender());
        DhApi.events.bind(DhApiBeforeDeferredRenderEvent.class, new BeforeDeferred());
        DhApi.events.bind(DhApiBeforeRenderSetupEvent.class, new RenderSetup());
        DhApi.events.bind(DhApiBeforeTextureClearEvent.class, new BeforeClear());
        DhApi.events.bind(DhApiBeforeBufferRenderEvent.class, new BeforeBuffer());
        DhApi.events.bind(DhApiBeforeGenericRenderSetupEvent.class, new BoxSetup());
        DhApi.events.bind(DhApiBeforeGenericObjectRenderEvent.class, new BeforeGenericObject());
        DhApi.events.bind(DhApiBeforeFogRenderEvent.class, new BeforeFog());
        DhApi.events.bind(DhApiBeforeApplyShaderRenderEvent.class, new BeforeApply());
        DhApi.events.bind(DhApiBeforeRenderCleanupEvent.class, new BeforeCleanup());
    }

    /** The accessor DH really uses is Aetherion's. */
    public static boolean accessorBound() {
        return ModAccessorInjector.INSTANCE.get(IIrisAccessor.class) instanceof DhIrisAccessor;
    }

    /** DH is ready and switched on. */
    static boolean rendering() {
        return DhApi.Delayed.configs != null && DhApi.Delayed.renderProxy != null
                && Boolean.TRUE.equals(DhApi.Delayed.configs.graphics().renderingEnabled().getValue());
    }

    /** Near and far clip plane and distance, in blocks; the far plane as DH's own and Iris's. */
    static float[] planes(float partialTick) {
        int distance = DhApi.Delayed.configs.graphics().chunkRenderDistance().getValue() * 16;
        return new float[]{DhApi.Delayed.renderProxy.getNearClipPlaneDistanceInBlocks(partialTick),
                (float) ((distance + 512) * Math.sqrt(2.0)), distance};
    }

    /** @return false until DH has drawn this world once */
    static boolean drawShadow(boolean translucent, Matrix4f modelView, Matrix4f projection, float partialTick) {
        IDhApiLevelWrapper wrapper = level.get();
        if (wrapper == null || wrapper.getWrappedMcObject() != Minecraft.getInstance().level) {
            return false;
        }
        if (!translucent) {
            SHADOW_FRUSTUM.prepare(modelView, projection); // the translucent pass draws the same sections
        }
        DhApi.Delayed.renderProxy.renderLodPass(matrix(modelView), matrix(projection), partialTick, wrapper, translucent);
        return true;
    }

    /** DH's matrices are written row by row, JOML's column by column. */
    private static DhApiMat4f matrix(Matrix4f from) {
        return new DhApiMat4f(from.transpose(new Matrix4f()).get(new float[16]));
    }

    /** DH's object for the client's world, null before its first render event (self-test). */
    @Nullable
    public static IDhApiLevelWrapper level() {
        return level.get();
    }

    /** Sections in the shadow maps' box and outside it in the last pass, for the self-test. */
    public static int[] shadowSections() {
        return new int[]{DhShadowFrustum.kept, DhShadowFrustum.culled};
    }

    /** Before a frame. Settings given through the API are not saved in DH's config. */
    static void prepare(boolean packDraws) {
        if (packDraws == settingsForPack || DhApi.Delayed.configs == null || DhApi.Delayed.renderProxy == null) {
            return;
        }
        settingsForPack = packDraws;
        DhApi.Delayed.renderProxy.setDeferTransparentRendering(packDraws);
        var occlusion = DhApi.Delayed.configs.graphics().ambientOcclusion().enabled();
        if (packDraws) {
            occlusion.setValue(false, CALLER);
        } else {
            occlusion.clearValue();
        }
    }

    /** The pack's targets in place of DH's framebuffer, while a pack draws. */
    public static final class PackFramebuffer implements IDhApiFramebuffer {
        @Override
        public boolean overrideThisFrame() {
            return PackPipelines.dhDraws();
        }

        @Override
        public void bind() {
            PackPipelines.dhBindFramebuffer();
        }

        @Override
        public int getId() {
            return PackPipelines.dhFramebuffer();
        }

        @Override
        public int getStatus() {
            if (!PackPipelines.dhDraws()) {
                return GL30C.GL_FRAMEBUFFER_COMPLETE;
            }
            bind();
            return GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
        }

        /** DH offers its own textures; the pack's stay. */
        @Override
        public void addDepthAttachment(int texture, boolean stencil) {
        }

        @Override
        public void addColorAttachment(int index, int texture) {
        }

        @Override
        public void destroy() {
        }
    }

    /** No distant terrain under a pack that has no program for it: DH would draw its own shaders into the screen. */
    public static final class BeforeRender extends DhApiBeforeRenderEvent {
        @Override
        public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
            if (level.get() != event.value.clientLevelWrapper) {
                level = new WeakReference<>(event.value.clientLevelWrapper);
            }
            if (ShaderPackManager.current() != null && !PackPipelines.dhDraws()) {
                stoppedPasses++;
                event.cancelEvent();
            }
        }
    }

    /** DH's water pass, before the world's translucent terrain. */
    public static final class BeforeDeferred extends DhApiBeforeDeferredRenderEvent {
        @Override
        public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
            if (ShaderPackManager.current() != null && !PackPipelines.dhDrawsWater()
                    && !PackPipelines.dhDrawsShadow()) {
                event.cancelEvent();
            }
        }
    }

    /** Fired once DH really starts drawing (its after-render event also comes for a stopped pass). */
    public static final class RenderSetup extends DhApiBeforeRenderSetupEvent {
        @Override
        public void beforeSetup(DhApiEventParam<DhApiRenderParam> event) {
            drawnPasses++;
            inWater = event.value.renderPass == EDhApiRenderPass.TRANSPARENT;
            PackPipelines.dhBegin(inWater);
        }
    }

    /** The pack's targets hold the sky by now, and the depth is cleared at the start of the frame. */
    public static final class BeforeClear extends DhApiBeforeTextureClearEvent {
        @Override
        public void beforeClear(DhApiCancelableEventParam<DhApiRenderParam> event) {
            if (PackPipelines.dhDraws()) {
                event.cancelEvent();
            }
        }
    }

    public static final class BeforeBuffer extends DhApiBeforeBufferRenderEvent {
        @Override
        public void beforeRender(DhApiEventParam<EventParam> event) {
            if (PackPipelines.dhDraws()) {
                if (PackPipelines.dhDrawsShadow()) {
                    packShadowBuffers++;
                } else {
                    packBuffers++;
                    packWaterBuffers += inWater ? 1 : 0;
                }
                var offset = event.value.modelPos;
                PackPipelines.dhBeforeBuffer(offset.x, offset.y, offset.z);
            }
        }
    }

    /**
     * DH 3.4.1 asks its own box program {@code overrideThisFrame()} instead of the replacement, so a
     * registered one is always used. Aetherion's is registered only while a pack draws the boxes.
     */
    public static final class BoxSetup extends DhApiBeforeGenericRenderSetupEvent {
        @Override
        public void beforeSetup(DhApiEventParam<DhApiRenderParam> event) {
            boolean wanted = PackPipelines.dhDrawsBoxes(false);
            if (wanted != boxProgramBound) {
                boxProgramBound = wanted;
                if (wanted) {
                    DhApi.overrides.bind(IDhApiGenericObjectShaderProgram.class, BOX_PROGRAM);
                } else {
                    DhApi.overrides.unbind(IDhApiGenericObjectShaderProgram.class, BOX_PROGRAM);
                }
            }
        }
    }

    public static final class BeforeGenericObject extends DhApiBeforeGenericObjectRenderEvent {
        @Override
        public void beforeRender(DhApiCancelableEventParam<EventParam> event) {
            if (!PackPipelines.dhDraws()) {
                return;
            }
            String path = event.value.resourceLocationPath;
            if (PackPipelines.dhDrawsBoxes("Clouds".equalsIgnoreCase(path))) {
                packBoxes.merge(path, 1, Integer::sum);
            } else {
                event.cancelEvent();
            }
        }
    }

    public static final class BeforeFog extends DhApiBeforeFogRenderEvent {
        @Override
        public void beforeRender(DhApiCancelableEventParam<EventParam> event) {
            if (PackPipelines.dhDraws()) {
                event.cancelEvent();
            }
        }
    }

    /** DH's copy to the screen. */
    public static final class BeforeApply extends DhApiBeforeApplyShaderRenderEvent {
        @Override
        public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
            if (PackPipelines.dhDraws()) {
                event.cancelEvent();
            }
        }
    }

    public static final class BeforeCleanup extends DhApiBeforeRenderCleanupEvent {
        @Override
        public void beforeCleanup(DhApiEventParam<DhApiRenderParam> event) {
            PackPipelines.dhEnd();
        }
    }
}
