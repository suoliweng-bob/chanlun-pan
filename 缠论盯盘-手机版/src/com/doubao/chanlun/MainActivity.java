package com.doubao.chanlun;

import android.app.Activity;
import android.os.Bundle;

/**
 * 8.14.0 启动分派（壳）：按上次选择的口径，直接进对应那套首页。
 *
 * 8.39.0：页面已合并成一套（St*），口径由 Data.BID 决定，不再有两份同构实现。
 * 这类只做分派、不承载任何业务——否则以后两套首页差一点就要在两个 1.5k 行的类里对着改。
 * 想换口径：在任意页点口径条（或说明条），会跳到同一功能面的另一套，不必退回这里。
 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        Crash.note("首页入口");
        super.onCreate(b);
        Crash.install(this);
        // 10.7.4：上次崩过就先把堆栈摊在首页——否则「直接退出」我一行线索都没有
        String last = Crash.last(this);
        if (!last.isEmpty()) {
            android.widget.ScrollView sv = new android.widget.ScrollView(this);
            sv.setBackgroundColor(Palette.BG);
            android.widget.LinearLayout box = new android.widget.LinearLayout(this);
            box.setOrientation(android.widget.LinearLayout.VERTICAL);
            box.setPadding(36, 60, 36, 60);
            android.widget.TextView tv = new android.widget.TextView(this);
            tv.setText("上次启动崩溃，堆栈如下：\n\n" + last);
            tv.setTextSize(11f);
            tv.setTextColor(Palette.TXT2);
            tv.setTextIsSelectable(true);
            box.addView(tv);
            android.widget.Button go = new android.widget.Button(this);
            go.setText("清除记录，继续进入");
            go.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    Crash.clear(MainActivity.this);
                    recreate();
                }
            });
            box.addView(go);
            sv.addView(box);
            setContentView(sv);
            return;
        }
        int bm = Store.prefs(this).getInt("bi_mode", -1);
        startActivity(Router.same(this, bm == 1 ? 1 : 0, Router.K_MAIN));
        finish();
    }
}
