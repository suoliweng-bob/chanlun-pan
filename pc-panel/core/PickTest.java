package com.doubao.chanlun;

import android.content.Context;

import java.io.File;

/** 临时探针：单独跑一次本机选股，看耗时和产出结构 */
public class PickTest {
    public static void main(String[] a) throws Exception {
        File base = new File(a[0]);
        File assets = new File(a[1]);
        Context.init(base, assets);
        Context ctx = new Context(base);
        Store.setPool(ctx, a.length > 2 ? a[2] : "300118:observe:0");

        long t0 = System.currentTimeMillis();
        PickLocal.run(ctx, "man");
        while (PickLocal.isRunning() && System.currentTimeMillis() - t0 < 300000) {
            Thread.sleep(300);
        }
        long ms = System.currentTimeMillis() - t0;
        String js = Store.prefs(ctx).getString("pick_local_json", "");
        System.out.println("PICK ms=" + ms + " stage=" + PickLocal.stage() + " len=" + js.length());
        System.out.println(js.length() > 2000 ? js.substring(0, 2000) : js);
    }
}
