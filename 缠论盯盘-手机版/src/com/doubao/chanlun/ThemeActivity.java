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
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 11.9.0：板块热度页。两层往下钻：
 *   大主题（18 个，首页那 5 格的"再聚一层"）→ 三级细分板块（397 个里参评的 189 个）→ 板块页（BlockActivity）。
 *
 * 排序口径与首页同一套五个榜单，页内可切；热度分可展开看四项原始值，不做不透明打分。
 */
public class ThemeActivity extends Activity {

    /** 12-10：主题个股的口径筛选。0 全部 / 1 净流入 ≥0.5亿 / 2 净流出 ≥0.5亿 / 3 只看名单 */
    int stkMode = 0;

    LinearLayout list, tabs;
    TextView sortTv;
    TextView head;
    String mode = "最强";
    String only = "";
    String tSort = "";          // "" 榜单口径 / "m1" 当日涨幅 / "m5" 5日涨幅（只换排序，不换榜单）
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
        TextView back = Ui.tap(new TextView(this));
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

        // 11.24.1：榜单口径之外的独立排序——「今天谁最强 / 5 日谁最强」直接排，不用先切榜单。
        LinearLayout tr = new LinearLayout(this);
        tr.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        trlp.topMargin = dp(6);
        tr.setLayoutParams(trlp);
        sortTv = new TextView(this);
        sortTv.setTextSize(11);
        sortTv.setTextColor(Palette.TXT4);
        sortTv.setPadding(dp(10), dp(4), dp(10), dp(4));
        sortTv.setBackground(Ui.bg(Palette.ROW, Palette.FLAT_LINE, Ui.R_CHIP, this));
        sortTv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickThemeSort(); }
        });
        tr.addView(sortTv);
        root.addView(tr);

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
        // 11.24.0：页头原来 5 行说明（口径+算法+跳转指引）把榜单压到第二屏，收成 2 行：
        // 第一行给数据日期与当前榜单口径，第二行只留「怎么往下钻」。算法细节挪到热度弹层与板块页。
        head.setText(BoardHot.ok() ? (BoardHot.head() + " ｜ " + mode + "：" + BoardHot.modeTip(mode)
                + "\n点主题展开三级板块，再点板块进板块页 · 行尾 ⚠＝相对强绝对弱")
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
        if (sortTv != null) sortTv.setText("排序：" + sortName() + " ▾");
        List<BoardHot.T> ts = BoardHot.themes(mode);
        if (tSort.length() > 0) {
            // 复制一份再排——BoardHot.themes 返回的是内部清单，就地排会影响首页那一格
            ts = new ArrayList<BoardHot.T>(ts);
            Collections.sort(ts, new Comparator<BoardHot.T>() {
                @Override public int compare(BoardHot.T a, BoardHot.T b) {
                    double x = "m5".equals(tSort) ? a.m5 : a.m1;
                    double y = "m5".equals(tSort) ? b.m5 : b.m1;
                    return Double.compare(y, x);
                }
            });
        }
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
                addThemeStocks(th);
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

    /**
     * 12-10（B 案）：主题展开后直接给「这个主题里的票」，不用再点细分板块。
     * 排序口径＝量化资金的当日操作：先名单命中（产线今天押的），再按主力净额大小；
     * 每行写清它属于哪个细分板块、净额多少、今天是否上榜（席位性质），点票进详情。
     * 数据全部本地表（board.json 成分 + stockflow 盘后净额 + lhb 上榜），不联网、不推测。
     */
    void addThemeStocks(BoardHot.T th) {
        final String[] SNm = {"全部", "净流入 ≥0.5亿", "净流出 ≥0.5亿", "只看名单"};
        try { StockFlow.load(this); } catch (Throwable ignore) { }
        try { Lhb.load(this); } catch (Throwable ignore) { }
        final java.util.HashMap<String, String[]> M = new java.util.HashMap<String, String[]>();
        java.util.List<BoardHot.B> bs0 = BoardHot.boards(th.id, mode);
        for (int i = 0; i < bs0.size(); i++) {
            BoardHot.B b = bs0.get(i);
            java.util.List<org.json.JSONObject> mem = Data.peers(this, b.name, null);
            for (int k = 0; k < mem.size(); k++) {
                org.json.JSONObject o = mem.get(k);
                String cd = o.optString("code", "");
                if (cd.length() != 6 || M.containsKey(cd)) continue;
                M.put(cd, new String[]{o.optString("name", cd), b.name, ""});
            }
        }
        if (M.isEmpty()) return;
        // 名单命中：以产线今日名单集为准（Data.PKP）
        java.util.HashSet<String> pk = new java.util.HashSet<String>();
        try {
            synchronized (Data.PKP) {
                for (int i = 0; i < Data.PKP.size(); i++) pk.add(Data.PKP.get(i).optString("code", ""));
            }
        } catch (Throwable ignore) { }
        final java.util.HashMap<String, Double> NV = new java.util.HashMap<String, Double>();
        double sum = 0; int inN = 0, outN = 0;
        for (java.util.Map.Entry<String, String[]> e : M.entrySet()) {
            double v = StockFlow.net(e.getKey());
            NV.put(e.getKey(), v);
            if (!Double.isNaN(v)) { sum += v; if (v > 0) inN++; else if (v < 0) outN++; }
        }
        java.util.List<String> codes = new java.util.ArrayList<String>(M.keySet());
        java.util.Collections.sort(codes, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                boolean pa = pk.contains(a), pb = pk.contains(b);
                if (pa != pb) return pa ? -1 : 1;
                double x = NV.containsKey(a) ? NV.get(a) : Double.NaN;
                double y = NV.containsKey(b) ? NV.get(b) : Double.NaN;
                boolean nx = Double.isNaN(x) || Double.isInfinite(x);
                boolean ny = Double.isNaN(y) || Double.isInfinite(y);
                if (nx && ny) return a.compareTo(b);
                if (nx) return 1;
                if (ny) return -1;
                return Double.compare(y, x);
            }
        });

        // 12-10：按口径先裁一遍，再排「流入前 12」与「流出前三」
        if (stkMode != 0) {
            java.util.Iterator<String> it0 = codes.iterator();
            while (it0.hasNext()) {
                String cd = it0.next();
                double v = NV.containsKey(cd) ? (NV.get(cd) == null ? Double.NaN : NV.get(cd)) : Double.NaN;
                if (stkMode == 3) { if (!pk.contains(cd)) it0.remove(); continue; }
                if (Double.isNaN(v)) { it0.remove(); continue; }
                if (stkMode == 1 && v < 0.5) it0.remove();
                if (stkMode == 2 && v > -0.5) it0.remove();
            }
            if (codes.isEmpty()) {
                LinearLayout boxE = new LinearLayout(this);
                boxE.setOrientation(LinearLayout.VERTICAL);
                boxE.setPadding(dp(10), dp(2), dp(10), dp(6));
                TextView e = new TextView(this);
                e.setText("这个主题下没有满足「" + SNm[stkMode] + "」的票（产线盘后口径，阈值 0.5 亿）");
                e.setTextSize(11);
                e.setTextColor(Palette.TXT5);
                e.setPadding(dp(2), dp(6), dp(2), dp(6));
                boxE.addView(e);
                list.addView(boxE);
                return;
            }
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(2), dp(10), dp(6));

        // 12-10：口径胶囊。钱多钱少要能筛，「0.5 亿」是按票均量取的档位：
        // 一只票当日主力净额过 0.5 亿，才算有方向；不到的都是噪音，混在 222 只里没法看。
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, 0, 0, dp(3));
        for (int i = 0; i < SNm.length; i++) {
            final int si = i;
            boolean on = stkMode == i;
            TextView ch = new TextView(this);
            ch.setText(SNm[i]);
            ch.setTextSize(10.5f);
            ch.setTextColor(on ? Palette.KEY : Palette.TXT4);
            ch.setPadding(dp(8), dp(3), dp(8), dp(3));
            ch.setBackground(Ui.bg(on ? Palette.TINT_KEY : Palette.ROW,
                    on ? Palette.KEY_40 : Palette.FLAT_LINE, Ui.R_CHIP, this));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(5);
            ch.setLayoutParams(clp);
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { stkMode = si; render(); }
            });
            chips.addView(ch);
        }
        box.addView(chips);

        TextView hd = new TextView(this);
        hd.setText("本主题个股 · 先名单后资金" + (stkMode == 0 ? "" : " · " + SNm[stkMode]) + " ｜ 共 "
                + (stkMode == 0 ? M.size() : codes.size()) + " 只"
                + (StockFlow.ok() ? " ｜ 净流入 " + inN + " · 净流出 " + outN
                   + " · 合计 " + Num.amtSigned(sum) + "（" + StockFlow.date() + " 盘后）"
                   : " ｜ 资金表未落地，只按名单/代码排"));
        hd.setTextSize(11);
        hd.setTextColor(Palette.TXT3);
        hd.setPadding(0, dp(2), 0, dp(3));
        hd.setLineSpacing(dp(2), 1f);
        box.addView(hd);


        // 12-10：只给「流入前 12」会把净流出最大的那几只挡住（圣邦今天 -3.55 亿，在前 12 里根本看不到）。
        // 补一行「净流出前三」——量化资金的操作是双向的，只报流入等于只讲一半。
        java.util.List<String> outs = new java.util.ArrayList<String>();
        for (java.util.Map.Entry<String, Double> e : NV.entrySet())
            if (e.getValue() != null && !Double.isNaN(e.getValue()) && e.getValue() < 0) outs.add(e.getKey());
        java.util.Collections.sort(outs, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) { return Double.compare(NV.get(a), NV.get(b)); }
        });
        if (!outs.isEmpty() && stkMode != 1) {
            StringBuilder ob = new StringBuilder("净流出前三：");
            int lim = Math.min(3, outs.size());
            for (int i = 0; i < lim; i++) {
                if (i > 0) ob.append("、");
                String[] mt = M.get(outs.get(i));
                ob.append(mt == null ? outs.get(i) : mt[0]).append(" ").append(Num.amtSigned(NV.get(outs.get(i))));
            }
            TextView ot = new TextView(this);
            ot.setText(ob.toString());
            ot.setTextSize(10.5f);
            ot.setTextColor(Palette.TXT4);
            ot.setPadding(0, 0, 0, dp(3));
            ot.setLineSpacing(dp(2), 1f);
            box.addView(ot);
        }

        final int CAP0 = 12;
        int shown = Math.min(CAP0, codes.size());
        for (int i = 0; i < shown; i++) box.addView(themeStockRow(codes.get(i), M.get(codes.get(i)), pk, NV));
        if (codes.size() > CAP0) {
            final java.util.List<String> rest = codes.subList(CAP0, codes.size());
            final TextView more = new TextView(this);
            more.setText("展开其余 " + rest.size() + " 只");
            more.setTextSize(11);
            more.setTextColor(Palette.ACCENT);
            more.setPadding(dp(2), dp(4), dp(2), dp(6));
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int at = box.indexOfChild(more);
                    if (at < 0) return;
                    for (int k = 0; k < rest.size(); k++)
                        box.addView(themeStockRow(rest.get(k), M.get(rest.get(k)), pk, NV), at + k);
                    box.removeView(more);
                }
            });
            box.addView(more);
        }
        list.addView(box);
    }

    View themeStockRow(final String code, String[] meta, java.util.HashSet<String> pk,
                       java.util.HashMap<String, Double> nv) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(2), dp(4), dp(2), dp(4));

        TextView n = new TextView(this);
        StringBuilder sb = new StringBuilder();
        sb.append(meta[0]).append("  ").append(code);
        String tg = pk.contains(code) ? "名单" : "";
        Lhb.F lf = Lhb.ok() ? Lhb.of(code) : null;
        String vd = lf == null ? "" : Lhb.verdict(lf);
        int dot = vd.indexOf(" · ");
        if (dot > 0) vd = vd.substring(0, dot);
        sb.append(" ｜ ").append(meta[1]);
        if (!tg.isEmpty()) sb.append(" ｜ 名单");
        if (!vd.isEmpty()) sb.append(" ｜ 榜·").append(vd);
        n.setText(sb.toString());
        n.setTextSize(11.5f);
        n.setTextColor(pk.contains(code) ? Palette.KEY : Palette.TXT2);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(n, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        double v = nv.containsKey(code) ? nv.get(code) : Double.NaN;
        TextView val = new TextView(this);
        val.setText(Double.isNaN(v) ? "--" : Num.amtSigned(v));
        val.setTextSize(11.5f);
        val.setTextColor(Double.isNaN(v) ? Palette.TXT5 : Num.c(v));
        r.addView(val);

        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v2) {
                try { startActivity(Router.detail(ThemeActivity.this, Data.BID, code)); }
                catch (Throwable ignore) { }
            }
        });
        return r;
    }

    String sortName() {
        if ("m1".equals(tSort)) return "当日涨幅";
        if ("m5".equals(tSort)) return "5日涨幅";
        return "榜单口径";
    }

    /** 11.24.1：独立排序弹层 */
    void pickThemeSort() {
        final String[] nm = {"榜单口径（当前榜单）", "当日涨幅", "5日涨幅"};
        final String[] key = {"", "m1", "m5"};
        int cur = "m1".equals(tSort) ? 1 : ("m5".equals(tSort) ? 2 : 0);
        new android.app.AlertDialog.Builder(this).setTitle("主题排序")
                .setSingleChoiceItems(nm, cur, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        tSort = key[which];
                        d.dismiss();
                        render();
                    }
                }).setNegativeButton("取消", null).show();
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
        // 11.24.0：原来 6 个数字挤两行，跟右侧那个主数字（按榜单口径变）还有重复。
        // 主题层只留「5日 / 上涨 / 额」三格；涨停、在榜、热度分到展开后的板块行里看。
        l2.setText("5日 " + Num.pct(th.m5) + " ｜ 上涨 " + Num.share(th.up)
                + " ｜ 额 " + Num.amt(th.amt)
                + (relStrongAbsWeak(th.score, th.m1, th.m5) ? " ｜ ⚠ 相对强·绝对弱" : ""));
        l2.setTextSize(10.5f);
        l2.setTextColor(relStrongAbsWeak(th.score, th.m1, th.m5) ? Palette.WARN : Palette.TXT4);
        l2.setPadding(0, dp(3), 0, 0);
        // 11.9.8：六个数字一行放不下时原来直接省略号截断（「额 266.6亿...」后面的涨停/在榜/热度全看不到）。
        // 允许折成两行——被截掉的信息等于没有，折行至少读得到。
        l2.setSingleLine(true);
        l2.setEllipsize(TextUtils.TruncateAt.END);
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

        // T8/G12：资金节奏（连续同向）+ 名次 Δ + 量价背离；序列缺档不显，样本不足不称连续。
        View rhy = rhyRow(b);
        if (rhy != null) box.addView(rhy);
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
                    Intent it = Router.block(ThemeActivity.this);
                    it.putExtra("bk", b.name);
                    startActivity(it);
                } catch (Throwable ignore) { }
            }
        });
        return r;
    }

    /** T8/G12：板块资金节奏次行。连续同向天数 / 名次 Δ（昨−今，正=上升）/ 量价背离；缺档返回 null 不画。 */
    private View rhyRow(final BoardHot.B b) {
        BoardFlow.F bf = BoardFlow.of(b.name);
        BoardFlow.Rhy rh = BoardFlow.rhy(b.name);
        ArrayList<String> parts = new ArrayList<String>();
        if (rh.sn > 0) {
            if (rh.st == 0) parts.add("—");
            else if (rh.sd == 0) parts.add("净额持平");
            else if (rh.st >= 2 && rh.sn >= 3) parts.add("连" + rh.st + (rh.sd > 0 ? "日净流入" : "日净流出"));
            else parts.add("单日" + (rh.sd > 0 ? "净流入" : "净流出"));
        }
        if (rh.dk != null) {
            if (rh.dk > 0) parts.add("名次 ▲" + rh.dk);
            else if (rh.dk < 0) parts.add("名次 ▼" + Math.abs(rh.dk));
            else parts.add("名次持平");
        }
        boolean div = false;
        if (bf != null && !Double.isNaN(bf.mf) && bf.mf != 0) {
            if (b.m1 > 0 && bf.mf < 0) { parts.add("⚠ 价涨钱出"); div = true; }
            else if (b.m1 < 0 && bf.mf > 0) { parts.add("⚠ 价跌钱进"); div = true; }
        }
        if (parts.isEmpty()) return null;
        TextView t = new TextView(this);
        t.setTextSize(9.5f);
        t.setTextColor(div ? Palette.WARN : Palette.TXT5);
        t.setPadding(0, dp(1), 0, 0);
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(" ｜ ");
            sb.append(p);
        }
        t.setText(sb.toString());
        return t;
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

    // 11.18.4：远端表落地即重画（板块热度/板块资金/席位这些都走这条路）。
    // 以前只在 onCreate 读一次表，static ok 一为真就不再重读，页面会一直停在旧日期。
    long seenStamp = 0;
    Runnable landHk = null;

    @Override protected void onResume() {
        super.onResume();
        if (landHk == null) landHk = new Runnable() {
            @Override public void run() {
                // 已经在关/已重建过的那一份不再重画（拉表回执里自己会 recreate 一次）
                if (isFinishing()) return;
                try { recreate(); } catch (Throwable ignore) { }
            }
        };
        WrSync.watchLand(landHk);
        if (seenStamp == 0) seenStamp = WrSync.STAMP;
        else if (seenStamp != WrSync.STAMP) { seenStamp = WrSync.STAMP; recreate(); }
    }

    @Override protected void onPause() {
        super.onPause();
        if (landHk != null) WrSync.unwatchLand(landHk);
    }
}
