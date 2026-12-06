package android.content.res;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * PC 端桩：assets 目录直接映射到磁盘上的 assets 文件夹。
 */
public class AssetManager {

    private final File dir;

    public AssetManager(File dir) {
        this.dir = dir;
    }

    public InputStream open(String name) throws IOException {
        File f = new File(dir, name);
        if (!f.exists()) throw new IOException("asset not found: " + f.getAbsolutePath());
        return new FileInputStream(f);
    }

    public InputStream open(String name, int accessMode) throws IOException {
        return open(name);
    }

    public String[] list(String path) throws IOException {
        File d = (path == null || path.isEmpty()) ? dir : new File(dir, path);
        if (!d.isDirectory()) return new String[0];
        List<String> out = new ArrayList<String>();
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) out.add(f.getName());
        Collections.sort(out);
        return out.toArray(new String[0]);
    }
}
