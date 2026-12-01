package com.ctt.healthdisplay.hud;

import com.ctt.healthdisplay.stats.StageNames;
import net.minecraft.client.Minecraft;

/** 将共享关卡名字表用于当前客户端语言。 */
public final class StageNameRegistry {
    private StageNameRegistry() {}

    public static void load() { StageNames.load(); }

    public static String localizedName(StageLocation.Kind kind, int id) {
        String type = switch (kind) {
            case STAGE_DUNGEON -> "dungeon";
            case STAGE_BOSS -> "boss";
            case STAGE_MBOSS -> "mboss";
            case STAGE_SHOP -> "shop";
            case STAGE_ALLY -> "ally";
            case STAGE_MISC -> "misc";
            default -> null;
        };
        if (type == null) return null;
        return StageNames.localizedName(type, id, Minecraft.getInstance().getLanguageManager().getSelected());
    }
}
