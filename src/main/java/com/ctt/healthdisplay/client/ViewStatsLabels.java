package com.ctt.healthdisplay.client;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 从 ViewStats 回复提取名称，应用时保留实时推送的数值、颜色和行顺序。 */
public final class ViewStatsLabels {
    private static final int MAX_LABELS = 256;
    private final Map<String, Name> names = new HashMap<>();
    private final Map<String, Component> hints = new HashMap<>();

    private record Name(String key, String fallback) {}

    public void update(List<Component> rows) {
        for (Component row : rows) {
            String id = StatRowIdentity.of(row);
            TranslatableContents name = findName(row);
            if (name != null && (names.containsKey(id) || names.size() < MAX_LABELS)) {
                names.put(id, new Name(name.getKey(), name.getFallback()));
            }
            Component hint = hoverLabel(row);
            if (hint != null && (hints.containsKey(id) || hints.size() < MAX_LABELS)) hints.put(id, hint);
        }
    }

    public void clear() {
        names.clear();
        hints.clear();
    }

    public Component apply(Component row) {
        String id = StatRowIdentity.of(row);
        Name name = names.get(id);
        Component hint = hints.get(id);
        Component result = name == null ? row : replaceName(row, name);
        if (hint != null && id.startsWith("hover:")) {
            result = result.copy().withStyle(style -> style.withHoverEvent(new HoverEvent.ShowText(hint)));
        }
        return result;
    }

    private static TranslatableContents findName(Component part) {
        if (part.getContents() instanceof TranslatableContents name) return name;
        for (Component child : part.getSiblings()) {
            TranslatableContents name = findName(child);
            if (name != null) return name;
        }
        return null;
    }

    public static Component hoverLabel(Component row) {
        return row.visit((style, text) -> {
            if (style.getHoverEvent() instanceof HoverEvent.ShowText hint) return Optional.of(hint.value());
            return Optional.<Component>empty();
        }, Style.EMPTY).orElse(null);
    }

    private static Component replaceName(Component part, Name name) {
        var result = part.plainCopy();
        if (part.getContents() instanceof TranslatableContents current
                && (name.fallback() != null || Language.getInstance().has(name.key()))) {
            result = name.fallback() == null ? Component.translatable(name.key(), current.getArgs())
                    : Component.translatableWithFallback(name.key(), name.fallback(), current.getArgs());
        }
        result.setStyle(part.getStyle());
        for (Component child : part.getSiblings()) result.append(replaceName(child, name));
        return result;
    }
}
