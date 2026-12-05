package com.doubao.chanlun;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 11.9.0：板块热度页。两层往下钻：
 *   大主题（18 个，首页那 5 格的"再聚一层"）→ 三级细分板块（397 个里参评的 189 个）→ 板块页（BlockActivity）。
 *
 * 排序口径与首页同一套五个榜单，页内可切；热度分可展开看四项原始值，不做不透明打分。
 */
public class ThemeActivity extends Activity {

    LinearLayout list, tabs;
    TextView head;
    String mode = "最强";
    String only = "";
    final List<String> open = new ArrayList<String>();   // 展开中的主题 id

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        mode = getIntent().getStringExtra("mode") == null ? "最强" : getIntent().getStringExtra("mode");
        only = getIntent().getStringExtra("theme") == null ? "" : getIntent().getStringExtra("theme");
        if (only.length() > 0) open.add(only);
        BoardHot.load(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Palette.BG);
        root.setPadding(dp(14), dp(12), dp(14), dp(14));

        // 标题行
        LinearLayout ttl = new LinearLayout(this);
        ttl.setOrientation(LinearLayout.HORIZONTAL);
        ttl.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(13);
        back.setTextColor(Palette.ACCENT);
        back.setPadding(0, dp(2), dp(10), dp(2));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        ttl.addView(back);
        TextView t = new TextView(this);
        t.setText(only.length() > 0 ? "板块热度 · 主题" : "板块热度 · 18 个大主题");
        t.setTextSize(16);
        t.setTextColor(Palette.TXT1);
        t.setTypeface(null, Typeface.BOLD);
        ttl.addView(t);
        root.addView(ttl);

        head = new TextView(this);
        head.setTextSize(10.5f);
        head.setTextColor(Palette.TXT5);
        head.setPadding(0, dp(5), 0, 0);
        root.addView(head);

        // 榜单切换（横向可滚，五项不挤）
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams hslp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hslp.topMargin = dp(8);
        hs.setLayoutParams(hslp);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(tabs);
        root.addView(hs);

        ScrollView sc = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(8);
        list.setLayoutParams(llp);
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        render();
    }

    void render() {
        head.setText(BoardHot.ok() ? (BoardHot.head() + "\n" + mode + "：" + BoardHot.modeTip(mode)
                + "\n点主题展开三级细分板块，再点板块进板块页（成分 ≥8 只才参评）"
                + "\n主力净流入（当日累计）在板块页的板块体检里按成分加总，这里不重复算")
                : "板块热表（assets/boardhot.json）没读到，重装当前版本");
        // 榜单
        tabs.removeAllViews();
        for (int i = 0; i < BoardHot.MODES.length; i++) {
            final String m = BoardHot.MODES[i];
            boolean on = m.equals(mode);
            TextView c = new TextView(this);
            c.setText(m);
            c.setTextSize(11);
            c.setTextColor(on ? Palette.KEY : Palette.TXT4);
            c.setPadding(dp(10), dp(4), dp(10), dp(4));
            c.setBackground(Ui.bg(on ? Palette.TINT_KEY : Palette.ROW,
                    on ? Palette.KEY_40 : Palette.FLAT_LINE, Ui.R_CHIP, this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            c.setLayoutParams(lp);
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { mode = m; render(); }
            });
            tabs.addView(c);
        }

        list.removeAllViews();
        if (!BoardHot.ok()) return;
        List<BoardHot.T> ts = BoardHot.themes(mode);
        for (int i = 0; i < ts.size(); i++) {
            final BoardHot.T th = ts.get(i);
            if (only.length() > 0 && !only.equals(th.id)) continue;
            list.addView(themeRow(th));
            if (open.contains(th.id)) {
                TextView cp = new TextView(this);
                cp.setText(th.comp + "\n成分 " + th.n + " 只 ｜ 参评板块 " + th.nb + " 个");
                cp.setTextSize(10.5f);
                cp.setTextColor(Palette.TXT5);
                cp.setPadding(dp(10), dp(2), dp(6), dp(6));
                list.addView(cp);
                // 11.9.1：产业链上下游（显式链映射，只陈列不推断）
                List<BoardHot.Ring> chs = BoardHot.chainOf(th.id);
                for (int c = 0; c < chs.size(); c++) {
                    TextView cw = new TextView(this);
                    cw.setText(chainText(chs.get(c), th));
                    cw.setTextSize(10.5f);
                    cw.setTextColor(Palette.TXT4);
                    cw.setPadding(dp(10), 0, dp(6), dp(7));
                    cw.setLineSpacing(dp(1), 1f);
                    list.addView(cw);
                }
                List<BoardHot.B> bs = BoardHot.boards(th.id, mode);
                if (bs.isEmpty()) {
                    TextView e = new TextView(this);
                    e.setText("这个主题下没有参评板块：成分不足 8 只的不进榜单");
                    e.setTextSize(11);
                    e.setTextColor(Palette.TXT5);
                    e.setPadding(dp(16), dp(2), dp(6), dp(8));
                    list.addView(e);
                }
                for (BoardHot.B bb : bs) list.addView(boardRow(bb));
            }
        }
    }

    /** 11.9.1：这条链的上游→本环→下游各自多少，再给一句「下一环节比本环强/弱多少」。
     *  只做同日同链的中位涨幅对比，不写「下一环节会不会跟上」这类预测。 */
    String chainText(BoardHot.Ring own, BoardHot.T cur) {
        List<BoardHot.Ring> rs = BoardHot.ringsOf(own.chain);
        int idx = rs.indexOf(own);
        StringBuilder b = new StringBuilder();
        b.append("传导 ").append(own.chain).append("：");
        for (int i = 0; i < rs.size(); i++) {
            BoardHot.Ring r = rs.get(i);
            if (i > 0) b.append("  →  ");
            b.append(r.label).append(' ');
            boolean any = false;
            for (int k = 0; k < r.ids.size(); k++) {
                BoardHot.T t = BoardHot.theme(r.ids.get(k));
                if (t == null) continue;
                if (any) b.append(" / ");
                b.append(t.shortName()).append(' ').append(BoardHot.pct(t.m1));
                if (i == idx && t.id.equals(cur.id)) b.append("（本环）");
                any = true;
            }
        }
        if (idx >= 0 && idx < rs.size() - 1) {
            double dn = ringAvg(rs.get(idx + 1));
            if (!Double.isNaN(dn) && !Double.isNaN(cur.m1)) {
                double d = dn - cur.m1;
                b.append("\n下一环节比本环").append(d >= 0 ? "强 " : "弱 ")
                        .append(Fmt.fmt(Math.abs(d), 2))
                        .append("pct（同日同链中位涨幅之差，仅陈列，不作预测）");
            }
        }
        return b.toString();
    }

    double ringAvg(BoardHot.Ring r) {
        double sum = 0;
        int n = 0;
        for (int i = 0; i < r.ids.size(); i++) {
            BoardHot.T t = BoardHot.theme(r.ids.get(i));
            if (t == null) continue;
            sum += t.m1;
            n++;
        }
        return n == 0 ? Double.NaN : sum / n;
    }

    LinearLayout themeRow(final BoardHot.T th) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(10), dp(9), dp(10), dp(9));
        r.setBackground(Ui.bg(open.contains(th.id) ? Palette.CARD2 : Palette.ROW,
                open.contains(th.id) ? Palette.KEY_40 : Palette.LINE, Ui.R_BTN, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        r.setLayoutParams(lp);

        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = new TextView(this);
        n.setText(th.name);
        n.setTextSize(13);
        n.setTextColor(Palette.TXT1);
        n.setTypeface(null, Typeface.BOLD);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        l1.addView(n, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = new TextView(this);
        v.setText(valueText(th.m1, th.amt, th.zt, th.onb, th.score));
        v.setTextSize(13);
        v.setTextColor(valueColor(th.m1, th.zt, th.onb, th.score));
        l1.addView(v);
        r.addView(l1);

        TextView l2 = new TextView(this);
        l2.setText("5日 " + BoardHot.pct(th.m5) + " ｜ 上涨 " + Fmt.fmt(th.up, 1) + "%"
                + " ｜ 额 " + Fmt.fmt(th.amt, 0) + "亿 ｜ 涨停 " + th.zt + " 家"
                + " ｜ 在榜 " + th.onb + "/5 天 ｜ 热度 " + Fmt.fmt(th.score, 0));
        l2.setTextSize(10.5f);
        l2.setTextColor(Palette.TXT4);
        l2.setPadding(0, dp(3), 0, 0);
        r.addView(l2);

        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (only.length() > 0) return;      // 单主题视图不再折叠，避免点一下全没了
                if (open.contains(th.id)) open.remove(th.id); else open.add(th.id);
                render();
            }
        });
        return r;
    }

    LinearLayout boardRow(final BoardHot.B b) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(3);
        r.setLayoutParams(lp);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView n = new TextView(this);
        n.setText(b.name);
        n.setTextSize(12);
        n.setTextColor(Palette.TXT2);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(n);
        TextView m = new TextView(this);
        m.setText("成分 " + b.n + " ｜ 5日 " + BoardHot.pct(b.m5) + " ｜ 上涨 "
                + Fmt.fmt(b.up, 1) + "% ｜ 额 " + Fmt.fmt(b.amt, 0) + "亿 ｜ 涨停 " + b.zt
                + " ｜ 热度 " + Fmt.fmt(b.score, 0));
        m.setTextSize(10.5f);
        m.setTextColor(Palette.TXT5);
        m.setSingleLine(true);
        m.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(m);
        r.addView(box, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setText(BoardHot.pct(b.m1));
        v.setTextSize(12);
        v.setTextColor(b.m1 >= 0 ? Palette.UP : Palette.DOWN);
        r.addView(v);

        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent it = new Intent(ThemeActivity.this, BlockActivity.class);
                    it.putExtra("bk", b.name);
                    startActivity(it);
                } catch (Throwable ignore) { }
            }
        });
        return r;
    }

    String valueText(double m1, double amt, int zt, int onb, double score) {
        if ("额度".equals(mode)) return Fmt.fmt(amt, 0) + "亿";
        if ("涨停".equals(mode)) return zt + " 家";
        if ("在榜".equals(mode)) return onb + " 天";
        if ("热度".equals(mode)) return Fmt.fmt(score, 0) + " 分";
        return BoardHot.pct(m1);
    }

    int valueColor(double m1, int zt, int onb, double score) {
        if ("额度".equals(mode)) return Palette.TXT0;
        if ("涨停".equals(mode)) return zt > 0 ? Palette.UP : Palette.TXT3;
        if ("在榜".equals(mode)) return onb >= 3 ? Palette.KEY : Palette.TXT2;
        if ("热度".equals(mode)) return score >= 60 ? Palette.KEY : Palette.TXT2;
        return m1 >= 0 ? Palette.UP : Palette.DOWN;
    }
}
