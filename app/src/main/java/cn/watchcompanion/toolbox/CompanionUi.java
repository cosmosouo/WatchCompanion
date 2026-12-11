package cn.watchcompanion.toolbox;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;

/** Layout and drawing primitives shared by the two screens and their detail sheets. */
final class CompanionUi {
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    final Activity activity;
    final Context context;
    final boolean dark;
    final int paper, surface, elevated, ink, muted, border, accent, accentSoft, onAccent;
    final int good, goodSoft, info, infoSoft, warning, hero, heroLine;

    CompanionUi(Activity activity, String appearance) {
        this.activity = activity;
        int night = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        dark = "dark".equals(appearance) || ("system".equals(appearance) && night == Configuration.UI_MODE_NIGHT_YES);
        context = new ContextThemeWrapper(activity, dark ? R.style.CompanionDark : R.style.CompanionLight);
        paper = tone(0xfff2f0ed, 0xff0d1117);
        surface = tone(0xfffaf8f5, 0xff161d27);
        elevated = tone(0xffffffff, 0xff1b2430);
        ink = tone(0xff161c24, 0xffdfe6ee);
        muted = tone(0xff52606d, 0xffa9b3c0);
        border = tone(0xffd8d3cb, 0xff2d3847);
        accent = tone(0xff6b4a00, 0xffd7ac5d);
        accentSoft = tone(0xffefe5cf, 0xff342e22);
        onAccent = tone(0xffffffff, 0xff211a0e);
        good = tone(0xff256047, 0xff85cfad);
        goodSoft = tone(0xffe1ede4, 0xff20352f);
        info = tone(0xff315f87, 0xff91bde8);
        infoSoft = tone(0xffe3ebf3, 0xff223248);
        warning = tone(0xff8a3d26, 0xffe4a28d);
        hero = tone(0xfff6efdf, 0xff191f27);
        heroLine = tone(0xffd8c7a5, 0xff514736);
    }
    int tone(int light, int night) { return dark ? night : light; }
    int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }
    boolean wideForArtwork() {
        Configuration c = context.getResources().getConfiguration();
        return c.screenWidthDp >= 340 && c.fontScale < 1.28f;
    }
    GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        if (stroke != 0) bg.setStroke(dp(1), stroke);
        return bg;
    }
    private Drawable ripple(int base, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(tone(0x1970521c, 0x2ad7ac5d)),
                shape(base, radius, 0), shape(Color.WHITE, radius, 0));
    }
    void tappable(View view, int base, int radius, Runnable action) {
        view.setBackground(ripple(base, radius));
        view.setFocusable(true);
        view.setOnClickListener(v -> action.run());
    }
    LinearLayout column() {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    LinearLayout row() {
        LinearLayout l = new LinearLayout(context);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    void pad(View v, int x, int y) { v.setPadding(dp(x), dp(y), dp(x), dp(y)); }
    void gap(LinearLayout target, int n) {
        boolean vertical = target.getOrientation() == LinearLayout.VERTICAL;
        target.addView(new Space(context), vertical ? new LinearLayout.LayoutParams(1, dp(n)) : new LinearLayout.LayoutParams(dp(n), 1));
    }
    void weight(LinearLayout target, View child) { target.addView(child, new LinearLayout.LayoutParams(0, WRAP, 1f)); }
    TextView type(String value, int size, int color, int weight) {
        TextView t = new TextView(context);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), weight, false));
        t.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        t.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        return t;
    }
    TextView mono(String value, int size, int color) {
        TextView t = type(value, size, color, 500);
        t.setTypeface(Typeface.MONOSPACE); t.setFontFeatureSettings("tnum");
        return t;
    }
    Drawable glyph(int res, int size, int color) {
        Drawable d = context.getDrawable(res).mutate();
        d.setTint(color); d.setBounds(0, 0, dp(size), dp(size)); return d;
    }
    ImageView icon(int res, int size, int color) {
        ImageView image = new ImageView(context);
        image.setImageDrawable(glyph(res, size, color));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }
    FrameLayout tile(int icon, int size, int fg, int bg) {
        FrameLayout tile = new FrameLayout(context);
        tile.setBackground(shape(bg, Math.round(size * .31f), 0));
        int g = dp(Math.round(size * .57f));
        tile.addView(icon(icon, Math.round(size * .57f), fg), new FrameLayout.LayoutParams(g, g, Gravity.CENTER));
        return tile;
    }
    ImageButton iconButton(int res, String label, Runnable click) {
        ImageButton b = new ImageButton(context); b.setContentDescription(label);
        b.setImageDrawable(glyph(res, 20, muted)); b.setScaleType(ImageView.ScaleType.FIT_CENTER); pad(b, 14, 14);
        tappable(b, Color.TRANSPARENT, 14, click); return b;
    }
    Button button(String label, int res, boolean primary, Runnable click) {
        Button b = new Button(context);
        b.setMinWidth(dp(48)); b.setMinimumWidth(dp(48)); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        b.setText(label); b.setAllCaps(false); b.setTextSize(14); b.setLetterSpacing(0);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        int fg = primary ? onAccent : accent;
        b.setTextColor(fg); b.setStateListAnimator(null); b.setElevation(0); pad(b, 14, 7);
        b.setGravity(Gravity.CENTER);
        if (res != 0) { b.setCompoundDrawablesRelative(glyph(res, 17, fg), null, null, null); b.setCompoundDrawablePadding(dp(8)); }
        tappable(b, primary ? accent : accentSoft, 12, click);
        return b;
    }
    LinearLayout panel(int color, int edge, int x, int y) {
        LinearLayout box = column(); pad(box, x, y); box.setBackground(shape(color, 18, edge)); return box;
    }
    void section(LinearLayout page, String label) {
        gap(page, 23); TextView t = type(label, 18, ink, 650); t.setAccessibilityHeading(true);
        page.addView(t); gap(page, 9);
    }
    void rule(LinearLayout parent) {
        View bar = new View(context); bar.setBackgroundColor(border);
        parent.addView(bar, new LinearLayout.LayoutParams(MATCH, Math.max(1, dp(.65f))));
    }
    View linkRow(LinearLayout box, int res, String title, String detail, Runnable action) {
        LinearLayout item = row(); pad(item, 12, 9); item.setMinimumHeight(dp(55));
        if (res != 0) { item.addView(icon(res, 20, accent), dp(20), dp(20)); gap(item, 12); }
        LinearLayout labels = column(); weight(item, labels);
        labels.addView(type(title, 15, ink, 550));
        if (!detail.isEmpty()) { gap(labels, 3); labels.addView(type(detail, 13, muted, 400)); }
        gap(item, 8); item.addView(icon(R.drawable.ic_arrow, 15, muted), dp(15), dp(15));
        tappable(item, Color.TRANSPARENT, 12, action); box.addView(item); return item;
    }
    void keyValue(LinearLayout list, String key, String value) {
        LinearLayout item = column(); pad(item, 0, 7);
        item.addView(type(key, 13, muted, 500)); gap(item, 3);
        TextView data = mono(value, 14, ink); data.setTextIsSelectable(true); item.addView(data); list.addView(item);
    }
    void windowColors(Window window) {
        window.setStatusBarColor(paper); window.setNavigationBarColor(paper);
        int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        View decor = window.getDecorView(); int flags = decor.getSystemUiVisibility();
        decor.setSystemUiVisibility(dark ? flags & ~mask : flags | mask);
    }

    /** The bottom control keeps the two destinations at fixed touch positions. */
    final class Sections extends LinearLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float position;
        Sections(boolean access, int previous, Runnable updates, Runnable permissions) {
            super(CompanionUi.this.context);
            setBackground(shape(surface, 15, border)); pad(this, 4, 4);
            addTab("应用更新", R.drawable.ic_update, !access, updates);
            addTab("权限设置", R.drawable.ic_sliders, access, permissions);
            float end = access ? 1f : 0f;
            position = end;
            if (previous >= 0 && previous != (int)end && ValueAnimator.areAnimatorsEnabled()) {
                position = previous;
                ValueAnimator animator = ValueAnimator.ofFloat(position, end);
                animator.setDuration(170); animator.setInterpolator(new DecelerateInterpolator());
                animator.addUpdateListener(a -> { position = (float)a.getAnimatedValue(); invalidate(); }); animator.start();
            }
        }
        private void addTab(String title, int resource, boolean active, Runnable action) {
            LinearLayout tab = row(); tab.setGravity(Gravity.CENTER); pad(tab, 2, 7); tab.setMinimumHeight(dp(48));
            int color = active ? accent : muted;
            tab.addView(icon(resource, 19, color), dp(19), dp(19)); gap(tab, 7); tab.addView(type(title, 15, color, active ? 650 : 500));
            tab.setContentDescription(title); tab.setSelected(active); tappable(tab, Color.TRANSPARENT, 11, action);
            weight(this, tab);
        }
        @Override protected void dispatchDraw(Canvas canvas) {
            float inset = dp(4), w = (getWidth() - inset * 2) / 2f;
            float start = inset + (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 1f - position : position) * w; paint.setColor(accentSoft);
            canvas.drawRoundRect(start, inset, start + w, getHeight() - inset, dp(11), dp(11), paint);
            super.dispatchDraw(canvas);
        }
    }

    /** The three outer arcs correspond, in order, to the three companion applications. */
    final class WatchDial extends View {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean[] installed;
        private final RectF rim = new RectF(-22,-22,22,22);
        WatchDial(boolean[] installed) { super(CompanionUi.this.context); this.installed = installed; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        private void stroke(int color,float width){pen.setStyle(Paint.Style.STROKE);pen.setColor(color);pen.setStrokeWidth(width);pen.setStrokeCap(Paint.Cap.ROUND);}
        private void fill(int color){pen.setStyle(Paint.Style.FILL);pen.setColor(color);}
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);c.save();c.translate(getWidth()/2f, getHeight()/2f);float k=Math.min(getWidth()/100f,getHeight()/120f);c.scale(k,k);c.rotate(13);
            int strap=tone(0xffe7d9ba,0xff2b3037), face=tone(0xfff9f4e8,0xff161c24), metal=tone(0xff927541,0xffa48c60);
            fill(strap);c.drawRoundRect(-15,-54,15,54,6,6,pen);stroke(metal,1.2f);c.drawRoundRect(-15,-54,15,54,6,6,pen);
            stroke(metal,1);for(int y:new int[]{-46,-42,42,46})c.drawLine(-10,y,10,y,pen);
            fill(metal);c.drawRoundRect(31,-10,36,-2,1.6f,1.6f,pen);c.drawRoundRect(31,5,34,11,1,1,pen);
            fill(strap);c.drawCircle(0,0,34,pen);stroke(metal,1.5f);c.drawCircle(0,0,34,pen);fill(face);c.drawCircle(0,0,30.5f,pen);
            stroke(metal,.8f);c.drawCircle(0,0,30.4f,pen);
            for(int n=0;n<12;n++){c.save();c.rotate(30*n);stroke(metal,n%3==0?1.4f:.8f);c.drawLine(0,-28.5f,0,n%3==0?-25.5f:-27f,pen);c.restore();}
            float sector = 360f / installed.length;
            for(int n=0;n<installed.length;n++){stroke(installed[n]?accent:heroLine,2.8f);c.drawArc(rim,-84+n*sector,sector-13,false,pen);}
            c.rotate(-13);stroke(accent,2.1f);c.drawLine(0,-9,0,5,pen);c.drawLine(-5,1,0,6,pen);c.drawLine(0,6,5,1,pen);c.drawLine(-5,10,5,10,pen);c.restore();
        }
    }

    final class Sheet {
        final Dialog dialog = new Dialog(context);
        final LinearLayout body = column();
        private final LinearLayout content = column();
        Sheet(String title) {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            GradientDrawable bg=shape(elevated,0,0);float r=dp(22);bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});content.setBackground(bg);
            LinearLayout heading=row();heading.setPadding(dp(20),dp(9),dp(8),0);content.addView(heading);
            TextView name=type(title,21,ink,650);name.setAccessibilityHeading(true);weight(heading,name);
            heading.addView(iconButton(R.drawable.ic_close,"关闭",dialog::dismiss),dp(48),dp(48));
            ScrollView viewport=new ScrollView(context);viewport.setFillViewport(false);content.addView(viewport,new LinearLayout.LayoutParams(MATCH,WRAP));
            body.setPadding(dp(20),dp(4),dp(20),dp(20));viewport.addView(body);dialog.setContentView(content);
        }
        void step(String title, String explanation) {
            gap(body, 9); TextView heading = type(title, 16, ink, 600); heading.setAccessibilityHeading(true); body.addView(heading);
            gap(body, 4); body.addView(type(explanation, 14, muted, 400)); gap(body, 6);
        }
        void action(int icon,String title,String detail,Runnable task) { linkRow(body,icon,title,detail,()->{dialog.dismiss();task.run();}); }
        void show() {
            if(activity.isFinishing()||activity.isDestroyed())return;
            Window window=dialog.getWindow();window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));window.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);window.setDimAmount(.40f);dialog.setCanceledOnTouchOutside(true);dialog.show();
            View decor=activity.getWindow().getDecorView();int available=decor.getWidth()>0?decor.getWidth():context.getResources().getDisplayMetrics().widthPixels;
            int width=Math.min(available,dp(560));int limit=decor.getHeight()>0?(int)(decor.getHeight()*.88f):(int)(context.getResources().getDisplayMetrics().heightPixels*.88f);
            content.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(limit,View.MeasureSpec.AT_MOST));
            window.setLayout(width,Math.min(limit,content.getMeasuredHeight()));
        }
    }
}
