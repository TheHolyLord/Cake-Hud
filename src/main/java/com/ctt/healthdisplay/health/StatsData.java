package com.ctt.healthdisplay.health;

import com.ctt.healthdisplay.client.ViewStatsLabels;
import com.ctt.healthdisplay.network.ViewStatsModePayload;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.ChatFormatting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class StatsData {

    private final List<Component> lines = new ArrayList<>();
    private final List<Component> pendingLines = new ArrayList<>();
    private final ViewStatsLabels mapLabels = new ViewStatsLabels();
    private List<Component> liveLines = List.of();
    private boolean hasLiveSnapshot;
    private boolean serverViewStats;
    private boolean capturing = false;
    private boolean snowballCapture;
    private boolean hideCapture;
    private long autoQueryTime;
    private boolean hasData = false;
    private boolean everReceived = false;
    private boolean gameNotStarted = false;
    private long captureStartTime;

    private int redHearts = 0;
    private int soulHearts = 0;
    private int blackHearts = 0;
    private int blueHearts = 0;
    private boolean hasHeartData = false;
    /** CrackedHearts 原始分数：正数代表碎心，负数代表粉心。 */
    private int crackedHeartsScore = 0;
    // 最后一次 capture 成功（"Game time" 收到）的挂钟时间，用作 fallback 数据过期判定。
    // 0 = 本 session 从未成功过；"无法触发"收到时也会归零。
    private long lastCaptureCompleteTimeMs = 0;

    private static final long CAPTURE_TIMEOUT_MS = 3000;
    private static final TextColor COLOR_RED = TextColor.fromLegacyFormat(ChatFormatting.RED);
    private static final TextColor COLOR_YELLOW = TextColor.fromLegacyFormat(ChatFormatting.YELLOW);
    private static final TextColor COLOR_BLACK = TextColor.fromLegacyFormat(ChatFormatting.BLACK);
    private static final TextColor COLOR_BLUE = TextColor.fromLegacyFormat(ChatFormatting.BLUE);
    private static final TextColor COLOR_DARK_RED = TextColor.fromLegacyFormat(ChatFormatting.DARK_RED);
    private static final TextColor COLOR_LIGHT_PURPLE = TextColor.fromLegacyFormat(ChatFormatting.LIGHT_PURPLE);
    private static final Pattern HEART_LINE_PATTERN = Pattern.compile("^(\\d+)\u2764$");
    /** 碎心行：数字 + U+E026 碎心图标（datapack view_stats 与服务端 builder 同款字形）。 */
    private static final Pattern CRACKED_LINE_PATTERN = Pattern.compile("^(-?\\d+)\uE026$");

    /** Cake Team Towers 癫狂状态在 datapack / 服务端 builder 中的 translate key。 */
    private static final String BERSERK_TRANSLATE_KEY = "Berserk";
    /** 中文资源包对 {@link #BERSERK_TRANSLATE_KEY} 的本地化（无资源包时不会命中）。 */
    private static final String BERSERK_ZH_PLAIN = "\u7656\u72c2";

    public void markAutoTriggered() {
        autoQueryTime = System.currentTimeMillis();
    }

    public void handleViewStatsAction(byte action) {
        switch (action) {
            case ViewStatsModePayload.ENABLE -> serverViewStats = true;
            case ViewStatsModePayload.AUTOMATIC_QUERY -> markAutoTriggered();
            case ViewStatsModePayload.BEGIN_SNOWBALL_QUERY -> beginCapture(true, true, System.currentTimeMillis());
            case ViewStatsModePayload.FINISH_SNOWBALL_QUERY -> {
                if (isCapturing() && snowballCapture) finishCapture(System.currentTimeMillis());
            }
        }
    }

    public boolean usesServerViewStats() { return serverViewStats; }

    public void reset() {
        publishLiveSnapshot(0, 0, 0, 0, 0, List.of());
        endCapture();
        mapLabels.clear();
        liveLines = List.of();
        hasLiveSnapshot = false;
        serverViewStats = false;
        everReceived = false;
        gameNotStarted = false;
        autoQueryTime = 0;
        hideCapture = false;
    }

    private static boolean hasKey(Component text, String key) {
        if (text.getContents() instanceof TranslatableContents translated && key.equals(translated.getKey())) {
            return true;
        }
        for (Component sibling : text.getSiblings()) {
            if (hasKey(sibling, key)) return true;
        }
        return false;
    }

    /**
     * Process a game message. Returns true if the message should be hidden from chat.
     */
    public boolean processMessage(Component message, boolean overlay) {
        if (overlay) return false;
        String raw = message.getString();

        long now = System.currentTimeMillis();
        boolean automatic = autoQueryTime != 0 && now - autoQueryTime <= CAPTURE_TIMEOUT_MS;
        isCapturing(); // 丢弃超时的半份结果。

        if (!serverViewStats && !hasLiveSnapshot
                && (raw.contains("无法触发") || raw.contains("cannot trigger") || raw.contains("Can't trigger"))) {
            publishLiveSnapshot(0, 0, 0, 0, 0, List.of());
            endCapture();
            autoQueryTime = 0;
            return automatic;
        }

        if ((raw.contains("已触发") || raw.contains("Triggered")) && raw.contains("ViewStats")) {
            return automatic;
        }

        if (hasKey(message, "Misc_View_Stats_1") || raw.contains("Your Stats") || raw.contains("统计信息")) {
            beginCapture(automatic, false, now);
            return hideCapture;
        }

        if (!capturing) return false;
        if (snowballCapture) {
            boolean statLine = message.visit((style, text) -> {
                if (style.getHoverEvent() instanceof HoverEvent.ShowText hint
                        && hint.value().getContents() instanceof TranslatableContents translation) {
                    return Optional.of(translation.getKey().startsWith(
                            "Gamemodes_Cake_Team_Tower_Function_Gamemodes_Snowball_Civilization_Sc__"));
                }
                return Optional.<Boolean>empty();
            }, Style.EMPTY).orElse(false);
            if (statLine && pendingLines.size() < 256) pendingLines.add(message);
            return statLine;
        }

        if (hasKey(message, "Misc_View_Stats_2") || raw.contains("Hover over") || raw.contains("查看完整")) {
            return hideCapture;
        }

        if (hasKey(message, "Misc_View_Stats_78") || raw.contains("Game time") || raw.contains("游戏时间")) {
            boolean hide = hideCapture;
            finishCapture(now);
            return hide;
        }

        if (!raw.isBlank() && pendingLines.size() < 256) pendingLines.add(message);
        return hideCapture;
    }

    private void beginCapture(boolean hide, boolean snowball, long now) {
        capturing = true;
        snowballCapture = snowball;
        captureStartTime = now;
        pendingLines.clear();
        hideCapture = hide;
        autoQueryTime = 0;
    }

    private void finishCapture(long now) {
        if (serverViewStats) mapLabels.update(pendingLines);
        if (hasLiveSnapshot) {
            if (serverViewStats) refreshLiveLines();
            endCapture();
            return;
        }
        lines.clear();
        redHearts = soulHearts = blackHearts = blueHearts = crackedHeartsScore = 0;
        for (Component row : pendingLines) {
            lines.add(serverViewStats ? row : StatStatus.normalize(row));
            tryParseHeartLine(row);
            tryParseCrackedLine(row);
        }
        endCapture();
        gameNotStarted = false;
        hasData = !lines.isEmpty();
        everReceived |= hasData;
        hasHeartData = redHearts > 0 || soulHearts > 0 || blackHearts > 0 || blueHearts > 0;
        lastCaptureCompleteTimeMs = now;
    }

    private void endCapture() {
        pendingLines.clear();
        capturing = false;
        snowballCapture = false;
        hideCapture = false;
    }

    private void refreshLiveLines() {
        lines.clear();
        for (Component row : liveLines) lines.add(serverViewStats ? mapLabels.apply(row) : row);
    }

    private void tryParseHeartLine(Component message) {
        String raw = message.getString().trim();
        Matcher m = HEART_LINE_PATTERN.matcher(raw);
        if (!m.matches()) return;

        int value;
        try {
            value = Integer.parseInt(m.group(1));
        } catch (NumberFormatException ignored) {
            return;
        }

        final TextColor[] foundColor = {null};
        message.visit((style, text) -> {
            if (foundColor[0] == null && style.getColor() != null && !text.isBlank()) {
                foundColor[0] = style.getColor();
            }
            return Optional.empty();
        }, Style.EMPTY);

        if (foundColor[0] == null) return;

        if (foundColor[0].equals(COLOR_RED)) {
            redHearts = value;
        } else if (foundColor[0].equals(COLOR_YELLOW)) {
            soulHearts = value;
        } else if (foundColor[0].equals(COLOR_BLACK)) {
            blackHearts = value;
        } else if (foundColor[0].equals(COLOR_BLUE)) {
            blueHearts = value;
        }
    }

    /** 解析 CrackedHearts 行：深红正数是碎心，浅紫负数是粉心。 */
    private void tryParseCrackedLine(Component message) {
        Integer cracked = heartAmountFromLine(message, COLOR_DARK_RED);
        if (cracked != null) {
            crackedHeartsScore = cracked;
            return;
        }
        Integer pink = heartAmountFromLine(message, COLOR_LIGHT_PURPLE);
        if (pink != null) crackedHeartsScore = -pink;
    }

    private static Integer heartAmountFromLine(Component line, TextColor expectedColor) {
        if (line == null) return null;
        Matcher m = CRACKED_LINE_PATTERN.matcher(line.getString().trim());
        if (!m.matches()) return null;
        final TextColor[] foundColor = {null};
        line.visit((style, text) -> {
            if (foundColor[0] == null && style.getColor() != null && !text.isBlank()) {
                foundColor[0] = style.getColor();
            }
            return Optional.empty();
        }, Style.EMPTY);
        if (!expectedColor.equals(foundColor[0])) return null;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 当前 capture / 服务端 snapshot 中的 CrackedHearts 原始分数；负数代表粉心。 */
    public int getCrackedHeartsScore() { return crackedHeartsScore; }

    public List<Component> getLines() {
        return Collections.unmodifiableList(lines);
    }

    public boolean hasData() { return hasData; }
    public boolean isCapturing() {
        if (capturing && System.currentTimeMillis() - captureStartTime > CAPTURE_TIMEOUT_MS) {
            capturing = false;
            pendingLines.clear();
            hideCapture = false;
        }
        return capturing;
    }
    public boolean hasEverReceived() { return everReceived; }
    public boolean isGameNotStarted() { return gameNotStarted; }

    public boolean hasHeartData() { return hasHeartData; }
    public long getLastCaptureCompleteTimeMs() { return lastCaptureCompleteTimeMs; }
    public int getRedHearts() { return redHearts; }
    public int getSoulHearts() { return soulHearts; }
    public int getBlackHearts() { return blackHearts; }
    public int getBlueHearts() { return blueHearts; }

    /**
     * 当前属性面板是否包含癫狂（Berserk）状态行。
     *
     * <p>服务端 push 与聊天 capture 两条路径都会在癫狂时输出
     * {@code Component.translatable("Berserk").getString()}（客户端汉化后为「癫狂」）。
     * 检测顺序：翻译键 {@link #BERSERK_TRANSLATE_KEY} → 本地化纯文本
     *（{@code 癫狂} / {@code Berserk}）。
     *
     * @return {@code hasData()} 且任一行匹配癫狂标记
     */
    public boolean isBerserkActive() {
        if (!hasData) return false;
        for (Component line : lines) {
            if (lineContainsBerserk(line)) return true;
        }
        return false;
    }

    private static boolean lineContainsBerserk(Component text) {
        if (text == null) return false;
        if (text.getContents() instanceof TranslatableContents ttc
                && (StatStatus.fromKey(ttc.getKey()) == StatStatus.BERSERK
                    || ttc.getKey().equals("ctt-health-display.stat.status_override.Berserk"))) {
            return true;
        }
        AtomicBoolean hit = new AtomicBoolean(false);
        text.visit((style, string) -> {
            if (string == null || string.isBlank()) return Optional.empty();
            String t = string.trim();
            if (BERSERK_ZH_PLAIN.equals(t) || BERSERK_TRANSLATE_KEY.equalsIgnoreCase(t)) {
                hit.set(true);
            }
            return Optional.empty();
        }, Style.EMPTY);
        if (hit.get()) return true;
        String plain = text.getString().trim();
        if (BERSERK_TRANSLATE_KEY.equalsIgnoreCase(plain) || BERSERK_ZH_PLAIN.equals(plain)) {
            return true;
        }
        for (Component sibling : text.getSiblings()) {
            if (lineContainsBerserk(sibling)) return true;
        }
        return false;
    }

    /**
     * v8.4.0 · 服务端 {@code PlayerStatsPushBroadcaster} 推送入口。
     *
     * <p>把服务端构造好的 {@link com.ctt.healthdisplay.network.PlayerStatsPayload} 字段直接
     * 更新面板数值和四色心。地图支持 {@code /trigger ViewStats} 时，
     * 聊天查询仅补充属性名称，进行中的查询不受推送影响。
     *
     * <h2>语义对齐</h2>
     * <ul>
     *   <li>{@code lines.isEmpty()} = 服务端读出"非 CTT 地图 / 玩家未加入世界"
     *       → 设 {@code hasData=false}，HUD 显示"暂无属性数据"hint
     *       （与 chat 解析时的 isGameNotStarted 语义一致）。</li>
     *   <li>{@code lines.nonEmpty()} → 设 {@code hasData=true}、{@code everReceived=true}、
     *       {@code hasHeartData} = 四心之中任一 ≥1、{@code gameNotStarted=false}。</li>
     *   <li>{@code lastCaptureCompleteTimeMs} = 当前挂钟，让"癫狂 fallback"
     *       （{@link com.ctt.healthdisplay.health.HealthData#hasStatsFallback}）
     *       继续工作 —— 服务端推 = 一次成功的 ViewStats capture。</li>
     * </ul>
     *
     * <h2>线程</h2>
     * <p>仅在客户端线程调用（receiver 已用 {@code MinecraftClient.execute} 切线程）。
     */
    public void applyServerSnapshot(int red, int soul, int black, int blue,
                                    int cracked, int pink,
                                    java.util.List<Component> serverLines) {
        hasLiveSnapshot = true;
        publishLiveSnapshot(red, soul, black, blue, cracked, serverLines);
    }

    private void publishLiveSnapshot(int red, int soul, int black, int blue, int cracked,
                                     List<Component> serverLines) {
        liveLines = serverLines == null ? List.of() : serverLines.stream()
                .filter(java.util.Objects::nonNull).map(StatStatus::normalize).toList();
        refreshLiveLines();
        hasData = !lines.isEmpty();
        everReceived |= hasData;
        redHearts = hasData ? red : 0;
        soulHearts = hasData ? soul : 0;
        blackHearts = hasData ? black : 0;
        blueHearts = hasData ? blue : 0;
        // cracked 为带符号的原始分数，旧协议的 pink 字段无需参与计算。
        crackedHeartsScore = hasData ? cracked : 0;
        hasHeartData = redHearts > 0 || soulHearts > 0 || blackHearts > 0 || blueHearts > 0;
        gameNotStarted = !hasData;
        lastCaptureCompleteTimeMs = hasData ? System.currentTimeMillis() : 0;
    }
}
