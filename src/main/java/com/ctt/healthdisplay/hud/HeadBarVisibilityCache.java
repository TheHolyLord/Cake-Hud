package com.ctt.healthdisplay.hud;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** 短时间复用几乎相同的遮挡射线，镜头或目标明显移动时立即重算。 */
final class HeadBarVisibilityCache {
    private static final int MAX_ENTRIES = 256;
    private static final double MAX_MOVE_SQUARED = 0.05 * 0.05;
    private final LinkedHashMap<UUID, Result> results = new LinkedHashMap<>(32, 0.75f, true);
    private WeakReference<ClientLevel> level = new WeakReference<>(null);

    boolean check(ClientLevel current, UUID id, Vec3 camera, Vec3 target, double sideX, double sideY,
                  double sideZ, boolean mode, BooleanSupplier trace) {
        if (level.get() != current) {
            results.clear();
            level = new WeakReference<>(current);
        }
        long tick = current.getGameTime();
        Result cached = results.get(id);
        if (cached != null && tick >= cached.tick && tick - cached.tick < 2 && cached.mode == mode
                && camera.distanceToSqr(cached.camera) <= MAX_MOVE_SQUARED
                && target.distanceToSqr(cached.target) <= MAX_MOVE_SQUARED
                && Math.abs(sideX - cached.sideX) < 0.02 && Math.abs(sideY - cached.sideY) < 0.02
                && Math.abs(sideZ - cached.sideZ) < 0.02) {
            return cached.clear;
        }
        boolean clear = trace.getAsBoolean();
        results.put(id, new Result(tick, camera, target, sideX, sideY, sideZ, mode, clear));
        if (results.size() > MAX_ENTRIES) results.pollFirstEntry();
        return clear;
    }

    void reset() {
        level.clear();
        results.clear();
    }

    private record Result(long tick, Vec3 camera, Vec3 target, double sideX, double sideY, double sideZ,
                          boolean mode, boolean clear) {}
}
