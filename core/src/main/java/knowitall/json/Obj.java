package knowitall.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed reads from parsed JSON objects. Absent or mistyped values give the default (or null). */
public final class Obj {
    private Obj() {
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object v) {
        return v instanceof List ? (List<Object>) v : null;
    }

    public static Map<String, Object> map(Map<String, Object> m, String k) {
        return m == null ? null : map(m.get(k));
    }

    public static List<Object> list(Map<String, Object> m, String k) {
        List<Object> l = m == null ? null : list(m.get(k));
        return l == null ? new ArrayList<>() : l;
    }

    public static String str(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        return v instanceof String ? (String) v : null;
    }

    public static String str(Map<String, Object> m, String k, String dflt) {
        String s = str(m, k);
        return s == null ? dflt : s;
    }

    public static long lng(Map<String, Object> m, String k, long dflt) {
        Object v = m == null ? null : m.get(k);
        if (v instanceof Long) return (Long) v;
        if (v instanceof Double) {
            double d = (Double) v;
            if (d == Math.floor(d) && Math.abs(d) <= Json.MAX_SAFE) return (long) d;
        }
        return dflt;
    }

    public static double num(Map<String, Object> m, String k, double dflt) {
        Object v = m == null ? null : m.get(k);
        if (v instanceof Long) return (Long) v;
        if (v instanceof Double) return (Double) v;
        return dflt;
    }

    public static boolean bool(Map<String, Object> m, String k, boolean dflt) {
        Object v = m == null ? null : m.get(k);
        return v instanceof Boolean ? (Boolean) v : dflt;
    }

    /** A new ordered object, for building output. */
    public static Map<String, Object> object() {
        return new LinkedHashMap<>();
    }
}
