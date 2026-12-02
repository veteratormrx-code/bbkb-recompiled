package dev.bbkb.ime.keyboard.inputboard.clipboard;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;

/** A snapshot of recent clip IDs that survives closing the board or changing editors. */
final class ClipboardPasteSequence {
    private final ArrayDeque<Long> pending = new ArrayDeque<>();
    private boolean active;

    boolean isActive() {
        return active;
    }

    void start(Collection<Long> ids) {
        pending.clear();
        pending.addAll(ids);
        active = true;
    }

    void stop() {
        active = false;
        pending.clear();
    }

    void pasted(long id) {
        pending.remove(id);
    }

    ClipEntry next(List<ClipEntry> eligible) {
        while (!pending.isEmpty()) {
            long id = pending.peekFirst();
            for (ClipEntry entry : eligible) {
                if (entry.getId() == id) return entry;
            }
            pending.removeFirst();
        }
        return null;
    }
}
