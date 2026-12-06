import android.content.Context;
import com.doubao.chanlun.CandBridge;
import java.util.List;

public class CandTest {
    public static void main(String[] a) throws Exception {
        Context ctx = new Context(new java.io.File(a[0]));
        long t0 = System.currentTimeMillis();
        List<String[]> p = CandBridge.pool(ctx);
        long ms = System.currentTimeMillis() - t0;
        System.out.println("ms=" + ms + " base=" + CandBridge.base() + " live=" + CandBridge.live()
                + " deep=" + CandBridge.deep() + " out=" + p.size());
        for (int i = 0; i < Math.min(10, p.size()); i++) {
            String[] r = p.get(i);
            System.out.println(i + " | " + r[0] + " " + r[1] + " | px=" + r[2] + " chg=" + r[3]
                    + " turn=" + r[4] + " ind=" + r[5] + " | amt=" + (r.length > 7 ? r[7] : ""));
        }
    }
}
