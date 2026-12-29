import com.NiceMan9018.AetherionCore.aetherion_core.api.AetherionApi;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalShape;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.PortalTransform;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelFeed;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.SecondaryLevelSpec;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportDescriptor;
import com.NiceMan9018.AetherionCore.aetherion_core.api.viewport.ViewportHandle;
import java.util.Set;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.phys.Vec3;

/** A window, 2 blocks wide and 3 high, that shows the End's sky. Call both methods on the render thread, with a world loaded. */
public final class ExampleWindow {
    private ViewportHandle window;

    /** @param middle the middle of the window in the player's world; it faces south and is seen from there */
    public void open(Vec3 middle) {
        close();
        // 1. Where the window is.
        PortalShape shape = new PortalShape.Rect(middle, new Vec3(0, 0, 1), new Vec3(0, 1, 0), 2.0, 3.0);
        // 2. Which place in the other dimension is seen there.
        PortalTransform transform = PortalTransform.translation(middle, new Vec3(0.5, 80.0, 0.5));
        ViewportDescriptor descriptor = new ViewportDescriptor(Level.END, shape, transform, 8, 1.0F, Set.of());
        // 3. What is in that world. This feed has no chunks, so only the sky shows.
        SecondaryLevelFeed feed = SecondaryLevelFeed.empty(SecondaryLevelSpec.sameWorldAsPlayer(BuiltinDimensionTypes.END));
        window = AetherionApi.viewports().register(descriptor, feed);
    }

    public void close() {
        if (window != null) {
            window.close();
            window = null;
        }
    }
}
