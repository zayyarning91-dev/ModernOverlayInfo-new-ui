package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.List;

/** Pure segment-diff logic for the overlay (JVM-testable).
 *  The Network label appears/disappears at the 30KB/s threshold; when that
 *  is the ONLY change, the overlay must add/remove just that one segment
 *  (barrel-roll) without redrawing or moving the other labels. */
final class SegmentDiff {
    private SegmentDiff() {}
    static final int NONE = 0, NETWORK_IN = 1, NETWORK_OUT = 2;

    /** True when prev -> next differs only by the network segment being
     *  inserted or removed (same other ids, same order). */
    static boolean onlyNetworkToggle(List<String> prev, List<String> next) {
        if (prev == null || next == null) return false;
        List<String> a = withoutNetwork(prev), b = withoutNetwork(next);
        if (!a.equals(b)) return false;
        return prev.contains("network") != next.contains("network");
    }
    static int networkTransition(List<String> prev, List<String> next) {
        if (!onlyNetworkToggle(prev, next)) return NONE;
        return next.contains("network") ? NETWORK_IN : NETWORK_OUT;
    }
    private static List<String> withoutNetwork(List<String> ids) {
        List<String> out = new ArrayList<>();
        for (String id : ids) if (!"network".equals(id)) out.add(id);
        return out;
    }
}
