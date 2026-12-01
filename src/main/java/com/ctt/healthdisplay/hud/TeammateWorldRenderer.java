package com.ctt.healthdisplay.hud;

import com.ctt.healthdisplay.CttHealthDisplay;
import com.ctt.healthdisplay.client.HudRenderGate;
import com.ctt.healthdisplay.config.ModConfig;
import com.ctt.healthdisplay.health.HealthData;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Vector3fc;
import org.joml.Vector4f;

import java.util.UUID;

/** 在每帧的世界渲染通道绘制队友血条，让它与玩家模型一起移动。 */
public final class TeammateWorldRenderer {
    private static final double S = 0.025;
    // 最低一行也要留在原版名字上方。
    private static final double NAME_CLEARANCE = 1.05;
    private static final int BAR_TOP = 10;
    private static final int HEALTH_TEXT_Y = BAR_TOP - 11;
    private static final int[] TEXT_COLORS = {0xFFFF4444, 0xFFFFDD44, 0xFF7722AA, 0xFF5599FF,
            HeadHealthStyle.COLOR_CRACKED_HEART};
    private static final int HEARTS_PER_ROW = 4;
    private static final int CRACKED_INDEX = 4;
    private static final int HEART_GAP = 2;
    private static final int HEART_ROW_WIDTH = (int) Math.round(
            ModConfig.DEFAULT_TEAMMATE_BAR_LENGTH * S / HeadHealthStyle.TEXT_WORLD_PER_PX);
    private static final String HEART = "❤";
    private static final HeadBarVisibilityCache GLASS_VISIBILITY = new HeadBarVisibilityCache();
    private static final Matrix4f VIEW_PROJECTION = new Matrix4f();
    private static final double[] PROJECTED = new double[2];
    private static final Vector4f PROJECTION_POINT = new Vector4f();
    private static final int[] HEART_COUNTS = new int[5];
    private static final String[] HEART_LABELS = new String[5];
    private static final int[] HEART_TEXT_WIDTHS = new int[5];
    private static final int[] HEART_ROW = new int[HEARTS_PER_ROW];

    public static void reset() {
        GLASS_VISIBILITY.reset();
    }

    private TeammateWorldRenderer() {}

    public static void render(LevelRenderContext ctx) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.gameRenderer == null) return;
        ModConfig cfg = ModConfig.INSTANCE;
        if (!cfg.showTeammateHeadHP || mc.gui.hud.isHidden()
                || HudRenderGate.shouldSuppressModHud(CttHealthDisplay.statsData)) return;
        boolean hasHeartRows = cfg.showPlayerHeadHeartCounts || cfg.showPlayerHeadCrackedCount;
        if (!cfg.showPlayerHeadBar && !cfg.showPlayerHeadNumbers && !hasHeartRows) return;

        var teammates = HealthData.getTeammateMap();
        if (teammates.isEmpty()) return;
        Camera camera = mc.gameRenderer.mainCamera();
        Vector3fc left = camera.leftVector();
        Vector3fc up = camera.upVector();
        Vec3 right = new Vec3(-left.x(), -left.y(), -left.z());
        Vec3 upVector = new Vec3(up.x(), up.y(), up.z());
        Vec3 cameraPos = camera.position();
        float partialTick = camera.getCameraEntityPartialTicks(mc.getDeltaTracker());
        double maxDistanceSq = (double) cfg.playerHeadDistance * cfg.playerHeadDistance;

        var frustum = ctx.levelState().cameraRenderState.cullFrustum;
        var window = mc.getWindow();
        double guiW = window.getGuiScaledWidth();
        double guiH = window.getGuiScaledHeight();
        double radius = Math.max(cfg.teammateBarHalfWidth * S, 1.0);
        boolean projectionReady = false;
        try (Gizmos.TemporaryCollection ignored = ctx.levelRenderer().collectPerFrameRenderThreadGizmos()) {
            for (Player player : mc.level.players()) {
                if (player == mc.player || player.isSpectator() || player.isInvisible()) continue;
                var data = teammates.get(player.getGameProfile().name());
                if (data == null || cameraPos.distanceToSqr(player.position()) > maxDistanceSq
                        || !player.shouldRender(cameraPos.x, cameraPos.y, cameraPos.z)) continue;
                Vec3 center = player.getPosition(partialTick).add(0, player.getBbHeight() + NAME_CLEARANCE, 0);
                if (frustum != null && !frustum.isVisible(new AABB(
                        center.x - radius, center.y - radius, center.z - radius,
                        center.x + radius, center.y + radius + (hasHeartRows ? 1.0 : 0.0), center.z + radius))) continue;

                double heartPixel = 0;
                if ((cfg.showPlayerHeadHeartCounts && data.maxHP > 0)
                        || (cfg.showPlayerHeadCrackedCount && data.crackedHearts > 0)) {
                    if (!projectionReady) {
                        MobBarScreenRenderer.bobbedViewProjection(mc, VIEW_PROJECTION);
                        projectionReady = true;
                    }
                    heartPixel = heartPixel(cameraPos, center, right, upVector, guiW, guiH, cfg.showPlayerHeadNumbers);
                }
                drawTeammate(mc.font, mc.level, player.getUUID(), cameraPos, center, right, upVector, data, cfg, heartPixel);
            }
        }
    }

    private static double heartPixel(Vec3 cameraPos, Vec3 center, Vec3 right, Vec3 up,
                                     double guiW, double guiH, boolean showNumbers) {
        Vec3 anchor = offset(center, right, up, 0, showNumbers ? HEALTH_TEXT_Y - 11 : HEALTH_TEXT_Y);
        if (MobBarScreenRenderer.project(VIEW_PROJECTION, cameraPos, anchor, guiW, guiH, PROJECTED, PROJECTION_POINT)) {
            double ppu = MobBarScreenRenderer.pixelsPerBlock(
                    VIEW_PROJECTION, cameraPos, anchor, right, guiW, guiH, PROJECTED[0], PROJECTED, PROJECTION_POINT);
            if (ppu > 0) return HeadHealthStyle.screenTextScale(ppu) / ppu / S;
        }
        return HeadHealthStyle.TEXT_WORLD_PER_PX / S;
    }

    private static void drawTeammate(Font font, ClientLevel level, UUID playerId, Vec3 cameraPos, Vec3 center,
                                     Vec3 right, Vec3 up, HealthData.TeammateData data, ModConfig cfg, double heartPixel) {
        int max = data.maxHP;
        int soul = data.redHeartsServer >= 0 ? Math.max(0, data.soulHearts) : max > 0 ? Math.max(0, data.hp - max) : 0;
        int black = Math.max(0, data.blackHearts);
        int blue = Math.max(0, data.blueHearts);
        // 地图队伍栏里的血量已经包含各类心，和侧栏使用同一个实时总数。
        int total = data.hp;

        if (max > 0 && cfg.showPlayerHeadBar) {
            int halfWidth = cfg.teammateBarHalfWidth;
            int width = halfWidth * 2;
            // 置顶阶段在玻璃之后绘制，但会跳过世界的深度遮挡。靠近实墙边缘时保留原来的遮挡绘制。
            double barMiddleY = BAR_TOP + 2.5;
            Vec3 middle = offset(center, right, up, 0, barMiddleY);
            double halfSpan = halfWidth * S;
            boolean drawAfterGlass = GLASS_VISIBILITY.check(level, playerId, cameraPos, middle,
                    right.x * halfSpan, right.y * halfSpan, right.z * halfSpan, true,
                    () -> hasClearView(level, cameraPos, middle)
                            && hasClearView(level, cameraPos, offset(center, right, up, -halfWidth, barMiddleY))
                            && hasClearView(level, cameraPos, offset(center, right, up, halfWidth, barMiddleY)));
            HeadHealthStyle.playerSpans(width, max, total, data.crackedHearts, soul, black, blue,
                    (start, end, color) -> HeadHealthStyle.rows(-halfWidth, BAR_TOP, width, (left, y, rightEdge, track) -> {
                        int x0 = Math.max(left, start - halfWidth);
                        int x1 = Math.min(rightEdge, end - halfWidth);
                        if (x1 <= x0) return;
                        int row = color == -1 ? track : HeadHealthStyle.tone(color, y - BAR_TOP);
                        int argb = HeadHealthStyle.alpha(row, cfg.playerBarOpacity);
                        var barRow = Gizmos.rect(offset(center, right, up, x0, y), offset(center, right, up, x1, y),
                                offset(center, right, up, x1, y + 1), offset(center, right, up, x0, y + 1),
                                GizmoStyle.fill(argb));
                        if (drawAfterGlass) barRow.setAlwaysOnTop();
                    }));
        }

        if (cfg.showPlayerHeadNumbers) {
            int effectiveMax = cfg.showPlayerHeadEffectiveMax ? data.effectiveMaxHp() : max;
            String hpText = HudNumbers.health(total, max, effectiveMax);
            Gizmos.billboardText(hpText, offset(center, right, up, 0, HEALTH_TEXT_Y),
                    TextGizmo.Style.forColorAndCentered(HeadHealthStyle.alpha(0xFFFFFFFF, cfg.playerTextOpacity)));
        }
        if (heartPixel > 0) {
            HEART_COUNTS[0] = data.redHeartsServer >= 0 ? data.redHeartsServer : Math.clamp(total, 0, Math.max(0, max));
            HEART_COUNTS[1] = soul;
            HEART_COUNTS[2] = black;
            HEART_COUNTS[3] = blue;
            HEART_COUNTS[CRACKED_INDEX] = data.crackedHearts;
            drawHeartCounts(font, center, right, up, max > 0, cfg, heartPixel);
        }
    }

    private static void drawHeartCounts(Font font, Vec3 center, Vec3 right, Vec3 up, boolean hasMax,
                                        ModConfig cfg, double pixel) {
        // 第一行贴近血量，放不下的整组图标和数字向上换行。
        double rowStep = (font.lineHeight + 1) * pixel;
        double rowY = cfg.showPlayerHeadNumbers ? HEALTH_TEXT_Y - Math.max(11, rowStep)
                : BAR_TOP - Math.max(BAR_TOP - HEALTH_TEXT_Y, rowStep);
        float scale = (float) (16 * S * pixel);
        int count = 0;
        int rowWidth = 0;
        for (int i = 0; i < HEART_COUNTS.length; i++) {
            boolean cracked = i == CRACKED_INDEX;
            if (cracked ? !cfg.showPlayerHeadCrackedCount : !hasMax || !cfg.showPlayerHeadHeartCounts) continue;
            if (i != 0 && HEART_COUNTS[i] <= 0) continue;
            String text = HudNumbers.amount(HEART_COUNTS[i]);
            if (!cracked) text += HEART;
            HEART_LABELS[i] = text;
            HEART_TEXT_WIDTHS[i] = font.width(text);
            int width = heartLabelWidth(i);
            if (count == HEARTS_PER_ROW || (count > 0 && rowWidth + HEART_GAP + width > HEART_ROW_WIDTH)) {
                drawHeartRow(font, center, right, up, count, rowWidth, rowY, pixel, scale, cfg.playerTextOpacity);
                rowY -= Math.max(10, rowStep);
                count = 0;
                rowWidth = 0;
            }
            if (count > 0) rowWidth += HEART_GAP;
            HEART_ROW[count++] = i;
            rowWidth += width;
        }
        if (count > 0) drawHeartRow(font, center, right, up, count, rowWidth, rowY, pixel, scale, cfg.playerTextOpacity);
    }

    private static void drawHeartRow(Font font, Vec3 center, Vec3 right, Vec3 up, int count, int rowWidth,
                                     double y, double pixel, float scale, int opacity) {
        double x = -rowWidth / 2.0;
        for (int i = 0; i < count; i++) {
            int label = HEART_ROW[i];
            int textWidth = HEART_TEXT_WIDTHS[label];
            int color = HeadHealthStyle.alpha(TEXT_COLORS[label], opacity);
            Gizmos.billboardText(HEART_LABELS[label], offset(center, right, up, (x + textWidth / 2.0) * pixel, y),
                    TextGizmo.Style.forColorAndCentered(color).withScale(scale));
            if (label == CRACKED_INDEX) {
                double iconX = (x + textWidth + 1) * pixel;
                // 头顶文字的 y 是行顶，不是行中心。图案在同一行内垂直居中。
                double iconY = y + (font.lineHeight - CrackedHeartIcon.HEIGHT) * pixel / 2.0;
                CrackedHeartIcon.draw(color, (left, top, end, pixelColor) ->
                        Gizmos.rect(offset(center, right, up, iconX + left * pixel, iconY + top * pixel),
                                offset(center, right, up, iconX + end * pixel, iconY + top * pixel),
                                offset(center, right, up, iconX + end * pixel, iconY + (top + 1) * pixel),
                                offset(center, right, up, iconX + left * pixel, iconY + (top + 1) * pixel),
                                GizmoStyle.fill(pixelColor)));
            }
            x += heartLabelWidth(label) + HEART_GAP;
        }
    }

    private static int heartLabelWidth(int index) {
        return HEART_TEXT_WIDTHS[index] + (index == CRACKED_INDEX ? 1 + CrackedHeartIcon.WIDTH : 0);
    }

    private static boolean hasClearView(ClientLevel level, Vec3 cameraPos, Vec3 target) {
        var view = new ClipContext(cameraPos, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                CollisionContext.empty()) {
            @Override
            public VoxelShape getBlockShape(BlockState state, BlockGetter world, BlockPos pos) {
                // 普通玻璃和玻璃板已没有 VISUAL 形状，冰块等半透明方块在这里也按透明处理。
                return state.getBlock() instanceof HalfTransparentBlock
                        ? Shapes.empty() : super.getBlockShape(state, world, pos);
            }
        };
        return level.clip(view).getType() == HitResult.Type.MISS;
    }

    private static Vec3 offset(Vec3 center, Vec3 right, Vec3 up, double x, double y) {
        return center.add(right.x * x * S - up.x * y * S,
                right.y * x * S - up.y * y * S, right.z * x * S - up.z * y * S);
    }
}
