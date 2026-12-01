package com.ctt.healthdisplay.health;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.HashMap;
import java.util.Map;

/** 用地图状态标签作为固定标识，兼容旧服务端和旧地图输出。 */
public enum StatStatus {
    FIRED_UP("AC06_User", "Fired Up", 49),
    FOOD("FoodConnoisseur", "Food Connoisseur", 50),
    VAMPIRE("MysteriousVampireChallenge", "Mysterous Vampire Challenge", 51),
    GINGERBREAD("GingerbreadProtectorComplete", "Ginger Bread Protector", 52),
    TRACKING("TrackingCursedMimics", "Tracking Cursed Mimics", 53),
    JUDGED("LightArmorJudged", "Light Armor Judged", 54),
    ADVANCEMENTS("CantGainAdvancements", "Advancement Progression Disabled", 55),
    LEG("BrokenLeg", "Broken Leg", 56),
    RIBCAGE("BrokenRibcage", "Broken Ribcage", 57),
    SKULL("BrokenSkull", "Broken Skull", 58),
    ARM("BrokenArm", "Broken Arm", 59),
    FEMUR("BrokenFemur", "Broken Femur", 60),
    BULLET("BulletWound", "Bullet Wound", 61),
    BURNT("Burnt", "Burnt", 62),
    DIZZY("Dizzy", "Dizzy", 63),
    STALKED("Stalked", "Stalked", 64),
    CURSED("Cursed", "Cursed", 65),
    DEPRESSED("Depressed", "Depressed", 66),
    AFRAID("Afraid", "Afraid", 67),
    AMNESIA("Amnesia", "Amnesia", 68),
    THIEF("D07_Theif", "Theif", 69),
    WANTED("S08_TrashManKOS", "Wanted by the Garbage Collectors", 70),
    SWORD("MessyCodeCursed", "Cursed Sword", 71),
    XING("XingsCurse", "Xings Curse", 72),
    WOUND("OpenWound", "Open Wound", 73),
    BERSERK("Berserk", "Berserk", 74),
    HAUNTED("ContractHaunted", "Contract Haunted", 75),
    OBSERVED("JudgedHaunted", "Observed", 76);

    private static final Map<String, StatStatus> BY_TEXT = new HashMap<>();
    static {
        for (StatStatus status : values()) {
            BY_TEXT.put(status.key(), status);
            BY_TEXT.put(status.english, status);
            BY_TEXT.put("Misc_View_Stats_" + status.legacyId, status);
        }
    }

    private final String tag;
    private final String english;
    private final int legacyId;

    StatStatus(String tag, String english, int legacyId) {
        this.tag = tag;
        this.english = english;
        this.legacyId = legacyId;
    }

    public String tag() { return tag; }
    public String key() { return "ctt-health-display.stat.status." + tag; }
    public MutableComponent component() { return Component.translatableWithFallback(key(), english); }

    public static String migrateRowId(String id) {
        for (String prefix : new String[]{"translate:", "text:"}) {
            if (id.startsWith(prefix)) {
                StatStatus status = BY_TEXT.get(id.substring(prefix.length()));
                if (status != null) return "translate:" + status.key();
            }
        }
        return id;
    }

    public static StatStatus fromKey(String key) { return BY_TEXT.get(key); }

    public static Component normalize(Component line) {
        // 只对整条状态文本做兼容，数值行和带参数的其他文本保持原样。
        String plain = line.getString().strip();
        StatStatus status = BY_TEXT.get(plain);
        if (status == null) return line;
        return localizePart(line, status);
    }

    private static Component localizePart(Component part, StatStatus status) {
        if (part.getContents() instanceof TranslatableContents text && text.getKey().equals(status.key())) {
            return part;
        }
        String direct = part.plainCopy().getString().strip();
        MutableComponent result = BY_TEXT.get(direct) == status
                ? status.component().withStyle(part.getStyle())
                : part.plainCopy().withStyle(part.getStyle());
        for (Component sibling : part.getSiblings()) result.append(localizePart(sibling, status));
        return result;
    }
}
