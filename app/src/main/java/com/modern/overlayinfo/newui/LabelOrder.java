package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Pure drag-reorder logic (JVM-testable). Robust against the crash cases
 *  seen on device: stale start index after the list was rebuilt mid-drag,
 *  null/duplicate tags, and search-filtered rows (hidden labels keep slots). */
final class LabelOrder {
    private LabelOrder() {}

    static List<String> dedupe(List<String> ids) {
        List<String> out = new ArrayList<>();
        if (ids == null) return out;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String id : ids)
            if (id != null && !id.isEmpty() && seen.add(id)) out.add(id);
        return out;
    }

    /** Move visual[start] by shift slots and merge into the full list.
     *  Invalid/stale input returns the deduped full list unchanged. */
    static List<String> reorder(List<String> full, List<String> visual,
                                int start, int shift) {
        List<String> base = dedupe(full);
        if (visual == null || start < 0 || start >= visual.size()) return base;
        String movedId = visual.get(start);
        List<String> vis = dedupe(visual);
        int from = movedId != null ? vis.indexOf(movedId) : -1;
        if (from < 0) return base;
        int target = Math.max(0, Math.min(vis.size() - 1, from + shift));
        String moved = vis.remove(from);
        vis.add(target, moved);
        // Merge: visible slots take the new visual order, hidden keep theirs.
        List<String> merged = new ArrayList<>(base);
        int vi = 0;
        for (int i = 0; i < merged.size() && vi < vis.size(); i++)
            if (vis.contains(merged.get(i))) merged.set(i, vis.get(vi++));
        return dedupe(merged);
    }
}
