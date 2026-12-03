package dev.jumaoqaq.toolbox.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 文字与公式混排的 View。
 *
 * <p>用 {@code $...$} 包起来的片段按 LaTeX 排版（分式、根号、上下标都会真正画出来），
 * 其余按普通文本画；{@code \n} 强制换行，超宽的行自动折行。
 */
public class TexRich extends View {

    static class Tok {
        String text;
        String tex;
        Tex.Box math;
        float w, asc, desc;
        boolean br;
    }

    static class Row {
        final List<Tok> toks = new ArrayList<Tok>();
        float w, asc, desc;
    }

    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float size;
    private final float lineGap;
    private final int color;

    private String src = "";
    private final List<Tok> toks = new ArrayList<Tok>();
    private final List<Row> rows = new ArrayList<Row>();
    private float laidWidth = -1;

    public TexRich(Context c, float sp, int color) {
        super(c);
        TexPaint.init();
        this.color = color;
        tp.setColor(color);
        tp.setSubpixelText(true);
        tp.setTypeface(Typeface.DEFAULT);
        size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                c.getResources().getDisplayMetrics());
        tp.setTextSize(size);
        lineGap = size * 0.68f;
    }

    public void setSource(String s) {
        String v = s == null ? "" : s;
        if (v.equals(src)) return;
        src = v;
        tokenize();
        laidWidth = -1;
        requestLayout();
        invalidate();
    }

    /** 当前内容，用来跳过重复排版。 */
    public String source() {
        return src;
    }

    public boolean hasContent() {
        return src.length() > 0;
    }

    public float fontSize() {
        return size;
    }

    // ===================== 拆词 =====================

    private void tokenize() {
        toks.clear();
        StringBuilder buf = new StringBuilder();
        int i = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '$') {
                int j = src.indexOf('$', i + 1);
                if (j < 0) {
                    buf.append(src.substring(i));
                    i = n;
                    break;
                }
                flush(buf);
                String tex = src.substring(i + 1, j);
                Tok t = new Tok();
                t.tex = tex;
                t.math = safe(tex, size);
                if (t.math != null) {
                    t.w = t.math.w;
                    t.asc = t.math.asc;
                    t.desc = t.math.desc;
                } else {
                    t.text = tex;
                    measureText(t);
                }
                toks.add(t);
                i = j + 1;
            } else {
                buf.append(c);
                i++;
            }
        }
        flush(buf);
    }

    private void flush(StringBuilder buf) {
        if (buf.length() == 0) return;
        String s = buf.toString();
        buf.setLength(0);
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\n') {
                Tok t = new Tok();
                t.br = true;
                t.asc = size * 0.72f;
                toks.add(t);
                i++;
                continue;
            }
            int j;
            if (c == ' ') {
                j = i + 1;
            } else if (Tex.cjk(c)) {
                j = i + 1;
            } else {
                j = i;
                while (j < n && !Tex.cjk(s.charAt(j)) && s.charAt(j) != ' '
                        && s.charAt(j) != '\n') {
                    j++;
                }
                if (j == i) j = i + 1;
            }
            Tok t = new Tok();
            t.text = s.substring(i, j);
            measureText(t);
            toks.add(t);
            i = j;
        }
    }

    private void measureText(Tok t) {
        t.w = tp.measureText(t.text);
        Paint.FontMetrics fm = tp.getFontMetrics();
        t.asc = -fm.ascent;
        t.desc = fm.descent;
    }

    private Tex.Box safe(String tex, float em) {
        try {
            return Tex.box(tex, em);
        } catch (Throwable e) {
            return null;
        }
    }

    // ===================== 排版 =====================

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int wMode = MeasureSpec.getMode(wSpec);
        int wSize = MeasureSpec.getSize(wSpec);
        float avail;
        if (wMode == MeasureSpec.UNSPECIFIED) {
            avail = Math.max(1f, widest());
        } else {
            avail = wSize - getPaddingLeft() - getPaddingRight();
            if (avail < 1f) avail = 1f;
        }
        if (Math.abs(avail - laidWidth) > 0.5f) {
            laidWidth = avail;
            layout(avail);
        }
        float h = getPaddingTop() + getPaddingBottom();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            h += r.asc + r.desc + lineGap;
        }
        int width = wMode == MeasureSpec.UNSPECIFIED
                ? (int) Math.ceil(widest()) + getPaddingLeft() + getPaddingRight()
                : wSize;
        setMeasuredDimension(width, Math.max(1, (int) Math.ceil(h)));
    }

    private float widest() {
        float m = 0;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).w > m) m = rows.get(i).w;
        }
        if (m > 0) return m;
        float w = 0;
        for (int i = 0; i < toks.size(); i++) {
            Tok t = toks.get(i);
            if (t.w > m) m = t.w;
            w += t.w;
        }
        return Math.max(m, w);
    }

    private void layout(float avail) {
        rows.clear();
        Row cur = new Row();
        for (int k = 0; k < toks.size(); k++) {
            Tok t = toks.get(k);
            if (t.br) {
                rows.add(cur);
                cur = new Row();
                continue;
            }
            Tok use = t;
            if (t.math != null && t.w > avail) {
                float ratio = avail / t.w * 0.96f;
                Tex.Box small = safe(t.tex, size * ratio);
                if (small != null) {
                    use = new Tok();
                    use.tex = t.tex;
                    use.math = small;
                    use.w = small.w;
                    use.asc = small.asc;
                    use.desc = small.desc;
                }
            }
            if (!cur.toks.isEmpty() && cur.w + use.w > avail) {
                rows.add(cur);
                cur = new Row();
                if (" ".equals(use.text)) continue;
            }
            cur.toks.add(use);
            cur.w += use.w;
            if (use.asc > cur.asc) cur.asc = use.asc;
            if (use.desc > cur.desc) cur.desc = use.desc;
        }
        if (!cur.toks.isEmpty()) rows.add(cur);
    }

    // ===================== 绘制 =====================

    @Override
    protected void onDraw(Canvas c) {
        TexPaint.COLOR = color;
        tp.setColor(color);
        float y = getPaddingTop();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float base = y + r.asc;
            float x = getPaddingLeft();
            for (int k = 0; k < r.toks.size(); k++) {
                Tok t = r.toks.get(k);
                if (t.math != null) {
                    TexPaint.draw(c, t.math, x, base);
                } else if (t.text != null) {
                    c.drawText(t.text, x, base, tp);
                }
                x += t.w;
            }
            y += r.asc + r.desc + lineGap;
        }
    }
}
