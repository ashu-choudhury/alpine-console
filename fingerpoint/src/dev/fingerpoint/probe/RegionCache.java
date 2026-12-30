package dev.fingerpoint.probe;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Descriptions keyed by frame hash plus a coarse region. Same frame, same region: no model
 * work at all, just speak what we already said. This is the main defence against heat.
 */
public final class RegionCache {
    private final int max;
    private final LinkedHashMap<String, String> map;

    public RegionCache(int max) {
        this.max = max;
        this.map = new LinkedHashMap<String, String>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > RegionCache.this.max;
            }
        };
    }

    public synchronized String get(String key) { return map.get(key); }

    public synchronized void put(String key, String value) {
        if (key == null || value == null) return;
        map.put(key, value);
    }

    public synchronized void clear() { map.clear(); }

    public synchronized int size() { return map.size(); }

    public static String key(long frameHash, float x, float y) {
        return frameHash + "@" + ((int) x / 56) + "," + ((int) y / 56);
    }
}
