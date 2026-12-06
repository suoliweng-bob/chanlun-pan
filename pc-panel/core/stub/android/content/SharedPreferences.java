package android.content;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * PC 端桩：SharedPreferences 落到一个 .prefs 的 properties 文件。
 */
public class SharedPreferences {

    public interface Editor {
        Editor putString(String k, String v);

        Editor putInt(String k, int v);

        Editor putLong(String k, long v);

        Editor putFloat(String k, float v);

        Editor putBoolean(String k, boolean v);

        Editor remove(String k);

        Editor clear();

        boolean commit();

        void apply();
    }

    private final File file;
    private final Map<String, String> map = new HashMap<String, String>();
    private final Map<String, String> add = new HashMap<String, String>();
    private final Map<String, Boolean> del = new HashMap<String, Boolean>();
    private boolean clearFlag = false;

    private SharedPreferences(File f) {
        this.file = f;
        load();
    }

    private static final Map<String, SharedPreferences> POOL = new HashMap<String, SharedPreferences>();

    public static synchronized SharedPreferences of(File f) {
        String key = f.getAbsolutePath();
        SharedPreferences sp = POOL.get(key);
        if (sp == null) {
            sp = new SharedPreferences(f);
            POOL.put(key, sp);
        }
        return sp;
    }

    private void load() {
        if (!file.exists()) return;
        try (Reader r = new InputStreamReader(new FileInputStream(file), "UTF-8")) {
            Properties p = new Properties();
            p.load(r);
            for (String k : p.stringPropertyNames()) map.put(k, p.getProperty(k));
        } catch (Exception ignore) {
        }
    }

    private synchronized void save() {
        try {
            if (file.getParentFile() != null && !file.getParentFile().exists()) file.getParentFile().mkdirs();
            Properties p = new Properties();
            p.putAll(map);
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file), "UTF-8")) {
                p.store(w, null);
            }
        } catch (Exception ignore) {
        }
    }

    public String getString(String k, String d) {
        String v = map.get(k);
        return v == null ? d : v;
    }

    public int getInt(String k, int d) {
        try {
            return Integer.parseInt(map.get(k));
        } catch (Exception e) {
            return d;
        }
    }

    public long getLong(String k, long d) {
        try {
            return Long.parseLong(map.get(k));
        } catch (Exception e) {
            return d;
        }
    }

    public float getFloat(String k, float d) {
        try {
            return Float.parseFloat(map.get(k));
        } catch (Exception e) {
            return d;
        }
    }

    public boolean getBoolean(String k, boolean d) {
        String v = map.get(k);
        if (v == null) return d;
        return "true".equalsIgnoreCase(v) || "1".equals(v);
    }

    public boolean contains(String k) {
        return map.containsKey(k);
    }

    public Map<String, ?> getAll() {
        return new HashMap<String, Object>(map);
    }

    public Editor edit() {
        return new Editor() {
            private final Map<String, String> ops = new HashMap<String, String>();
            private final Map<String, Boolean> dels = new HashMap<String, Boolean>();
            private boolean clr = false;

            public Editor putString(String k, String v) {
                ops.put(k, v);
                return this;
            }

            public Editor putInt(String k, int v) {
                ops.put(k, String.valueOf(v));
                return this;
            }

            public Editor putLong(String k, long v) {
                ops.put(k, String.valueOf(v));
                return this;
            }

            public Editor putFloat(String k, float v) {
                ops.put(k, String.valueOf(v));
                return this;
            }

            public Editor putBoolean(String k, boolean v) {
                ops.put(k, v ? "true" : "false");
                return this;
            }

            public Editor remove(String k) {
                dels.put(k, Boolean.TRUE);
                return this;
            }

            public Editor clear() {
                clr = true;
                return this;
            }

            public boolean commit() {
                synchronized (SharedPreferences.this) {
                    if (clr) map.clear();
                    for (String k : dels.keySet()) map.remove(k);
                    map.putAll(ops);
                    save();
                }
                return true;
            }

            public void apply() {
                commit();
            }
        };
    }
}
