package com.ctt.healthdisplay.server;

import com.ctt.healthdisplay.network.PlayerStatsPayload;
import net.minecraft.world.scores.ScoreAccess;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.ChatFormatting;

import java.util.ArrayList;
import java.util.List;

/**
 * v8.4.0 · 服务端"虚拟 ViewStats"构造器。
 *
 * <h2>职责</h2>
 * <p>给定一个 {@link ServerPlayer}，原地读 scoreboard 并构造一份与
 * 地图 datapack {@code function misc/view_stats.mcfunction} 视觉等价的属性面板
 * （{@link PlayerStatsPayload}）。本类不发包 / 不缓存 / 不持状态——纯函数式。
 *
 * <h2>调用契约</h2>
 * <ul>
 *   <li>{@link #build} 仅可在<b>服务端线程</b>调用（依赖 {@link Scoreboard} 状态读取）。</li>
 *   <li>玩家未加入世界 / scoreboard 缺失 objective 时返回带空 lines 的 payload —— 客户端
 *       receiver 会用 lines.isEmpty() + 心数据全 0 判断"暂无属性数据"并展示 hint。</li>
 *   <li>对每次调用约 35 条 {@link ScoreboardReader#readOrZero}（每条 ~10 ns），
 *       4 人队 5 Hz ≈ 700 次/s ≈ 7 μs/s CPU 占用，可忽略。</li>
 * </ul>
 *
 * <h2>已还原 vs 跳过</h2>
 * <p><b>已还原</b>（v8.4.3 起完整覆盖 HUD 用户可见区）：4 色心 + CrackedHearts（负值为粉心） +
 * NegMaxHealth + {@link ViewStatsRegistry#ENTRIES} 全部 ~33 条普通属性（含 v8.4.3 新增的
 * TowersRegen derived）+ SpeedAmplifier + SpeedRaw 条件行 + Size / Gravity 双向 icon +
 * CelestialKarma + {@link ViewStatsRegistry#STATUS_EFFECTS}（v8.4.3 新增的 30+ 个
 * tag-based 状态效果，如 Berserk/Burnt/Dizzy/Cursed/...，用
 * {@link Component#translatable(String)} 让客户端汉化包翻译为"癫狂/燃烧/眩晕/..."）+ #Skulls。
 *
 * <p><b>跳过</b>（玩家几乎不关心，且 HUD 渲染无意义）：datapack 顶部的
 * {@code "Your Stats:"} 标题 + {@code "Hover over an icon..."} 提示（HUD 不是 chat，没 hover）、
 * "Grass Toucher Check" 行、"Game time" 时间行（玩家自己看左下角时间足矣）。
 */
public final class ViewStatsBuilder {

    private ViewStatsBuilder() {}

    private static final TextColor GRAY  = TextColor.fromLegacyFormat(ChatFormatting.GRAY);
    private static final TextColor RED   = TextColor.fromLegacyFormat(ChatFormatting.RED);
    private static final TextColor AQUA  = TextColor.fromLegacyFormat(ChatFormatting.AQUA);
    private static final TextColor DARK_RED     = TextColor.fromLegacyFormat(ChatFormatting.DARK_RED);
    private static final TextColor LIGHT_PURPLE = TextColor.fromLegacyFormat(ChatFormatting.LIGHT_PURPLE);
    private static final TextColor SIZE_DOWN    = TextColor.fromRgb(0x5469ff);
    private static final TextColor SIZE_UP      = TextColor.fromRgb(0xff0005);
    private static final TextColor GRAVITY_UP   = TextColor.fromRgb(0xe854ff);
    private static final TextColor GRAVITY_DOWN = TextColor.fromRgb(0x9500ff);
    private static final TextColor CELESTIAL    = TextColor.fromRgb(0x892EFF);
    private static final String SNOWBALL_STAT_LABEL =
            "Gamemodes_Cake_Team_Tower_Function_Gamemodes_Snowball_Civilization_Sc__";

    // 键来自地图每次 ViewStats 刷新所用的文本，与玩家资源包共用。
    private record Multiplier(String objective, int key, String label, ChatFormatting color,
                              ChatFormatting reducedColor) {}

    private static final List<Multiplier> MULTIPLIERS = List.of(
            new Multiplier("MaxHP", 4, "Max HP", ChatFormatting.RED, ChatFormatting.GRAY),
            new Multiplier("ClassStat", 8, "Class Stat", ChatFormatting.GOLD, ChatFormatting.GRAY),
            new Multiplier("Strength", 10, "Strength", ChatFormatting.RED, ChatFormatting.GRAY),
            new Multiplier("AttackSpeed", 12, "Attack Speed", ChatFormatting.BLUE, ChatFormatting.GRAY),
            new Multiplier("Defence", 16, "Defence", ChatFormatting.BLUE, ChatFormatting.GRAY),
            new Multiplier("TrueArmor", 18, "True Armor", ChatFormatting.WHITE, ChatFormatting.RED),
            new Multiplier("Healing", 20, "Healing", ChatFormatting.LIGHT_PURPLE, ChatFormatting.GRAY),
            new Multiplier("FireArmor", 25, "Fire Armor", ChatFormatting.GOLD, ChatFormatting.GRAY),
            new Multiplier("Speed", 33, "Speed", ChatFormatting.AQUA, ChatFormatting.GRAY),
            new Multiplier("ManaPower", 40, "Mana Power", ChatFormatting.GOLD, ChatFormatting.GRAY));

    // v8.4.0 · 不再插入 datapack 的标题 "Your Stats:" + 提示 "Hover over an icon to see what it is"：
    //   1) HUD 渲染走 StatsRenderer 一行一行画，不是 chat —— hoverEvent 在静态文本上无意义；
    //   2) 标题+提示占用 HUD 顶部 2 行（~20 px）纯装饰空间，挤占属性数据可见区；
    //   3) StatsData.applyServerSnapshot 用 lines.isEmpty() 判定"暂无属性数据"
    //      → 玩家在大厅 / 未参与时直接显示 hint，比"标题+提示但 0 数据"更直观。
    //   4) datapack chat 路径（无服务端 mod 时客户端 fallback 仍发 /trigger ViewStats）
    //      仍由 StatsData.processMessage 解析含这两行的 chat 输出，行为不退化。

    /**
     * 服务端读 scoreboard 并构造完整 payload。
     *
     * <p>玩家离线 / world == null 时返回 lines 空 + 全零的 payload；
     * 客户端收到后会显示"暂无属性数据"hint，行为与本地 {@code StatsData} 一致。
     */
    public static PlayerStatsPayload build(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) {
            return new PlayerStatsPayload(
                    PlayerStatsPayload.CURRENT_VERSION, 0, 0, 0, 0, 0, 0, List.of());
        }
        Scoreboard sb = player.level().getServer().getScoreboard();
        if (sb == null) {
            return new PlayerStatsPayload(
                    PlayerStatsPayload.CURRENT_VERSION, 0, 0, 0, 0, 0, 0, List.of());
        }

        if (ViewStatsScheduler.isSnowballMode(sb)) {
            return buildSnowballStats(sb, player);
        }
        List<Component> lines = new ArrayList<>(48);

        // 1. 四色心：先读数值（payload 头字段 + 后面的心条 lines 都要）
        int red   = ScoreboardReader.readOrZero(sb, "RedHearts",   player);
        int soul  = ScoreboardReader.readOrZero(sb, "SoulHearts",  player);
        int black = ScoreboardReader.readOrZero(sb, "BlackHearts", player);
        int blue  = ScoreboardReader.readOrZero(sb, "BlueHearts",  player);
        for (ViewStatsRegistry.HeartEntry h : ViewStatsRegistry.HEARTS) {
            int val = switch (h.objective()) {
                case "RedHearts"   -> red;
                case "SoulHearts"  -> soul;
                case "BlackHearts" -> black;
                case "BlueHearts"  -> blue;
                default -> 0;
            };
            if (val >= 1) {
                int label = switch (h.objective()) {
                    case "RedHearts" -> 1;
                    case "SoulHearts" -> 2;
                    case "BlackHearts" -> 3;
                    case "BlueHearts" -> 4;
                    default -> throw new IllegalArgumentException(h.objective());
                };
                lines.add(withIconLabel(buildIconLine(val, "\u2764", h.color(), false), label));
            }
        }

        // 3. 粉心与碎心共用 CrackedHearts：正数是碎心，负数是粉心。
        // 不读取 PinkHearts，避免那个无实际作用的记分板残留旧显示。
        int crackedScore = ScoreboardReader.readOrZero(sb, "CrackedHearts", player);
        if (crackedScore >= 1) {
            lines.add(withIconLabel(buildIconLine(crackedScore, "\uE026", DARK_RED, false), 5));
        } else if (crackedScore <= -1) {
            lines.add(withIconLabel(buildIconLine(Math.abs(crackedScore), "\uE026", LIGHT_PURPLE, false), 6));
        }

        // 4. NegMaxHealth（datapack 只有 1.. 分支）
        int negMax = ScoreboardReader.readOrZero(sb, "NegMaxHealth", player);
        if (negMax >= 1) {
            lines.add(withIconLabel(buildIconLine(negMax, "\u2764", GRAY, false), 7));
        }

        // 5. 普通属性表条目
        for (ViewStatsRegistry.StatEntry entry : ViewStatsRegistry.ENTRIES) {
            int val = ScoreboardReader.readOrZero(sb, entry.objective(), player);
            // TowersRegen 是 derived，datapack 实测会被本帧前面 "scoreboard players operation"
            // 算入 TowersRegen 自身的 scoreboard 槽；我们直接读它通常是 0（datapack 不每 tick 算），
            // 退而求其次：读 Regen + Broccoli + BroccoliW（仅 tag=CTT 玩家有效），不依赖 chain 顺序。
            if ("TowersRegen".equals(entry.objective())) {
                int regen     = ScoreboardReader.readOrZero(sb, "Regen",     player);
                int broccoli  = ScoreboardReader.readOrZero(sb, "Broccoli",  player);
                int broccoliW = ScoreboardReader.readOrZero(sb, "BroccoliW", player);
                if (player.entityTags().contains("CTT")) {
                    val = regen + broccoli + broccoliW;
                }
            }
            appendDualBranch(lines, val, entry);
        }

        for (Multiplier stat : MULTIPLIERS) {
            var objective = sb.getObjective(stat.objective + "Amplifier");
            if (objective == null) continue;
            var score = sb.getPlayerScoreInfo(player, objective);
            if (score == null || score.value() == 100) continue;
            TextColor color = TextColor.fromLegacyFormat(stat.color);
            TextColor reduced = TextColor.fromLegacyFormat(stat.reducedColor);
            Style highlighted = Style.EMPTY.withBold(true).withColor(score.value() < 100 ? reduced : color);
            lines.add(Component.literal(Integer.toString(score.value())).withStyle(highlighted)
                    .append(Component.translatableWithFallback("Misc_View_Stats_" + stat.key,
                            "%% " + stat.label + " Multiplier")));
            int raw = ScoreboardReader.readOrZero(sb, stat.objective + "Raw", player);
            lines.add(Component.translatableWithFallback("Misc_View_Stats_" + (stat.key + 1),
                            stat.label + " before Multiplier | ")
                    .withStyle(Style.EMPTY.withColor(color)).append(Integer.toString(raw)));
        }

        // 8. Size：负值 ⬇ #5469ff，正值 ⬆ #ff0005
        int size = ScoreboardReader.readOrZero(sb, "Size", player);
        if (size != 0) {
            lines.add(withIconLabel(buildIconLine(size, size < 0 ? "\u2B07" : "\u2B06",
                    size < 0 ? SIZE_DOWN : SIZE_UP, false), 37));
        }

        // 9. Gravity：负值 ⇑ #e854ff，正值 ⇓ #9500ff（datapack 注释里方向就是这样反的，
        //    负值表示"反向重力"用 ⇑ 上箭头，正值表示"加强重力"用 ⇓ 下箭头）
        int gravity = ScoreboardReader.readOrZero(sb, "Gravity", player);
        if (gravity != 0) {
            lines.add(withIconLabel(buildIconLine(gravity, gravity < 0 ? "\u21D1" : "\u21D3",
                    gravity < 0 ? GRAVITY_UP : GRAVITY_DOWN, false), 38));
        }

        // 10. CelestialKarma（条件门：#ServerTier CT == 3）
        int serverTier = ScoreboardReader.readOrZero(sb, "CT", ScoreHolder.forNameOnly("#ServerTier"));
        if (serverTier == 3) {
            int celest = ScoreboardReader.readOrZero(sb, "CelestialKarma", player);
            if (celest <= -1) {
                lines.add(withIconLabel(buildIconLine(celest, "\uE027", GRAY, false), 54));
            } else if (celest >= 1) {
                lines.add(withIconLabel(buildIconLine(celest, "\uE027", CELESTIAL, false), 54));
            }
        }

        // 11. v8.4.3 · 状态效果（tag-based）。datapack 在 DarkKarma 之后、Skulls 之前用
        //     `tellraw @s[tag=Xxx] {"translate":"Yyy","color":"#zzz",...}` 输出每个状态行。
        //     这里走 STATUS_EFFECTS 表 + Component.translatable，让客户端汉化资源包翻译
        //     （如 "Berserk" → "癫狂"）。getCommandTags() 返回 Set，contains O(1)，
        //     30 次查询的成本相对差量缓存可忽略。
        java.util.Set<String> tags = player.entityTags();
        if (!tags.isEmpty()) {
            String language = player.clientInformation().language();
            for (var status : DatapackStatStatuses.definitions()) {
                if (tags.contains(status.tag())) {
                    lines.add(status.label(language).withStyle(Style.EMPTY.withColor(status.color())));
                }
            }
        }

        // 12. #Skulls CTT（fake player score）
        int skulls = ScoreboardReader.readOrZero(sb, "CTT", ScoreHolder.forNameOnly("#Skulls"));
        lines.add(withIconLabel(buildIconLine(skulls, "\u2620", skulls < 0 ? GRAY : RED, false), 84));

        return new PlayerStatsPayload(
                PlayerStatsPayload.CURRENT_VERSION,
                red, soul, black, blue,
                crackedScore, 0,
                lines);
    }

    private static PlayerStatsPayload buildSnowballStats(Scoreboard scoreboard, ServerPlayer player) {
        List<Component> lines = new ArrayList<>(3);
        appendSnowballStat(lines, scoreboard, player, "M08_FireRate", "🗡", ChatFormatting.BLUE, 1);
        appendSnowballStat(lines, scoreboard, player, "M08_SnowballSpeed", "🏹", ChatFormatting.RED, 2);
        appendSnowballStat(lines, scoreboard, player, "M08_SnowballsPerSecond", "✏", ChatFormatting.GREEN, 3);
        return new PlayerStatsPayload(PlayerStatsPayload.CURRENT_VERSION, 0, 0, 0, 0, 0, 0, lines);
    }

    private static void appendSnowballStat(List<Component> lines, Scoreboard scoreboard, ServerPlayer player,
                                           String objective, String icon, ChatFormatting color, int label) {
        int score = ScoreboardReader.readOrZero(scoreboard, objective, player);
        if (score == 0) return;
        lines.add(withIconLabel(buildIconLine(score, icon, score < 0 ? GRAY : TextColor.fromLegacyFormat(color), false),
                SNOWBALL_STAT_LABEL + label));
    }

    /** datapack 双分支处理：score ≤ -1 显示 negative，score ≥ 1 显示 positive，0 不显示。 */
    private static void appendDualBranch(List<Component> lines, int val, ViewStatsRegistry.StatEntry e) {
        TextColor color = val < 0 && e.hasNegativeBranch() ? e.negativeColor()
                : val > 0 ? e.positiveColor() : null;
        if (color == null) return;
        MutableComponent row = buildIconLine(val, e.icon(), color, false);
        int label = com.ctt.healthdisplay.health.StatLabels.iconLabel(e.objective());
        if (label > 0) withIconLabel(row, label);
        if (e.objective().equals("DarkKarma")) withIconLabel(row, "misc88_amrak_1");
        lines.add(row);
    }

    /**
     * 拼 datapack 的标准两段：{@code [score][icon]} 同色。{@code bold=true} 仅 SpeedAmplifier 用。
     *
     * <p>对应 datapack：{@code [{"score":{...},"color":"X"},{"translate":"icon","color":"X"}]}。
     * 客户端 chat 解析当时是分两段渲染、相同颜色；我们也保持两段 append，方便后续若要
     * 复用 datapack 同款 hoverEvent 时只改本方法。
     */
    private static MutableComponent buildIconLine(int score, String icon, TextColor color, boolean bold) {
        Style style = Style.EMPTY.withColor(color).withBold(bold);
        MutableComponent line = Component.literal(String.valueOf(score)).withStyle(style);
        line.append(Component.literal(icon).withStyle(style));
        return line;
    }

    private static MutableComponent withIconLabel(MutableComponent row, int label) {
        return withIconLabel(row, "view_stats_" + label);
    }

    private static MutableComponent withIconLabel(MutableComponent row, String key) {
        return row.withStyle(style -> style.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                Component.translatable(key))));
    }

    /**
     * v8.4.3 · 状态效果行：纯 {@link Component#translatable(String)} + 颜色，无数值无图标。
     *
     * <p>对应 datapack：{@code {"translate":"Berserk","color":"dark_red","hoverEvent":{...}}}。
     * 用 translatable 而非 literal 是为了让客户端汉化资源包能把 {@code "Berserk"} 翻译成
     * {@code "癫狂"} ——  Cake Team Towers 资源包内 lang 文件已经定义了所有 status effect
     * 的英文 key → 多语言翻译。在没有翻译时 Minecraft fallback 到 key 原文，
     * 与 datapack chat 路径行为一致。
     */
    private static MutableComponent buildStatusEffectLine(String translateKey, TextColor color) {
        return Component.translatable(translateKey).withStyle(Style.EMPTY.withColor(color));
    }
}
