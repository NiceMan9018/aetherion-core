package com.NiceMan9018.AetherionCore.aetherion_core.client.gui.options;

import net.minecraft.client.gui.components.Tooltip;
import com.NiceMan9018.AetherionCore.aetherion_core.compat.SupportReport;
import com.NiceMan9018.AetherionCore.aetherion_core.Aetherion_core;
import com.NiceMan9018.AetherionCore.aetherion_core.chunk.TerrainRenderer;
import com.NiceMan9018.AetherionCore.aetherion_core.core.GlCapabilities;
import com.NiceMan9018.AetherionCore.aetherion_core.shader.ShaderPackManager;
import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.annotation.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.UnsupportedGraphicsWarningScreen;
import net.minecraft.client.renderer.GpuWarnlistManager;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.Util;
import net.neoforged.fml.ModList;
import org.lwjgl.glfw.GLFW;

/**
 * Replacement for the vanilla Video Settings screen (8.1 layout): a sidebar of tabs on the left with
 * the backend badge, the options of the chosen tab in the middle (search on top), a pane on the right
 * with a live picture of the world, frame timings and what the hovered option does, and Undo / Apply /
 * Done at the bottom. Edits stay pending until Apply; Apply rebuilds chunks or reloads the shader pack
 * once, and only when a changed option needs it. Also used for a shader pack's own settings (6.1).
 */
public final class AetherionOptionsScreen extends Screen {
    /** Pages that can go out of date while the screen is open, and files dropped on the window (6.2). */
    public interface PageSource {
        List<OptionPage> build();

        /** Checked about once a second. */
        boolean stale();

        /** Files dropped on the window; the pages are rebuilt afterwards. */
        default void drop(List<java.nio.file.Path> paths) {
        }
    }

    private static final int STALE_CHECK_TICKS = 20;

    private static final int PAD = 8;
    private static final int GAP = 6;
    private static final int TITLE_H = 16;
    private static final int BUTTON_W = 72;
    private static final int BUTTON_H = 20;
    private static final int SEARCH_H = 16;
    private static final int ROW_H = 20;
    private static final int SLIDER_ROW_H = 28;
    private static final int HEADER_H = 18;
    private static final int TAB_H_ICON = 24;
    private static final int TAB_H_TEXT = 18;
    private static final int TAB_GAP = 3;
    private static final int DROPDOWN_ROW_H = 14;
    private static final int DROPDOWN_ROWS = 8;
    private static final int STRIP_H = 32;
    /** Below this screen width the right pane is hidden and the description moves under the options. */
    private static final int PANE_MIN_SCREEN_W = 440;

    private static final Component MOD_NAME = Component.translatable("aetherion_core.options.mod_name");
    private static final Component SEARCH_HINT = Component.translatable("aetherion_core.options.search").withStyle(ChatFormatting.DARK_GRAY);
    private static final Component NO_RESULTS = Component.translatable("aetherion_core.options.no_results");
    private static final Component VANILLA_HINT = Component.translatable("aetherion_core.options.vanilla_hint");
    private static final Component UNDO = Component.translatable("aetherion_core.options.undo");
    private static final Component APPLY = Component.translatable("aetherion_core.options.apply");
    private static final Component COPY_REPORT = Component.translatable("aetherion_core.options.copy_report");
    private static final Component COPIED = Component.translatable("aetherion_core.options.copied");
    private static final Component NOTHING_HOVERED = Component.translatable("aetherion_core.options.describe_hint");
    private static final Component SEARCH_SEPARATOR = Component.literal(" › ");
    private static final Component DROPDOWN_ARROW = Component.literal(" ▾");

    private static final Component FABULOUS = Component.translatable("options.graphics.fabulous").withStyle(ChatFormatting.ITALIC);
    private static final Component WARNING_TITLE = Component.translatable("options.graphics.warning.title").withStyle(ChatFormatting.RED);
    private static final Component WARNING_MESSAGE = Component.translatable("options.graphics.warning.message", FABULOUS, FABULOUS);
    private static final Component WARNING_ACCEPT = Component.translatable("options.graphics.warning.accept");
    private static final Component WARNING_CANCEL = Component.translatable("options.graphics.warning.cancel");

    private final Screen parent;
    private List<OptionPage> pages;
    /** Rebuilds the pages when what they list changed (6.2: packs added to the folder), or null. */
    @Nullable
    private final PageSource source;
    private int ticksSinceCheck;
    private final Component header;
    private final Component subheader;
    @Nullable
    private final Component hint;
    /** Runs after Apply/Done wrote the pending values through (the pack screen saves and reloads here). */
    @Nullable
    private final Runnable afterApply;
    /** Pages listed in the sidebar (parent -1), by index into {@link #pages}. */
    private final List<Integer> sidebar = new ArrayList<>();
    private final GpuWarnlistManager gpuWarnings;
    /** The Video Settings screen (badge and big title); false for a pack's settings. */
    private final boolean video;

    private int pageIndex;
    private String searchText = "";
    private EditBox search;
    private FlatButton undoButton;
    private FlatButton applyButton;
    private FlatButton doneButton;
    @Nullable
    private FlatButton reportButton;

    // Layout, recomputed in init().
    private int sideX0;
    private int sideX1;
    private int centerX0;
    private int centerX1;
    private int paneX0;
    private int paneX1;
    private boolean paneShown;
    private int bodyY0;
    private int bodyY1;
    private int rowsY0;
    private int rowsY1;
    private int rowX0;
    private int rowX1;
    private int controlX0;
    private int controlX1;
    private int tabsY0;
    private int tabH;
    private int buttonsY;
    private int headerScale;

    /** Header and row lines currently shown, with their top offset inside the scroll area. */
    private final List<Line> lines = new ArrayList<>();
    private int contentHeight;
    private double scroll;
    private double sideScroll;

    @Nullable
    private OptionEntry<?> dragging;
    @Nullable
    private OptionEntry<?> hovered;
    private int focusedLine = -1;

    /** The open dropdown: its row, its values, the list's rectangle, scroll and highlighted value. */
    @Nullable
    private OptionEntry<?> dropdown;
    private List<?> dropdownValues = List.of();
    private int dropX0;
    private int dropY0;
    private int dropX1;
    private int dropScroll;
    private int dropHighlight = -1;


    private sealed interface Line permits Header, Row {
        int top();

        int height();
    }

    private record Header(Component text, int top) implements Line {
        @Override
        public int height() {
            return HEADER_H;
        }
    }

    private record Row(OptionEntry<?> entry, int top) implements Line {
        @Override
        public int height() {
            return rowHeight(entry);
        }
    }

    public AetherionOptionsScreen(Screen parent) {
        this(parent, Component.translatable("options.videoTitle"), VideoOptionPages.source(net.minecraft.client.Minecraft.getInstance()),
                MOD_NAME, Component.literal(ModList.get().getModContainerById(Aetherion_core.MODID)
                        .map(container -> container.getModInfo().getVersion().toString())
                        .orElse("")), VANILLA_HINT, null);
    }

    private AetherionOptionsScreen(@Nullable Screen parent, Component title, PageSource source, Component header,
                                   Component subheader, @Nullable Component hint, @Nullable Runnable afterApply) {
        this(parent, title, source.build(), source, header, subheader, hint, afterApply, true);
    }

    /** The same screen over other pages (Phase 6.1: a shader pack's settings). */
    public AetherionOptionsScreen(@Nullable Screen parent, Component title, List<OptionPage> pages, Component header,
                                  Component subheader, @Nullable Component hint, @Nullable Runnable afterApply) {
        this(parent, title, pages, null, header, subheader, hint, afterApply, false);
    }

    private AetherionOptionsScreen(@Nullable Screen parent, Component title, List<OptionPage> pages, @Nullable PageSource source,
                                   Component header, Component subheader, @Nullable Component hint, @Nullable Runnable afterApply,
                                   boolean video) {
        super(title);
        this.source = source;
        this.parent = parent;
        this.minecraft = net.minecraft.client.Minecraft.getInstance();
        this.pages = pages;
        this.header = header;
        this.subheader = subheader;
        this.hint = hint;
        this.afterApply = afterApply;
        this.video = video;
        collectSidebar();
        // Mirror VideoSettingsScreen: the Fabulous warning is shown once per visit to this screen.
        this.gpuWarnings = this.minecraft.getGpuWarnlistManager();
        this.gpuWarnings.resetWarnings();
        if (this.minecraft.options.graphicsMode().get() == GraphicsStatus.FABULOUS) {
            this.gpuWarnings.dismissWarning();
        }
    }

    // ------------------------------------------------------------------ layout

    @Override
    protected void init() {
        bodyY0 = PAD + TITLE_H;
        buttonsY = height - PAD - BUTTON_H;
        bodyY1 = buttonsY - GAP;

        sideX0 = PAD;
        sideX1 = PAD + Mth.clamp(width * 22 / 100, 100, 170);
        paneShown = width >= PANE_MIN_SCREEN_W;
        paneX1 = width - PAD;
        paneX0 = paneShown ? paneX1 - Mth.clamp(width * 24 / 100, 110, 180) : paneX1;
        centerX0 = sideX1 + GAP;
        centerX1 = paneShown ? paneX0 - GAP : width - PAD;

        rowsY0 = bodyY0 + 4 + SEARCH_H + 4;
        rowsY1 = bodyY1 - 4 - (paneShown ? 0 : STRIP_H);
        rowX0 = centerX0 + 4;
        rowX1 = centerX1 - 8; // the scrollbar sits right of the rows
        int controlW = Mth.clamp((rowX1 - rowX0) * 42 / 100, 64, 150);
        controlX1 = rowX1 - 4;
        controlX0 = controlX1 - controlW;

        String name = header.getString();
        headerScale = video && font.width(name) * 2 <= sideX1 - sideX0 - 12 ? 2 : 1;
        int headerH = video ? 6 + 9 * headerScale + 4 + 11 + 8 : 32;
        tabsY0 = bodyY0 + headerH;
        boolean icons = sidebar.stream().anyMatch(index -> pages.get(index).icon() != null);
        tabH = icons ? TAB_H_ICON : TAB_H_TEXT;

        search = new EditBox(font, centerX0 + 8, bodyY0 + 4 + (SEARCH_H - 8) / 2, centerX1 - centerX0 - 16, 10, SEARCH_HINT);
        search.setBordered(false);
        search.setMaxLength(64);
        search.setHint(SEARCH_HINT);
        search.setTextColor(Theme.TEXT);
        search.setValue(searchText);
        search.setResponder(text -> {
            searchText = text;
            scroll = 0;
            closeDropdown();
            rebuildLines();
        });
        addRenderableWidget(search);

        addRenderableWidget(new FlatButton(width - PAD - 14, PAD - 2, 14, 14, Component.literal("×"), this::onClose));
        reportButton = null;
        if (video) {
            reportButton = addRenderableWidget(new FlatButton(width - PAD - 14 - GAP - BUTTON_W, PAD - 2, BUTTON_W, 14, COPY_REPORT, () -> {
                SupportReport.copy();
                reportButton.setMessage(COPIED);
            }));
            reportButton.setTooltip(Tooltip.create(Component.translatable("aetherion_core.options.copy_report.about")));
        }

        int total = 3 * BUTTON_W + 2 * GAP;
        int undoX = (centerX0 + centerX1) / 2 - total / 2;
        if (undoX < PAD || undoX + total > width - PAD) {
            undoX = width - PAD - total;
        }
        undoButton = addRenderableWidget(new FlatButton(undoX, buttonsY, BUTTON_W, BUTTON_H, UNDO, this::undoChanges));
        applyButton = addRenderableWidget(new FlatButton(undoX + BUTTON_W + GAP, buttonsY, BUTTON_W, BUTTON_H, APPLY,
                () -> applyChanges(false)));
        doneButton = addRenderableWidget(new FlatButton(undoX + 2 * (BUTTON_W + GAP), buttonsY, BUTTON_W, BUTTON_H,
                CommonComponents.GUI_DONE, () -> applyChanges(true)));

        closeDropdown();
        rebuildLines();
    }

    private static int rowHeight(OptionEntry<?> entry) {
        return entry.control() instanceof OptionControl.Slider<?> ? SLIDER_ROW_H : ROW_H;
    }

    // ------------------------------------------------------------------ self-test

    /**
     * Self-test: clicks option {@code id} as a player would: its tab in the sidebar, then its row
     * (scrolled into view). A dropdown choice id ({@code shader_pack:<name>}) opens the dropdown and
     * clicks that value. Returns false if no such option is on the screen.
     */
    public boolean clickOption(String id) {
        for (int p = 0; p < pages.size(); p++) {
            OptionPage page = pages.get(p);
            OptionEntry<?> direct = page.entries().filter(entry -> entry.id().equals(id)).findFirst().orElse(null);
            OptionEntry<?> owner = direct != null ? direct : page.entries().filter(entry -> choiceIndex(entry, id) >= 0).findFirst().orElse(null);
            if (owner == null) {
                continue;
            }
            openPageAsPlayer(p);
            Line line = lineOf(owner);
            if (line == null) {
                return false;
            }
            scroll = line.top();
            clampScroll();
            mouseClicked(rowX0 + 10, lineY(line) + ROW_H / 2.0, GLFW.GLFW_MOUSE_BUTTON_LEFT);
            if (direct != null) {
                return true;
            }
            // The dropdown is open now: scroll the choice into view and click it.
            int index = choiceIndex(owner, id);
            if (dropdown != owner) {
                return false;
            }
            dropScroll = Mth.clamp(index - DROPDOWN_ROWS / 2, 0, Math.max(0, dropdownValues.size() - DROPDOWN_ROWS));
            mouseClicked(dropX0 + 6, dropY0 + (index - dropScroll) * DROPDOWN_ROW_H + DROPDOWN_ROW_H / 2.0, GLFW.GLFW_MOUSE_BUTTON_LEFT);
            return true;
        }
        return false;
    }

    /** Self-test: whether option {@code id} is on the screen (a row, or a dropdown choice). */
    public boolean hasOption(String id) {
        return OptionPage.find(pages, id).isPresent()
                || pages.stream().flatMap(OptionPage::entries).anyMatch(entry -> choiceIndex(entry, id) >= 0);
    }

    /** Self-test: clicks Copy report; whether the button says so. */
    public boolean clickReport() {
        click(reportButton);
        return reportButton.getMessage() == COPIED;
    }

    /** Self-test: clicks Done. */
    public void clickDone() {
        click(doneButton);
    }

    /** Self-test (8.1): clicks Undo. */
    public void clickUndo() {
        click(undoButton);
    }

    /** Self-test (8.1): clicks Apply. */
    public void clickApply() {
        click(applyButton);
    }

    /** Self-test (8.1): whether Apply can be clicked. */
    public boolean applyActive() {
        return anyDirty();
    }

    /** Self-test (8.1): the sidebar tab titles, top to bottom. */
    public List<String> tabTitles() {
        return sidebar.stream().map(index -> pages.get(index).title().getString()).toList();
    }

    /** Self-test (8.1): the title of the sidebar tab option {@code id} is on, or null. */
    @Nullable
    public String tabOf(String id) {
        for (int p = 0; p < pages.size(); p++) {
            if (pages.get(p).entries().anyMatch(entry -> entry.id().equals(id) || choiceIndex(entry, id) >= 0)) {
                return pages.get(topLevel(p)).title().getString();
            }
        }
        return null;
    }

    /** Self-test (8.1): whether a dropdown list is open. */
    public boolean dropdownOpen() {
        return dropdown != null;
    }

    /** Self-test (8.1): clicks the empty title bar, outside every control. */
    public void clickOutside() {
        mouseClicked(width / 2.0, PAD + 2, GLFW.GLFW_MOUSE_BUTTON_LEFT);
    }

    /** Self-test (8.1): the drawn layout's problems (text or controls outside their area); empty when fine. */
    public List<String> layoutProblems() {
        List<String> problems = new ArrayList<>();
        if (rowX1 - rowX0 < 120) {
            problems.add("option rows only " + (rowX1 - rowX0) + " px wide");
        }
        if (controlX0 - rowX0 - 12 < 40) {
            problems.add("labels get only " + (controlX0 - rowX0 - 12) + " px");
        }
        for (int i = 0; i < sidebar.size(); i++) {
            if (font.width(tabLabel(i)) > tabTextWidth()) {
                problems.add("tab label wider than the tab: " + tabLabel(i).getString());
            }
        }
        for (Line line : lines) {
            if (line instanceof Row row) {
                Component label = fit(row.entry().name(), labelWidth(row.entry()));
                if (font.width(label) > labelWidth(row.entry())) {
                    problems.add("label too wide: " + row.entry().id());
                }
                if (!(row.entry().control() instanceof OptionControl.Slider<?>)) {
                    Component value = fit(controlText(row.entry()), controlX1 - controlX0 - 8);
                    if (font.width(value) > controlX1 - controlX0 - 8) {
                        problems.add("value too wide: " + row.entry().id());
                    }
                }
            }
        }
        if (centerX1 > width - PAD || paneShown && paneX1 > width - PAD || buttonsY + BUTTON_H > height) {
            problems.add("a panel leaves the screen");
        }
        if (doneButton.getX() + doneButton.getWidth() > width - PAD || undoButton.getX() < PAD) {
            problems.add("bottom buttons leave the screen");
        }
        if (reportButton != null && (reportButton.getX() < width / 2 + font.width(title) / 2 || font.width(COPY_REPORT) > BUTTON_W - 4)) {
            problems.add("the report button covers the title, or its text does not fit");
        }
        return problems;
    }

    /** Self-test: whether option {@code id} (a row, or a dropdown choice) has a pending edit. */
    public boolean isPending(String id) {
        for (OptionPage page : pages) {
            for (OptionEntry<?> entry : page.entries().toList()) {
                if (entry.id().equals(id)) {
                    return entry.isDirty();
                }
                int choice = choiceIndex(entry, id);
                if (choice >= 0) {
                    return entry.isDirty() && java.util.Objects.equals(entry.value(), choiceValues(entry).get(choice));
                }
            }
        }
        return false;
    }

    private void click(FlatButton button) {
        mouseClicked(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0, GLFW.GLFW_MOUSE_BUTTON_LEFT);
    }

    /** Opens page {@code p}: its tab in the sidebar if it has one, else directly. */
    private void openPageAsPlayer(int p) {
        int slot = sidebar.indexOf(p);
        if (slot >= 0) {
            sideScroll = 0;
            mouseClicked(sideX0 + 10, tabY(slot) + tabH / 2.0, GLFW.GLFW_MOUSE_BUTTON_LEFT);
        } else {
            showPage(p);
        }
    }

    @Nullable
    private Line lineOf(OptionEntry<?> entry) {
        for (Line line : lines) {
            if (line instanceof Row row && row.entry() == entry) {
                return line;
            }
        }
        return null;
    }

    private static List<?> choiceValues(OptionEntry<?> entry) {
        return entry.control() instanceof OptionControl.Dropdown<?> dropdown ? dropdown.values().get() : List.of();
    }

    @SuppressWarnings("unchecked")
    private static int choiceIndex(OptionEntry<?> entry, String id) {
        if (!(entry.control() instanceof OptionControl.Dropdown<?> dropdown)) {
            return -1;
        }
        List<Object> values = (List<Object>) dropdown.values().get();
        java.util.function.Function<Object, String> name = (java.util.function.Function<Object, String>) (Object) dropdown.choiceId();
        for (int i = 0; i < values.size(); i++) {
            if (name.apply(values.get(i)).equals(id)) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ lines

    private void rebuildLines() {
        lines.clear();
        int top = 0;
        String query = searchText.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            for (OptionGroup group : pages.get(pageIndex).groups()) {
                top = addGroup(group.title(), group.entries(), top);
            }
        } else {
            for (OptionPage page : pages) {
                for (OptionGroup group : page.groups()) {
                    List<OptionEntry<?>> matches = group.entries().stream().filter(entry -> entry.matches(query)).toList();
                    if (!matches.isEmpty()) {
                        Component title = Component.empty().append(page.title()).append(SEARCH_SEPARATOR).append(group.title());
                        top = addGroup(title, matches, top);
                    }
                }
            }
            if (lines.isEmpty()) {
                lines.add(new Header(NO_RESULTS, top));
                top += HEADER_H;
            }
        }
        contentHeight = top + 4;
        focusedLine = -1;
        clampScroll();
    }

    private int addGroup(Component title, List<OptionEntry<?>> entries, int top) {
        lines.add(new Header(title, top));
        top += HEADER_H;
        for (OptionEntry<?> entry : entries) {
            Row row = new Row(entry, top);
            lines.add(row);
            top += row.height();
        }
        return top;
    }

    private void clampScroll() {
        scroll = Mth.clamp(scroll, 0, Math.max(0, contentHeight - (rowsY1 - rowsY0)));
    }

    // ------------------------------------------------------------------ rendering

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (paneShown) {
            // Before the menu blur and the dark overlay are drawn over the world.
            int thumbW = (paneX1 - paneX0 - 8) * (int) minecraft.getWindow().getGuiScale();
            WorldThumbnail.beginScreenFrame(thumbW, thumbW * minecraft.getWindow().getHeight() / Math.max(1, minecraft.getWindow().getWidth()));
        }
        renderBackground(graphics, mouseX, mouseY, partialTick);

        boolean dirty = anyDirty();
        undoButton.active = dirty;
        applyButton.active = dirty;

        // While a dropdown is open, nothing under it reacts to the mouse.
        int mx = dropdown != null ? -1 : mouseX;
        int my = dropdown != null ? -1 : mouseY;

        graphics.drawCenteredString(font, title, (centerX0 + centerX1) / 2, PAD + 2, Theme.TEXT);
        renderSidebar(graphics, mx, my);
        renderCenter(graphics, mx, my);
        if (paneShown) {
            renderPane(graphics);
        } else {
            renderStrip(graphics);
        }
        renderBottomLine(graphics, dirty);

        for (Renderable renderable : renderables) {
            renderable.render(graphics, mx, my, partialTick);
        }
        if (dropdown != null) {
            renderDropdown(graphics, mouseX, mouseY);
        }
    }

    private void panel(GuiGraphics graphics, int x0, int y0, int x1, int y1) {
        graphics.fill(x0, y0, x1, y1, Theme.PANEL);
        graphics.renderOutline(x0, y0, x1 - x0, y1 - y0, Theme.BORDER);
    }

    private void renderSidebar(GuiGraphics graphics, int mouseX, int mouseY) {
        panel(graphics, sideX0, bodyY0, sideX1, bodyY1);
        int x = sideX0 + 6;
        int y = bodyY0 + 6;
        if (video) {
            graphics.pose().pushPose();
            graphics.pose().translate(x, y, 0);
            graphics.pose().scale(headerScale, headerScale, 1);
            graphics.drawString(font, fit(header, (sideX1 - sideX0 - 12) / headerScale), 0, 0, Theme.TEXT, true);
            graphics.pose().popPose();
            y += 9 * headerScale + 4;
            Component badge = Component.literal(backendLabel());
            int badgeColor = backendColor();
            int badgeW = Math.min(font.width(badge) + 8, sideX1 - sideX0 - 12);
            graphics.fill(x, y, x + badgeW, y + 11, (badgeColor & 0x00FFFFFF) | 0x30000000);
            graphics.renderOutline(x, y, badgeW, 11, badgeColor);
            graphics.drawString(font, fit(badge, badgeW - 8), x + 4, y + 2, badgeColor, false);
        } else {
            graphics.drawString(font, fit(header, sideX1 - sideX0 - 12), x, y, Theme.TEXT, false);
            graphics.drawString(font, fit(subheader, sideX1 - sideX0 - 12), x, y + 11, Theme.TEXT_DIM, false);
        }

        boolean searching = !searchText.isBlank();
        int topLevel = topLevel(pageIndex);
        graphics.enableScissor(sideX0 + 1, tabsY0, sideX1 - 1, bodyY1 - 1);
        for (int i = 0; i < sidebar.size(); i++) {
            int tabY = tabY(i);
            if (tabY + tabH < tabsY0 || tabY > bodyY1) {
                continue;
            }
            int tx0 = sideX0 + 4;
            int tx1 = sideX1 - 4;
            boolean selected = !searching && sidebar.get(i) == topLevel;
            boolean hover = mouseY >= tabsY0 && isIn(mouseX, mouseY, tx0, tabY, tx1, tabY + tabH);
            graphics.fill(tx0, tabY, tx1, tabY + tabH, selected ? Theme.TAB_SELECTED : hover ? Theme.TAB_HOVER : Theme.TAB);
            graphics.renderOutline(tx0, tabY, tx1 - tx0, tabH, selected ? Theme.ACCENT : Theme.BORDER);
            OptionPage page = pages.get(sidebar.get(i));
            int textX = tx0 + 6;
            if (page.icon() != null) {
                graphics.renderFakeItem(page.icon(), tx0 + 4, tabY + (tabH - 16) / 2);
                textX = tx0 + 24;
            }
            graphics.drawString(font, tabLabel(i), textX, tabY + (tabH - 8) / 2, selected ? Theme.TEXT : Theme.TEXT_DIM, false);
        }
        graphics.disableScissor();
    }

    private Component tabLabel(int slot) {
        return fit(pages.get(sidebar.get(slot)).title(), tabTextWidth());
    }

    private int tabTextWidth() {
        boolean icons = sidebar.stream().anyMatch(index -> pages.get(index).icon() != null);
        return sideX1 - sideX0 - 8 - (icons ? 24 : 6) - 4;
    }

    private int tabY(int slot) {
        return tabsY0 + slot * (tabH + TAB_GAP) - (int) sideScroll;
    }

    private void renderCenter(GuiGraphics graphics, int mouseX, int mouseY) {
        panel(graphics, centerX0, bodyY0, centerX1, bodyY1);
        // Search field (the EditBox draws the text).
        graphics.fill(centerX0 + 4, bodyY0 + 4, centerX1 - 4, bodyY0 + 4 + SEARCH_H, Theme.TAB);
        graphics.renderOutline(centerX0 + 4, bodyY0 + 4, centerX1 - centerX0 - 8, SEARCH_H,
                getFocused() == search ? Theme.ACCENT : Theme.BORDER);

        graphics.enableScissor(centerX0 + 1, rowsY0, centerX1 - 1, rowsY1);
        int hoveredLine = lineAt(mouseX, mouseY);
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            int y = lineY(line);
            if (y + line.height() < rowsY0 || y > rowsY1) {
                continue;
            }
            if (line instanceof Header h) {
                Component text = fit(h.text(), rowX1 - rowX0 - 8);
                graphics.drawString(font, text, rowX0 + 4, y + 7, Theme.GROUP, false);
                int lineX = rowX0 + 4 + font.width(text) + 6;
                if (lineX < rowX1 - 4) {
                    graphics.fill(lineX, y + 11, rowX1 - 4, y + 12, Theme.BORDER);
                }
            } else if (line instanceof Row row) {
                renderRow(graphics, row.entry(), y, i == hoveredLine || row.entry() == dragging, i == focusedLine);
            }
        }
        graphics.disableScissor();

        int viewHeight = rowsY1 - rowsY0;
        if (contentHeight > viewHeight) {
            int barHeight = Math.max(12, viewHeight * viewHeight / contentHeight);
            int barY = rowsY0 + (int) ((viewHeight - barHeight) * (scroll / (contentHeight - viewHeight)));
            graphics.fill(centerX1 - 5, barY, centerX1 - 3, barY + barHeight, Theme.SCROLLBAR);
        }
    }

    private int labelWidth(OptionEntry<?> entry) {
        if (entry.control() instanceof OptionControl.Slider<?>) {
            return Math.max(10, rowX1 - rowX0 - 12 - font.width(entry.formattedValue()) - 8);
        }
        if (entry.control() instanceof OptionControl.Radio) {
            return rowX1 - rowX0 - 12 - 16;
        }
        return Math.max(10, controlX0 - rowX0 - 12);
    }

    private void renderRow(GuiGraphics graphics, OptionEntry<?> entry, int y, boolean hover, boolean focused) {
        int h = rowHeight(entry);
        if (hover) {
            graphics.fill(rowX0, y, rowX1, y + h, Theme.ROW_HOVER);
        }
        if (entry.isDirty()) {
            graphics.fill(rowX0, y + 2, rowX0 + 2, y + h - 2, Theme.ACCENT);
        }
        if (focused) {
            graphics.renderOutline(rowX0, y, rowX1 - rowX0, h, Theme.ACCENT);
        }
        int labelColor = entry.isDirty() ? Theme.ACCENT : Theme.TEXT;
        Component label = fit(entry.name(), labelWidth(entry));

        if (entry.control() instanceof OptionControl.Slider<?> slider) {
            graphics.drawString(font, label, rowX0 + 6, y + 4, labelColor, false);
            Component value = entry.formattedValue();
            graphics.drawString(font, value, rowX1 - 6 - font.width(value), y + 4, Theme.TEXT_DIM, false);
            int trackX0 = rowX0 + 6;
            int trackX1 = rowX1 - 6;
            int trackY = y + 18;
            float fraction = sliderFraction(entry, slider);
            int knobX = trackX0 + Math.round(fraction * (trackX1 - trackX0 - 4));
            graphics.fill(trackX0, trackY, trackX1, trackY + 4, Theme.TRACK);
            graphics.fill(trackX0, trackY, knobX + 2, trackY + 4, Theme.TEAL);
            graphics.fill(knobX, trackY - 3, knobX + 4, trackY + 7, hover ? Theme.ACCENT : 0xFFD8DEE4);
            return;
        }

        int textY = y + (h - 8) / 2;
        graphics.drawString(font, label, rowX0 + 6, textY, labelColor, false);
        if (entry.control() instanceof OptionControl.Radio) {
            boolean on = (Boolean) entry.value();
            int size = 9;
            int bx = rowX1 - 6 - size;
            int by = y + (h - size) / 2;
            graphics.renderOutline(bx, by, size, size, on ? Theme.ACCENT : Theme.TEXT_DIM);
            if (on) {
                graphics.fill(bx + 2, by + 2, bx + size - 2, by + size - 2, Theme.ACCENT);
            }
            return;
        }
        int by0 = y + 2;
        int by1 = y + h - 2;
        boolean on = entry.control() instanceof OptionControl.Toggle && (Boolean) entry.value();
        graphics.fill(controlX0, by0, controlX1, by1, on ? Theme.BUTTON_ON : hover ? Theme.BUTTON_HOVER : Theme.BUTTON);
        graphics.renderOutline(controlX0, by0, controlX1 - controlX0, by1 - by0,
                on ? Theme.TEAL : dropdown == entry ? Theme.ACCENT : Theme.BORDER);
        Component text = fit(controlText(entry), controlX1 - controlX0 - 8);
        int color = entry.control() instanceof OptionControl.Action || entry.control() instanceof OptionControl.Preset
                || entry.control() instanceof OptionControl.Link ? (hover ? Theme.ACCENT : Theme.TEXT) : Theme.TEXT;
        graphics.drawCenteredString(font, text, (controlX0 + controlX1) / 2, textY, color);
    }

    /** What the button on the right of a row says. */
    private Component controlText(OptionEntry<?> entry) {
        return switch (entry.control()) {
            case OptionControl.Toggle toggle -> (Boolean) entry.value() ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF;
            case OptionControl.Dropdown<?> d -> Component.empty().append(fitPlain(entry.formattedValue(),
                    controlX1 - controlX0 - 8 - font.width(DROPDOWN_ARROW))).append(DROPDOWN_ARROW);
            case OptionControl.Action action -> action.label();
            case OptionControl.Preset preset -> preset.label();
            case OptionControl.Link link -> Component.literal("›");
            default -> entry.formattedValue();
        };
    }

    private void renderPane(GuiGraphics graphics) {
        panel(graphics, paneX0, bodyY0, paneX1, bodyY1);
        int x0 = paneX0 + 4;
        int x1 = paneX1 - 4;
        int w = x1 - x0;
        int y = bodyY0 + 4;
        if (minecraft.level != null && WorldThumbnail.available()) {
            int h = w * minecraft.getWindow().getHeight() / Math.max(1, minecraft.getWindow().getWidth());
            h = Math.min(h, (bodyY1 - bodyY0) / 2);
            graphics.blit(WorldThumbnail.LOCATION, x0, y, w, h, 0.0F, 0.0F, 1, 1, 1, 1);
            graphics.renderOutline(x0 - 1, y - 1, w + 2, h + 2, Theme.BORDER);
            y += h + 5;
        }
        Component timing = Component.translatable("aetherion_core.options.telemetry",
                minecraft.getFps(), String.format(Locale.ROOT, "%.1f", 1000.0 / Math.max(1, minecraft.getFps())));
        graphics.drawString(font, fit(timing, w), x0, y, Theme.TEXT, false);
        y += 11;
        graphics.drawString(font, fit(Component.literal(backendLabel()), w), x0, y, backendColor(), false);
        y += 11;
        String pack = ShaderPackManager.currentName();
        Component packLine = pack == null ? Component.translatable("aetherion_core.options.telemetry.no_pack")
                : Component.translatable("aetherion_core.options.telemetry.pack", ShaderPackManager.displayName(pack));
        graphics.drawString(font, fit(packLine, w), x0, y, Theme.TEXT_DIM, false);
        y += 13;
        graphics.fill(x0, y, x1, y + 1, Theme.BORDER);
        y += 5;
        renderDescription(graphics, x0, y, w, bodyY1 - 4);
    }

    /** Narrow windows: the description in a strip under the options. */
    private void renderStrip(GuiGraphics graphics) {
        int y0 = bodyY1 - 4 - STRIP_H;
        graphics.fill(centerX0 + 4, y0, centerX1 - 4, y0 + 1, Theme.BORDER);
        renderDescription(graphics, centerX0 + 8, y0 + 4, centerX1 - centerX0 - 16, bodyY1 - 4);
    }

    /** The hovered (else focused) option: name, what it does, what it costs, what Apply does. */
    private void renderDescription(GuiGraphics graphics, int x, int y, int width, int bottom) {
        OptionEntry<?> entry = hovered != null ? hovered : focusedEntry();
        if (entry == null) {
            for (FormattedCharSequence line : font.split(NOTHING_HOVERED, width)) {
                if (y + 9 > bottom) {
                    return;
                }
                graphics.drawString(font, line, x, y, Theme.TEXT_DISABLED, false);
                y += 10;
            }
            return;
        }
        List<FormattedCharSequence> out = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        addWrapped(out, colors, entry.name(), width, Theme.ACCENT);
        Component description = entry.description();
        if (description != null) {
            addWrapped(out, colors, description, width, Theme.TEXT_DIM);
        }
        Component cost = entry.cost();
        if (cost != null) {
            addWrapped(out, colors, cost, width, Theme.TEXT);
        }
        Component applies = appliesText(entry);
        if (applies != null) {
            addWrapped(out, colors, applies, width, Theme.GROUP);
        }
        for (int i = 0; i < out.size(); i++) {
            if (y + 9 > bottom) {
                return;
            }
            graphics.drawString(font, out.get(i), x, y, colors.get(i), false);
            y += 10;
        }
    }

    private void addWrapped(List<FormattedCharSequence> out, List<Integer> colors, Component text, int width, int color) {
        if (!out.isEmpty()) {
            out.add(FormattedCharSequence.EMPTY);
            colors.add(color);
        }
        for (FormattedCharSequence line : font.split(text, width)) {
            out.add(line);
            colors.add(color);
        }
    }

    @Nullable
    private static Component appliesText(OptionEntry<?> entry) {
        var flags = entry.flags();
        String key;
        if (entry.control() instanceof OptionControl.Action || entry.control() instanceof OptionControl.Link) {
            return null;
        } else if (entry.control() instanceof OptionControl.Preset) {
            key = "preset";
        } else if (flags.contains(OptionEntry.Flag.LOADS_PACK) || flags.contains(OptionEntry.Flag.RELOAD_PACK)) {
            key = "reload_pack";
        } else if (flags.contains(OptionEntry.Flag.REBUILD_CHUNKS)) {
            key = "rebuild_chunks";
        } else if (flags.contains(OptionEntry.Flag.RELOAD_TEXTURES)) {
            key = "reload_textures";
        } else if (flags.contains(OptionEntry.Flag.APPLY_VIDEO_MODE)) {
            key = "video_mode";
        } else {
            key = "immediate";
        }
        return Component.translatable("aetherion_core.options.applies." + key);
    }

    private void renderBottomLine(GuiGraphics graphics, boolean dirty) {
        int room = undoButton.getX() - GAP - PAD;
        Component text;
        int color;
        if (dirty) {
            long count = pages.stream().flatMap(OptionPage::entries).filter(OptionEntry::isDirty).count();
            text = Component.translatable(count == 1 ? "aetherion_core.options.pending_one" : "aetherion_core.options.pending", count);
            color = Theme.ACCENT;
        } else {
            text = hint;
            color = Theme.TEXT_DISABLED;
        }
        if (text != null && room > 30) {
            graphics.drawString(font, fit(text, room), PAD, buttonsY + (BUTTON_H - 8) / 2, color, false);
        }
    }

    private void renderDropdown(GuiGraphics graphics, int mouseX, int mouseY) {
        int visible = Math.min(DROPDOWN_ROWS, dropdownValues.size());
        int dropY1 = dropY0 + visible * DROPDOWN_ROW_H;
        graphics.flush(); // the rows' batched text first, so none of it lands on top of the list
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 400); // above sliders, icons and buttons
        graphics.fill(dropX0, dropY0, dropX1, dropY1, Theme.DROPDOWN);
        graphics.renderOutline(dropX0 - 1, dropY0 - 1, dropX1 - dropX0 + 2, dropY1 - dropY0 + 2, Theme.ACCENT);
        Object current = dropdown.value();
        for (int i = 0; i < visible; i++) {
            int index = i + dropScroll;
            Object value = dropdownValues.get(index);
            int y = dropY0 + i * DROPDOWN_ROW_H;
            boolean hover = isIn(mouseX, mouseY, dropX0, y, dropX1, y + DROPDOWN_ROW_H) || index == dropHighlight;
            if (hover) {
                graphics.fill(dropX0, y, dropX1, y + DROPDOWN_ROW_H, Theme.ROW_HOVER);
            }
            boolean chosen = java.util.Objects.equals(value, current);
            Component text = fit(dropdown.formatAny(value), dropX1 - dropX0 - 12);
            graphics.drawString(font, text, dropX0 + 6, y + 3, chosen ? Theme.ACCENT : Theme.TEXT, false);
        }
        if (dropdownValues.size() > visible) {
            int listH = dropY1 - dropY0;
            int barH = Math.max(8, listH * visible / dropdownValues.size());
            int barY = dropY0 + (listH - barH) * dropScroll / Math.max(1, dropdownValues.size() - visible);
            graphics.fill(dropX1 - 3, barY, dropX1 - 1, barY + barH, Theme.SCROLLBAR);
        }
        graphics.pose().popPose();
    }

    private String backendLabel() {
        TerrainRenderer terrain = TerrainRenderer.primary();
        GlCapabilities.Tier tier = terrain != null ? terrain.tier() : minecraft.level == null ? GlCapabilities.detect() : null;
        if (tier == null) {
            return Component.translatable("aetherion_core.options.backend.vanilla").getString();
        }
        return Component.translatable(tier == GlCapabilities.Tier.MODERN ? "aetherion_core.option.backend.modern"
                : tier == GlCapabilities.Tier.COMPAT ? "aetherion_core.option.backend.compat"
                : "aetherion_core.options.backend.vanilla").getString();
    }

    private int backendColor() {
        TerrainRenderer terrain = TerrainRenderer.primary();
        GlCapabilities.Tier tier = terrain != null ? terrain.tier() : minecraft.level == null ? GlCapabilities.detect() : null;
        return tier == GlCapabilities.Tier.MODERN ? Theme.ACCENT : tier == GlCapabilities.Tier.COMPAT ? Theme.BADGE_COMPAT : Theme.TEXT_DIM;
    }

    // ------------------------------------------------------------------ pages

    private void collectSidebar() {
        sidebar.clear();
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i).parent() < 0) {
                sidebar.add(i);
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (source != null && ++ticksSinceCheck >= STALE_CHECK_TICKS) {
            ticksSinceCheck = 0;
            if (source.stale()) {
                refreshPages();
            }
        }
    }

    @Override
    public void onFilesDrop(List<java.nio.file.Path> paths) {
        if (source != null) {
            source.drop(paths);
            refreshPages();
        }
    }

    /** New pages from the source; pending edits move to the new rows (by id), the page and search stay. */
    private void refreshPages() {
        List<OptionPage> fresh = source.build();
        java.util.Map<String, OptionEntry<?>> old = new java.util.HashMap<>();
        pages.forEach(page -> page.entries().forEach(entry -> old.putIfAbsent(entry.id(), entry)));
        fresh.forEach(page -> page.entries().forEach(entry -> {
            OptionEntry<?> before = old.get(entry.id());
            if (before != null) {
                entry.carryPendingFrom(before);
            }
        }));
        pages = fresh;
        collectSidebar();
        pageIndex = Math.min(pageIndex, pages.size() - 1);
        dragging = null;
        hovered = null;
        closeDropdown();
        rebuildLines();
    }

    /** Opens page {@code index} (sidebar, links and Back rows). */
    private void showPage(int index) {
        pageIndex = index;
        scroll = 0;
        closeDropdown();
        search.setValue("");   // the responder rebuilds the lines
        rebuildLines();
    }

    /** The sidebar page a page is reached from (itself for sidebar pages). */
    private int topLevel(int index) {
        int page = index;
        for (int guard = 0; guard < pages.size() && pages.get(page).parent() >= 0; guard++) {
            page = pages.get(page).parent();
        }
        return page;
    }

    /** {@code text} cut to {@code width} with an ellipsis (names can be long; the style is kept). */
    private Component fit(Component text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        return Component.literal(fitString(text.getString(), width)).withStyle(text.getStyle());
    }

    private Component fitPlain(Component text, int width) {
        return font.width(text) <= width ? text : Component.literal(fitString(text.getString(), width));
    }

    private String fitString(String text, int width) {
        String ellipsis = "…";
        return font.plainSubstrByWidth(text, Math.max(0, width - font.width(ellipsis))) + ellipsis;
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (dropdown != null) {
            int index = dropdownIndexAt(mouseX, mouseY);
            if (index >= 0) {
                chooseFromDropdown(index);
            } else {
                closeDropdown(); // a click outside closes the list and does nothing else
            }
            return true;
        }
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (isIn(mouseX, mouseY, centerX0 + 4, bodyY0 + 4, centerX1 - 4, bodyY0 + 4 + SEARCH_H)) {
            setFocused(search);
            return true;
        }
        setFocused(null);

        if (mouseY >= tabsY0 && mouseY < bodyY1) {
            for (int i = 0; i < sidebar.size(); i++) {
                int tabY = tabY(i);
                if (isIn(mouseX, mouseY, sideX0 + 4, tabY, sideX1 - 4, tabY + tabH)) {
                    showPage(sidebar.get(i));
                    playClick();
                    return true;
                }
            }
        }

        int index = lineAt(mouseX, mouseY);
        if (index >= 0 && lines.get(index) instanceof Row row) {
            focusedLine = index;
            OptionEntry<?> entry = row.entry();
            if (entry.control() instanceof OptionControl.Slider<?>) {
                if (mouseY >= lineY(row) + 12) {
                    dragging = entry;
                    dragSlider(entry, mouseX);
                }
                return true;
            }
            activate(entry, button == GLFW.GLFW_MOUSE_BUTTON_RIGHT || hasShiftDown());
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging != null) {
            dragSlider(dragging, mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging != null) {
            dragging = null;
            playClick();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (dropdown != null) {
            if (dropdownIndexAt(mouseX, mouseY) >= 0) {
                dropScroll = Mth.clamp(dropScroll - (int) Math.signum(scrollY), 0, Math.max(0, dropdownValues.size() - DROPDOWN_ROWS));
            }
            return true;
        }
        if (isIn(mouseX, mouseY, sideX0, tabsY0, sideX1, bodyY1)) {
            int total = sidebar.size() * (tabH + TAB_GAP);
            sideScroll = Mth.clamp(sideScroll - scrollY * (tabH + TAB_GAP), 0, Math.max(0, total - (bodyY1 - tabsY0 - 4)));
            return true;
        }
        if (!isIn(mouseX, mouseY, centerX0, rowsY0, centerX1, rowsY1)) {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }
        int index = lineAt(mouseX, mouseY);
        if (hasShiftDown() && index >= 0 && lines.get(index) instanceof Row row
                && row.entry().control() instanceof OptionControl.Slider<?>) {
            stepSlider(row.entry(), (int) Math.signum(scrollY));
            return true;
        }
        scroll -= scrollY * ROW_H * 2;
        clampScroll();
        return true;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        super.mouseMoved(mouseX, mouseY);
        if (dropdown != null) {
            int index = dropdownIndexAt(mouseX, mouseY);
            if (index >= 0) {
                dropHighlight = index;
            }
            return;
        }
        int index = lineAt(mouseX, mouseY);
        hovered = index >= 0 && lines.get(index) instanceof Row row ? row.entry() : null;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (dropdown != null) {
            switch (keyCode) {
                case GLFW.GLFW_KEY_ESCAPE -> closeDropdown();
                case GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN -> {
                    dropHighlight = Mth.clamp(dropHighlight + (keyCode == GLFW.GLFW_KEY_UP ? -1 : 1), 0, dropdownValues.size() - 1);
                    if (dropHighlight < dropScroll) {
                        dropScroll = dropHighlight;
                    } else if (dropHighlight >= dropScroll + DROPDOWN_ROWS) {
                        dropScroll = dropHighlight - DROPDOWN_ROWS + 1;
                    }
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_SPACE -> {
                    if (dropHighlight >= 0) {
                        chooseFromDropdown(dropHighlight);
                    } else {
                        closeDropdown();
                    }
                }
                default -> {
                }
            }
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_F && hasControlDown()) {
            setFocused(search);
            return true;
        }
        if (getFocused() == search && keyCode != GLFW.GLFW_KEY_ESCAPE) {
            if (keyCode == GLFW.GLFW_KEY_DOWN || keyCode == GLFW.GLFW_KEY_ENTER) {
                setFocused(null);
                moveFocus(1);
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        switch (keyCode) {
            case GLFW.GLFW_KEY_UP -> {
                moveFocus(-1);
                return true;
            }
            case GLFW.GLFW_KEY_DOWN -> {
                moveFocus(1);
                return true;
            }
            case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_SPACE -> {
                OptionEntry<?> entry = focusedEntry();
                if (entry != null) {
                    boolean back = keyCode == GLFW.GLFW_KEY_LEFT;
                    boolean arrow = keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_RIGHT;
                    if (entry.control() instanceof OptionControl.Slider<?>) {
                        if (arrow) {
                            stepSlider(entry, back ? -1 : 1);
                        }
                    } else if (entry.control() instanceof OptionControl.Dropdown<?> && arrow) {
                        stepDropdown(entry, back);
                    } else {
                        activate(entry, back);
                    }
                    return true;
                }
            }
            default -> {
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void moveFocus(int direction) {
        int index = focusedLine;
        do {
            index += direction;
        } while (index >= 0 && index < lines.size() && !(lines.get(index) instanceof Row));
        if (index < 0 || index >= lines.size()) {
            return;
        }
        focusedLine = index;
        Line line = lines.get(index);
        int viewHeight = rowsY1 - rowsY0;
        if (line.top() < scroll) {
            scroll = line.top();
        } else if (line.top() + line.height() > scroll + viewHeight) {
            scroll = line.top() + line.height() - viewHeight;
        }
        clampScroll();
    }

    @Nullable
    private OptionEntry<?> focusedEntry() {
        return focusedLine >= 0 && focusedLine < lines.size() && lines.get(focusedLine) instanceof Row row ? row.entry() : null;
    }

    // ------------------------------------------------------------------ dropdown

    private void openDropdown(OptionEntry<?> entry) {
        Line line = lineOf(entry);
        if (line == null) {
            return;
        }
        dropdown = entry;
        dropdownValues = choiceValues(entry);
        int widest = 0;
        for (Object value : dropdownValues) {
            widest = Math.max(widest, font.width(entry.formatAny(value)));
        }
        int w = Mth.clamp(widest + 16, controlX1 - controlX0, centerX1 - centerX0 - 8);
        dropX1 = controlX1;
        dropX0 = Math.max(centerX0 + 4, dropX1 - w);
        int visible = Math.min(DROPDOWN_ROWS, dropdownValues.size());
        int listH = visible * DROPDOWN_ROW_H;
        int rowY = lineY(line);
        dropY0 = rowY + rowHeight(entry) - 1;
        if (dropY0 + listH > bodyY1 && rowY - listH + 1 >= bodyY0) {
            dropY0 = rowY - listH + 1; // no room below: open upwards
        }
        int current = dropdownValues.indexOf(entry.value());
        dropHighlight = current;
        dropScroll = Mth.clamp(current - DROPDOWN_ROWS / 2, 0, Math.max(0, dropdownValues.size() - DROPDOWN_ROWS));
    }

    private void closeDropdown() {
        dropdown = null;
        dropdownValues = List.of();
        dropHighlight = -1;
    }

    private int dropdownIndexAt(double mouseX, double mouseY) {
        if (dropdown == null || mouseX < dropX0 || mouseX >= dropX1 || mouseY < dropY0) {
            return -1;
        }
        int i = (int) ((mouseY - dropY0) / DROPDOWN_ROW_H);
        int visible = Math.min(DROPDOWN_ROWS, dropdownValues.size());
        return i < visible ? i + dropScroll : -1;
    }

    @SuppressWarnings("unchecked")
    private void chooseFromDropdown(int index) {
        OptionEntry<Object> entry = (OptionEntry<Object>) dropdown;
        Object value = dropdownValues.get(index);
        closeDropdown();
        entry.setPending(value);
        playClick();
    }

    @SuppressWarnings("unchecked")
    private void stepDropdown(OptionEntry<?> entry, boolean back) {
        List<Object> values = (List<Object>) choiceValues(entry);
        if (values.isEmpty()) {
            return;
        }
        int index = values.indexOf(entry.value());
        ((OptionEntry<Object>) entry).setPending(values.get(Math.floorMod(index + (back ? -1 : 1), values.size())));
        playClick();
    }

    // ------------------------------------------------------------------ editing

    @SuppressWarnings("unchecked")
    private void activate(OptionEntry<?> entry, boolean reverse) {
        switch (entry.control()) {
            case OptionControl.Toggle toggle -> {
                OptionEntry<Boolean> bool = (OptionEntry<Boolean>) entry;
                bool.setPending(!bool.value());
            }
            case OptionControl.Cycle<?> cycle -> cycleStep((OptionEntry<Object>) entry, (OptionControl.Cycle<Object>) cycle, reverse);
            case OptionControl.Radio radio -> choose((OptionEntry<Boolean>) entry, radio);
            case OptionControl.Action action -> action.action().run();
            case OptionControl.Link link -> showPage(link.page());
            case OptionControl.Dropdown<?> d -> {
                if (dropdown == entry) {
                    closeDropdown();
                } else {
                    openDropdown(entry);
                }
            }
            case OptionControl.Preset preset -> applyPreset(preset);
            case OptionControl.Slider<?> slider -> {
                return;
            }
        }
        playClick();
    }

    /** Sets each preset value as a pending edit of the option with that id (options not shown are skipped). */
    private void applyPreset(OptionControl.Preset preset) {
        preset.values().get().forEach((id, value) -> OptionPage.find(pages, id).ifPresent(entry -> entry.setPendingObject(value)));
    }

    /** Radio rows: this one pending-true, the rest of its group pending-false (a row already live ends up clean). */
    @SuppressWarnings("unchecked")
    private void choose(OptionEntry<Boolean> chosen, OptionControl.Radio radio) {
        for (OptionPage page : pages) {
            page.entries()
                    .filter(entry -> entry.control() instanceof OptionControl.Radio other && other.group().equals(radio.group()))
                    .forEach(entry -> ((OptionEntry<Boolean>) entry).setPending(entry == chosen));
        }
    }

    private static <T> void cycleStep(OptionEntry<T> entry, OptionControl.Cycle<T> cycle, boolean reverse) {
        entry.setPending(cycle.step(entry.value(), reverse));
    }

    @SuppressWarnings("unchecked")
    private void dragSlider(OptionEntry<?> entry, double mouseX) {
        int trackX0 = rowX0 + 6;
        int trackX1 = rowX1 - 6;
        double fraction = (mouseX - trackX0 - 2) / Math.max(1, trackX1 - trackX0 - 4);
        setSliderFraction((OptionEntry<Object>) entry, (OptionControl.Slider<Object>) entry.control(), fraction);
    }

    private static <T> void setSliderFraction(OptionEntry<T> entry, OptionControl.Slider<T> slider, double fraction) {
        entry.setPending(slider.valueAtFraction(fraction));
    }

    @SuppressWarnings("unchecked")
    private void stepSlider(OptionEntry<?> entry, int delta) {
        if (delta == 0) {
            return;
        }
        stepSliderTyped((OptionEntry<Object>) entry, (OptionControl.Slider<Object>) entry.control(), delta);
    }

    private static <T> void stepSliderTyped(OptionEntry<T> entry, OptionControl.Slider<T> slider, int delta) {
        entry.setPending(slider.valueAt(slider.position(entry.value()) + delta));
    }

    @SuppressWarnings("unchecked")
    private static float sliderFraction(OptionEntry<?> entry, OptionControl.Slider<?> slider) {
        return ((OptionControl.Slider<Object>) slider).fraction(entry.value());
    }

    private boolean anyDirty() {
        for (OptionPage page : pages) {
            for (OptionGroup group : page.groups()) {
                for (OptionEntry<?> entry : group.entries()) {
                    if (entry.isDirty()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void undoChanges() {
        closeDropdown();
        pages.forEach(page -> page.entries().forEach(OptionEntry::reset));
    }

    /**
     * Applies every pending change, then optionally closes. Fabulous on a warned GPU asks first.
     * Chunks are rebuilt and the pack reloaded at most once each, after all values are written; the
     * pack choice is written last, so a pack chosen together with new shadow limits loads with them.
     */
    private void applyChanges(boolean closeAfter) {
        if (needsFabulousConfirmation()) {
            showFabulousWarning(closeAfter);
            return;
        }
        closeDropdown();
        java.util.EnumSet<OptionEntry.Flag> changed = java.util.EnumSet.noneOf(OptionEntry.Flag.class);
        boolean any = false;
        List<OptionEntry<?>> all = pages.stream().flatMap(OptionPage::entries).toList();
        for (boolean packChoice : new boolean[]{false, true}) {
            for (OptionEntry<?> entry : all) {
                if (entry.flags().contains(OptionEntry.Flag.LOADS_PACK) == packChoice && entry.apply()) {
                    any = true;
                    changed.addAll(entry.flags());
                }
            }
        }
        if (changed.contains(OptionEntry.Flag.APPLY_VIDEO_MODE)) {
            minecraft.getWindow().changeFullscreenVideoMode();
        }
        if (changed.contains(OptionEntry.Flag.RELOAD_TEXTURES)) {
            minecraft.updateMaxMipLevel(minecraft.options.mipmapLevels().get());
            minecraft.delayTextureReload();
        }
        if (changed.contains(OptionEntry.Flag.REBUILD_CHUNKS)) {
            minecraft.levelRenderer.allChanged();
        }
        if (changed.contains(OptionEntry.Flag.RELOAD_PACK) && !changed.contains(OptionEntry.Flag.LOADS_PACK)) {
            String pack = ShaderPackManager.currentName();
            if (pack != null) {
                ShaderPackManager.select(pack, message -> net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(
                        minecraft.getToasts(), net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                        Component.translatable("aetherion_core.options.page.shaders"), Component.literal(message)));
            }
        }
        minecraft.options.save();
        if (afterApply != null && any) {
            afterApply.run();
        }
        if (closeAfter) {
            onClose();
        }
    }

    private boolean needsFabulousConfirmation() {
        return OptionPage.find(pages, VideoOptionPages.GRAPHICS_ID)
                .filter(OptionEntry::isDirty)
                .filter(entry -> entry.value() == GraphicsStatus.FABULOUS)
                .isPresent() && gpuWarnings.willShowWarning();
    }

    private void showFabulousWarning(boolean closeAfter) {
        List<Component> message = new ArrayList<>(List.of(WARNING_MESSAGE, CommonComponents.NEW_LINE));
        addWarning(message, "options.graphics.warning.renderer", gpuWarnings.getRendererWarnings());
        addWarning(message, "options.graphics.warning.vendor", gpuWarnings.getVendorWarnings());
        addWarning(message, "options.graphics.warning.version", gpuWarnings.getVersionWarnings());

        ImmutableList<UnsupportedGraphicsWarningScreen.ButtonOption> buttons = ImmutableList.of(
                new UnsupportedGraphicsWarningScreen.ButtonOption(WARNING_ACCEPT, button -> {
                    gpuWarnings.dismissWarning();
                    minecraft.setScreen(this);
                    applyChanges(closeAfter);
                }),
                new UnsupportedGraphicsWarningScreen.ButtonOption(WARNING_CANCEL, button -> {
                    gpuWarnings.dismissWarningAndSkipFabulous();
                    OptionPage.find(pages, VideoOptionPages.GRAPHICS_ID).ifPresent(OptionEntry::reset);
                    minecraft.setScreen(this);
                }));
        // The constructor is protected; an anonymous subclass is the supported way to reach it.
        minecraft.setScreen(new UnsupportedGraphicsWarningScreen(WARNING_TITLE, message, buttons) {
        });
    }

    private static void addWarning(List<Component> message, String key, @Nullable String detail) {
        if (detail != null) {
            message.add(CommonComponents.NEW_LINE);
            message.add(Component.translatable(key, detail).withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public void onClose() {
        if (dropdown != null) {
            closeDropdown(); // Esc closes the open list first
            return;
        }
        minecraft.setScreen(parent);
    }

    @Override
    public void removed() {
        WorldThumbnail.release();
        super.removed();
    }

    // ------------------------------------------------------------------ helpers

    private int lineY(Line line) {
        return rowsY0 + line.top() - (int) scroll;
    }

    private int lineAt(double mouseX, double mouseY) {
        if (!isIn(mouseX, mouseY, rowX0, rowsY0, rowX1, rowsY1)) {
            return -1;
        }
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            int y = lineY(line);
            if (mouseY >= y && mouseY < y + line.height()) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isIn(double x, double y, int x0, int y0, int x1, int y1) {
        return x >= x0 && x < x1 && y >= y0 && y < y1;
    }

    private void playClick() {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }
}
