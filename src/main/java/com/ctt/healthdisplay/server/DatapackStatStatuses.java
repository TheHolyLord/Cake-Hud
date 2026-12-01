package com.ctt.healthdisplay.server;

import com.ctt.healthdisplay.health.StatStatus;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 可随地图数据包一起更新的状态行定义。 */
final class DatapackStatStatuses {
    private static final Identifier FILE = Identifier.fromNamespaceAndPath("ctt-health-display", "stats/statuses.json");
    private static volatile List<Definition> definitions = defaults().values().stream().toList();

    record Definition(String id, String tag, TextColor color, Map<String, String> translations, StatStatus builtin) {
        MutableComponent label(String language) {
            String text = translations.get(language.toLowerCase(Locale.ROOT));
            // 独立键保留行标识，也让数据包的指定译名能盖过内置词条。
            if (text != null) return Component.translatableWithFallback("ctt-health-display.stat.status_override." + id, text);
            if (builtin != null) return builtin.component();
            return Component.translatableWithFallback("ctt-health-display.stat.status." + id,
                    translations.getOrDefault("en_us", id));
        }
    }

    static List<Definition> definitions() { return definitions; }

    private static Map<String, Definition> defaults() {
        Map<String, Definition> result = new LinkedHashMap<>();
        for (var row : ViewStatsRegistry.STATUS_EFFECTS) {
            var status = row.status();
            result.put(status.tag(), new Definition(status.tag(), status.tag(), row.color(), Map.of(), status));
        }
        return result;
    }

    static void load(ResourceManager resources) {
        Map<String, Definition> result = defaults();
        var resource = resources.getResource(FILE);
        if (resource.isPresent()) {
            try (var reader = resource.get().openAsReader()) {
                var entries = JsonParser.parseReader(reader).getAsJsonObject();
                if (entries.size() > 128) throw new IllegalArgumentException("Too many status definitions");
                for (var entry : entries.entrySet()) {
                    parseEntry(result, entry.getKey(), entry.getValue().getAsJsonObject());
                }
            } catch (Exception ex) {
                LoggerFactory.getLogger(DatapackStatStatuses.class).warn("无法加载属性状态定义 {}，使用内置定义", FILE, ex);
                result = defaults();
            }
        }
        definitions = List.copyOf(result.values());
    }

    private static void parseEntry(Map<String, Definition> results, String id, com.google.gson.JsonObject row) {
        if (!id.matches("[a-zA-Z0-9_.-]{1,96}")) throw new IllegalArgumentException("Invalid status id: " + id);
        var previous = results.get(id);
        String tag = row.has("tag") ? row.get("tag").getAsString() : id;
        if (tag.isBlank() || tag.length() > 128) throw new IllegalArgumentException("Invalid tag: " + tag);
        TextColor color = previous == null ? TextColor.fromRgb(0xffffff) : previous.color();
        if (row.has("color")) {
            String hex = row.get("color").getAsString();
            if (!hex.matches("#[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Invalid color: " + hex);
            color = TextColor.fromRgb(Integer.parseInt(hex.substring(1), 16));
        }
        Map<String, String> translations = new LinkedHashMap<>();
        if (row.has("translations")) {
            for (var term : row.getAsJsonObject("translations").entrySet()) {
                String text = term.getValue().getAsString();
                if (text.isBlank() || text.length() > 256) throw new IllegalArgumentException("Invalid translation: " + id);
                translations.put(term.getKey().toLowerCase(Locale.ROOT), text);
            }
        }
        results.put(id, new Definition(id, tag, color, Map.copyOf(translations), previous == null ? null : previous.builtin()));
    }
}
