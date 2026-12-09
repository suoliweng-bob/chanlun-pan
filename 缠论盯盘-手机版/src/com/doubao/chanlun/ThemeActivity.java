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
                + "\n主力净流入（当日累计）在板块页的板块体检里按成分加总，这里不重复算"
                + "\n热度分是四项百分位加权＝相对排名，不等于在涨：≥80 分而当日中位为负的，行尾标 ⚠ 相对强·绝对弱")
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
                    list.addView(chainBlock(chs.get(c), th));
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

    /**
     * 11.9.1 / 11.9.3：产业链分环版式。一行内塞「上游 A → 中游 B → 下游 C」读起来要横着数，
     * 改成每个环节一行（环节名固定窄列），环节里的主题名做成可点的小胶囊——点一下直接跳过去看，
     * 不用退回去再翻。当前主题所在环节标「本环」并高亮，别的环节一律冷色，不做强弱暗示。
     */
    LinearLayout chainBlock(BoardHot.Ring own, BoardHot.T cur) {
        List<BoardHot.Ring> rs = BoardHot.ringsOf(own.chain);
        int idx = rs.indexOf(own);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(2), dp(8), dp(8));
        box.setBackground(Ui.bg(Palette.CARD2, Palette.LINE, Ui.R_BTN, this));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(6);
        blp.bottomMargin = dp(6);
        box.setLayoutParams(blp);

        TextView hd = new TextView(this);
        hd.setText(Words.CHAIN + " · " + own.chain + "  ·  点主题名直达");
        hd.setTextSize(10.5f);
        hd.setTextColor(Palette.TXT5);
        hd.setPadding(0, dp(4), 0, dp(3));
        box.addView(hd);

        for (int i = 0; i < rs.size(); i++) {
            final BoardHot.Ring r = rs.get(i);
            boolean here = i == idx;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(2), 0, dp(2));

            TextView lb = new TextView(this);
            lb.setText(r.label);
            lb.setTextSize(10.5f);
            lb.setTextColor(here ? Palette.KEY : Palette.TXT5);
            lb.setWidth(dp(30));
            row.addView(lb);

            for (int k = 0; k < r.ids.size(); k++) {
                final BoardHot.T t = BoardHot.theme(r.ids.get(k));
                if (t == null) continue;
                boolean self = here && t.id.equals(cur.id);
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.HORIZONTAL);
                cell.setGravity(Gravity.CENTER_VERTICAL);
                cell.setPadding(dp(6), dp(3), dp(6), dp(3));
                cell.setBackground(Ui.bg(self ? Palette.TINT_KEY : Palette.ROW,
                        self ? Palette.KEY_40 : Palette.FLAT_LINE, Ui.R_CHIP, this));
                TextView nm = new TextView(this);
                nm.setText(t.shortName());
                nm.setTextSize(11);
                nm.setTextColor(self ? Palette.KEY : Palette.ACCENT);
                cell.addView(nm);
                TextView pc = new TextView(this);
                pc.setText(" " + Num.pct(t.m1));
                pc.setTextSize(11);
                pc.setTextColor(Num.c(t.m1));
                cell.addView(pc);
                if (self) {
                    TextView me = new TextView(this);
                    me.setText(" " + Words.THIS_RING);
                    me.setTextSize(10.5f);
                    me.setTextColor(Palette.KEY);
                    cell.addView(me);
                }
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.rightMargin = dp(5);
                cell.setLayoutParams(clp);
                if (!self) {
                    cell.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { openTheme(t.id); }
                    });
                }
                row.addView(cell);
            }
            box.addView(row);
        }

        if (idx >= 0 && idx < rs.size() - 1) {
            double dn = ringAvg(rs.get(idx + 1));
            if (!Double.isNaN(dn) && !Double.isNaN(cur.m1)) {
                double d = dn - cur.m1;
                TextView ft = new TextView(this);
                ft.setText("下一环节比本环" + (d >= 0 ? "强 " : "弱 ") + Fmt.fmt(Math.abs(d), 2)
                        + "pct（同日同链中位涨幅之差，仅陈列，不作预测）");
                ft.setTextSize(10.5f);
                ft.setTextColor(Palette.TXT5);
                ft.setPadding(0, dp(2), 0, 0);
                box.addView(ft);
            }
        }
        return box;
    }

    /** 点链上的主题名 → 开这个主题的主题页（新开一层，返回还是原来那条链） */
    void openTheme(String id) {
        try {
            Intent it = new Intent(this, ThemeActivity.class);
            it.putExtra("theme", id);
            it.putExtra("mode", mode);
            startActivity(it);
        } catch (Throwable ignore) { }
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
        v.setTextColor(valueColor(th.m1, th.m5, th.zt, th.onb, th.score));
        l1.addView(v);
        r.addView(l1);

        TextView l2 = new TextView(this);
        // 11.9.4：一行里 5 个数字，格式全走 Num —— 谁带符号、谁给几位、谁带单位由口径定，页面不再各写
        l2.setText("5日 " + Num.pct(th.m5) + " ｜ 上涨 " + Num.share(th.up)
                + " ｜ 额 " + Num.amt(th.amt) + " ｜ 涨停 " + Num.cnt(th.zt, "家")
                + " ｜ 在榜 " + Num.cnt(th.onb) + "/5 天 ｜ 热度 " + Num.cnt(th.score)
                + (relStrongAbsWeak(th.score, th.m1, th.m5) ? " ｜ ⚠ 相对强·绝对弱" : ""));
        l2.setTextSize(10.5f);
        l2.setTextColor(relStrongAbsWeak(th.score, th.m1, th.m5) ? Palette.WARN : Palette.TXT4);
        l2.setPadding(0, dp(3), 0, 0);
        // 11.9.8：六个数字一行放不下时原来直接省略号截断（「额 266.6亿...」后面的涨停/在榜/热度全看不到）。
        // 允许折成两行——被截掉的信息等于没有，折行至少读得到。
        l2.setSingleLine(false);
        l2.setMaxLines(2);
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
        m.setText(Words.COMP + " " + Num.cnt(b.n) + " ｜ 5日 " + Num.pct(b.m5) + " ｜ 上涨 "
                + Num.share(b.up) + " ｜ 额 " + Num.amt(b.amt) + " ｜ 涨停 " + Num.cnt(b.zt)
                + " ｜ 热度 " + Num.cnt(b.score)
                + (relStrongAbsWeak(b.score, b.m1, b.m5) ? " ｜ ⚠ 相对强·绝对弱" : ""));
        m.setTextSize(10.5f);
        m.setTextColor(relStrongAbsWeak(b.score, b.m1, b.m5) ? Palette.WARN : Palette.TXT5);
        // 11.9.8：同上，板块行也不再省略号截断
        m.setSingleLine(false);
        m.setMaxLines(2);
        box.addView(m);
        r.addView(box, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setText(Num.pct(b.m1));
        v.setTextSize(12);
        v.setTextColor(Num.c(b.m1));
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

    /**
     * 12-10（P2）：热度是「涨幅 / 额环比 / 上涨占比 / 涨停」四项百分位加权，它只说明这块在
     * 全市场里排得靠前，不说明它在涨。分数 ≥80 而当日中位或 5 日为负，就是「相对强、绝对弱」——
     * 这种票买进去照样亏，必须显式标出来，不能让 92 分看起来像利好。
     */
    boolean relStrongAbsWeak(double score, double m1, double m5) {
        return score >= 80 && (m1 < 0 || m5 < 0);
    }

    String valueText(double m1, double amt, int zt, int onb, double score) {
        if (Words.MODE_AMT.equals(mode)) return Num.amt(amt);
        if ("涨停".equals(mode)) return Num.cnt(zt, "家");
        if (Words.MODE_ONB.equals(mode)) return Num.cnt(onb, "天");
        if (Words.MODE_SCORE.equals(mode)) return Num.cnt(score) + " 分";
        return Num.pct(m1);
    }

    int valueColor(double m1, double m5, int zt, int onb, double score) {
        if (Words.MODE_AMT.equals(mode)) return Palette.TXT0;
        if ("涨停".equals(mode)) return zt > 0 ? Palette.UP : Palette.TXT3;
        if (Words.MODE_ONB.equals(mode)) return onb >= 3 ? Palette.KEY : Palette.TXT2;
        // 12-10（P2）：≥80 分但绝对口径为负时染告警色——金色是「可以动手」，这种局面不该给金
        if (Words.MODE_SCORE.equals(mode)) {
            // 12-10：当日中位为负、或 5 日为负，都算「绝对口径不成立」（电机Ⅲ 今天 98.7 分但 5 日 -1.64）
            if (relStrongAbsWeak(score, m1, m5)) return Palette.WARN;
            return score >= 60 ? Palette.KEY : Palette.TXT2;
        }
        return Num.c(m1);
    }
}
