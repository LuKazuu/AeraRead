package com.aera.read.ui;

import android.content.Context;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.aera.read.util.Ui;
import com.google.android.material.appbar.MaterialToolbar;

/**
 * Toolbar that puts its title on the icon line and smoothly marquees (running text) long titles
 * instead of truncating them. AppCompat places a toolbar without a subtitle a few pixels above
 * the action icons; the correction is applied inside {@link #onLayout} so the title is never
 * drawn once at the wrong height and then moved.
 */
public class ReaderToolbar extends MaterialToolbar {

    private static final long MARQUEE_START_DELAY_MS = 1000L;

    private final Runnable startMarquee = () -> {
        TextView title = findTitleView();
        if (title != null && getVisibility() == View.VISIBLE && isAttachedToWindow()) {
            title.setSelected(true);
        }
    };

    public ReaderToolbar(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public void setTitle(CharSequence title) {
        super.setTitle(title);
        configureTitleMarquee();
        scheduleMarquee();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == View.VISIBLE) {
            scheduleMarquee();
        } else {
            stopMarquee();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopMarquee();
        super.onDetachedFromWindow();
    }

    private TextView findTitleView() {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof TextView) {
                return (TextView) child;
            }
        }
        return null;
    }

    private void configureTitleMarquee() {
        TextView title = findTitleView();
        if (title == null) return;
        if (title.getEllipsize() != TextUtils.TruncateAt.MARQUEE) {
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            title.setMarqueeRepeatLimit(-1);
            title.setHorizontallyScrolling(true);
            title.setHorizontalFadingEdgeEnabled(true);
            title.setFadingEdgeLength(Ui.dp(getContext(), 16));
        }
    }

    private void scheduleMarquee() {
        stopMarquee();
        if (getVisibility() == View.VISIBLE) {
            postDelayed(startMarquee, MARQUEE_START_DELAY_MS);
        }
    }

    private void stopMarquee() {
        removeCallbacks(startMarquee);
        TextView title = findTitleView();
        if (title != null && title.isSelected()) {
            title.setSelected(false);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        TextView title = null;
        float iconCentre = Float.NaN;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getHeight() == 0) continue;
            if (child instanceof TextView) {
                if (title == null) title = (TextView) child;
                continue;
            }
            if (Float.isNaN(iconCentre)) iconCentre = child.getTop() + child.getHeight() / 2f;
        }
        if (title == null || Float.isNaN(iconCentre)) return;
        float centre = title.getTop() + title.getHeight() / 2f;
        title.setTranslationY(iconCentre - centre);
    }
}
