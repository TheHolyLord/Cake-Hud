package com.ctt.healthdisplay.stats;

import com.google.gson.JsonParser;
import org.slf4j.LoggerFactory;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** 关卡名字表，可由客户端和专用服务器共同使用。 */
public final class StageNames {
    private record Name(String english, String chinese) {}
    private static volatile Map<String, Map<Integer, Name>> names;

    private StageNames() {}

    public static synchronized void load() {
        if (names != null) return;
        Map<String, Map<Integer, Name>> loaded = new HashMap<>();
        try (var stream = StageNames.class.getResourceAsStream("/stage_name_map.json")) {
            if (stream == null) throw new java.io.IOException("stage_name_map.json");
            var kinds = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("kinds");
            for (var kind : kinds.entrySet()) {
                Map<Integer, Name> rows = new HashMap<>();
                for (var entry : kind.getValue().getAsJsonObject().entrySet()) {
                    var row = entry.getValue().getAsJsonObject();
                    var en = row.get("en");
                    var zh = row.get("zh_cn");
                    rows.put(Integer.parseInt(entry.getKey()), new Name(
                            en == null || en.isJsonNull() ? null : en.getAsString(),
                            zh == null || zh.isJsonNull() ? null : zh.getAsString()));
                }
                loaded.put(kind.getKey(), Map.copyOf(rows));
            }
        } catch (Exception ex) {
            LoggerFactory.getLogger(StageNames.class).warn("无法加载关卡名称表", ex);
        }
        names = Map.copyOf(loaded);
    }

    public static String localizedName(String kind, int id, String language) {
        if (names == null) load();
        Name name = names.getOrDefault(kind, Map.of()).get(id);
        if (name == null) return null;
        if ("zh_cn".equalsIgnoreCase(language) && name.chinese != null && !name.chinese.isBlank()) {
            return name.chinese;
        }
        return name.english;
    }
}
