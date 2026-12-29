package com.NiceMan9018.AetherionCore.aetherion_core.debug;

import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.world.RenderWorldContext;
import com.NiceMan9018.AetherionCore.aetherion_core.world.WorldContextManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderOption;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pack.ShaderPack;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.pipeline.PackCompileTest;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.util.List;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * Client-side development commands:
 * <pre>
 * /aetherion viewport open &lt;dimension&gt; [radius]   singleplayer only
 * /aetherion viewport close
 * /aetherion contexts
 * /aetherion shaderpack list | info | off | compiletest | load &lt;name&gt; | set &lt;option&gt; &lt;value&gt;
 * </pre>
 */
@EventBusSubscriber(modid = Aetherion_core.MODID, value = Dist.CLIENT)
public final class AetherionCommands {
    private AetherionCommands() {
    }

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("aetherion")
                .then(Commands.literal("viewport")
                        .then(Commands.literal("open")
                                .then(Commands.argument("dimension", ResourceLocationArgument.id())
                                        .suggests((ctx, builder) -> {
                                            var connection = Minecraft.getInstance().getConnection();
                                            return connection == null ? builder.buildFuture()
                                                    : SharedSuggestionProvider.suggestResource(
                                                    connection.levels().stream().map(ResourceKey::location), builder);
                                        })
                                        .executes(ctx -> open(ctx, 4))
                                        .then(Commands.argument("radius", IntegerArgumentType.integer(2, 12))
                                                .executes(ctx -> open(ctx, IntegerArgumentType.getInteger(ctx, "radius"))))))
                        .then(Commands.literal("close").executes(AetherionCommands::close)))
                .then(Commands.literal("contexts").executes(AetherionCommands::contexts))
                .then(Commands.literal("shaderpack")
                        .then(Commands.literal("list").executes(AetherionCommands::packList))
                        .then(Commands.literal("info").executes(AetherionCommands::packInfo))
                        .then(Commands.literal("off").executes(AetherionCommands::packOff))
                        .then(Commands.literal("compiletest").executes(AetherionCommands::packCompileTest))
                        .then(Commands.literal("load")
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                                ShaderPackManager.available(), builder))
                                        .executes(AetherionCommands::packLoad)))
                        .then(Commands.literal("set")
                                .then(Commands.argument("option", StringArgumentType.word())
                                        .suggests((ctx, builder) -> {
                                            ShaderPack pack = ShaderPackManager.current();
                                            return pack == null ? builder.buildFuture()
                                                    : SharedSuggestionProvider.suggest(pack.options().all().keySet(), builder);
                                        })
                                        .then(Commands.argument("value", StringArgumentType.word())
                                                .suggests((ctx, builder) -> {
                                                    ShaderPack pack = ShaderPackManager.current();
                                                    ShaderOption option = pack == null ? null
                                                            : pack.options().get(StringArgumentType.getString(ctx, "option"));
                                                    if (option == null) {
                                                        return builder.buildFuture();
                                                    }
                                                    return SharedSuggestionProvider.suggest(option.isToggle()
                                                            ? List.of("true", "false") : option.allowedValues(), builder);
                                                })
                                                .executes(AetherionCommands::packSet))))));
    }

    private static int packList(CommandContext<CommandSourceStack> ctx) {
        List<String> packs = ShaderPackManager.available();
        String current = ShaderPackManager.currentName();
        reply(ctx, packs.isEmpty() ? "No shader packs in " + ShaderPackManager.directory()
                : "Shader packs: " + String.join(", ", packs));
        reply(ctx, "Loaded: " + (current == null ? "none" : current));
        return packs.size();
    }

    private static int packInfo(CommandContext<CommandSourceStack> ctx) {
        ShaderPack pack = ShaderPackManager.current();
        String own = com.NiceMan9018.AetherionCore.aetherion_core.nativepack.NativePacks.describe();
        if (own != null) {
            reply(ctx, own);
            return 1;
        }
        if (pack == null) {
            reply(ctx, "No shader pack loaded");
            return 0;
        }
        for (String line : pack.summary().split("\n")) {
            reply(ctx, line);
        }
        int shown = 0;
        for (String warning : pack.warnings()) {
            if (shown++ == 5) {
                reply(ctx, "... " + (pack.warnings().size() - 5) + " more warnings in the log");
                break;
            }
            reply(ctx, "warning: " + warning);
        }
        reply(ctx, "Phase 4b.1: the pack is loaded and checked, but not drawn yet.");
        return 1;
    }

    private static int packCompileTest(CommandContext<CommandSourceStack> ctx) {
        ShaderPack pack = ShaderPackManager.current();
        if (pack == null) {
            reply(ctx, "No shader pack loaded");
            return 0;
        }
        PackCompileTest.Report report = PackCompileTest.run(pack);
        for (String line : report.summary().split("\n")) {
            reply(ctx, line);
        }
        report.failures().forEach((program, error) -> LOGGER_COMPILE.info("{}: {}", program, error));
        reply(ctx, "Full errors are in the log.");
        return report.compiled();
    }

    private static final org.slf4j.Logger LOGGER_COMPILE = com.mojang.logging.LogUtils.getLogger();

    private static int packOff(CommandContext<CommandSourceStack> ctx) {
        ShaderPackManager.disable();
        reply(ctx, "Shader pack off");
        return 1;
    }

    private static int packLoad(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        reply(ctx, "Loading " + name + "...");
        ShaderPackManager.select(name, AetherionCommands::chat);
        return 1;
    }

    private static int packSet(CommandContext<CommandSourceStack> ctx) {
        String option = StringArgumentType.getString(ctx, "option");
        String value = StringArgumentType.getString(ctx, "value");
        try {
            ShaderPackManager.setOption(option, value, AetherionCommands::chat);
            reply(ctx, option + " = " + value + ", reloading...");
            return 1;
        } catch (IOException | RuntimeException e) {
            ctx.getSource().sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    /** For messages that arrive after the command returned (background loads). */
    private static void chat(String text) {
        Minecraft.getInstance().gui.getChat().addMessage(Component.literal(text));
    }

    private static void reply(CommandContext<CommandSourceStack> ctx, String text) {
        ctx.getSource().sendSuccess(() -> Component.literal(text), false);
    }

    private static int open(CommandContext<CommandSourceStack> ctx, int radius) {
        ResourceLocation id = ResourceLocationArgument.getId(ctx, "dimension");
        ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, id);
        try {
            DebugViewports.open(dimension, radius);
            ctx.getSource().sendSuccess(() -> Component.literal("Opened viewport into " + id + " (radius " + radius + ")"), false);
            return 1;
        } catch (RuntimeException e) {
            ctx.getSource().sendFailure(Component.literal("Could not open viewport: " + e.getMessage()));
            return 0;
        }
    }

    private static int close(CommandContext<CommandSourceStack> ctx) {
        boolean closed = DebugViewports.close();
        ctx.getSource().sendSuccess(() -> Component.literal(closed ? "Viewport closed" : "No debug viewport open"), false);
        return closed ? 1 : 0;
    }

    private static int contexts(CommandContext<CommandSourceStack> ctx) {
        WorldContextManager manager = WorldContextManager.get();
        if (manager.isDormant()) {
            ctx.getSource().sendSuccess(() -> Component.literal("Aetherion: dormant (no secondary worlds)"), false);
            return 0;
        }
        for (RenderWorldContext context : manager.secondaries()) {
            ctx.getSource().sendSuccess(() -> Component.literal(AetherionDebugOverlay.describe(context)), false);
        }
        return manager.secondaries().size();
    }
}
