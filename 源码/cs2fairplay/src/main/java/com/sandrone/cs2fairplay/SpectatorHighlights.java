package com.sandrone.cs2fairplay;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Client-thread publication for asynchronous culling queries. Entity ids can be reused on respawn. */
final class SpectatorHighlights<T> {
    private volatile Set<T> visible = Set.of();

    void publish(Iterable<T> approved, T viewer, T camera) {
        var next = Collections.newSetFromMap(new IdentityHashMap<T, Boolean>());
        for (var entity : approved) {
            if (entity != null && entity != viewer && entity != camera) next.add(entity);
        }
        visible = Collections.unmodifiableSet(next);
    }

    boolean contains(T entity) {
        return entity != null && visible.contains(entity);
    }

    void clear() {
        visible = Set.of();
    }
}
