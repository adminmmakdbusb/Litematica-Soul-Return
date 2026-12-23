package com.soulreturn.print;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

final class SignPass<T> {
    private final List<T> signs = new ArrayList<>();
    private final Map<Long, Long> editors = new LinkedHashMap<>();

    List<T> body(List<T> targets, Predicate<T> sign) {
        signs.clear();
        List<T> body = new ArrayList<>();
        for (T target : targets) {
            (sign.test(target) ? signs : body).add(target);
        }
        return body;
    }

    List<T> take() {
        if (signs.isEmpty()) {
            return List.of();
        }
        List<T> batch = List.copyOf(signs);
        signs.clear();
        return batch;
    }

    void sent(long pos, long tick) {
        var it = editors.values().iterator();
        while (it.hasNext() && it.next() < tick) {
            it.remove();
        }
        editors.remove(pos);
        editors.put(pos, tick + 60);
    }

    boolean consume(long pos, long tick) {
        Long limit = editors.remove(pos);
        return limit != null && tick <= limit;
    }

    void clear() {
        signs.clear();
        editors.clear();
    }
}
