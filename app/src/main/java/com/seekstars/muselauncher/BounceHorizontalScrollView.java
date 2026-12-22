package com.seekstars.muselauncher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.OvershootInterpolator;
import android.widget.HorizontalScrollView;

/**
 * 带 overscroll 回弹的横向滚动容器（底部账号 Dock）。
 *
 * 关键点（2026-12-22 用户反馈：账号栏在最左/最右时无法左右拖动）：
 * 拖到边缘后 HorizontalScrollView 默认不再拦截触摸，MOVE 事件到不了
 * onTouchEvent，回弹逻辑根本没机会运行，边缘就像锁死一样。
 * 因此这里自己在 onInterceptTouchEvent 里判断：横向拖动超过 touch slop，
 * 且（能正常滚动 或 已在边缘向外拖）时主动拦截，把手势接管过来；
 * 边缘外拖走弹性偏移（阻尼跟随、上限封顶），松手 Overshoot 回弹归零，
 * 且钳制不越过零点，避免另一端露空白。正常滚动仍交回父类处理。
 */
public class BounceHorizontalScrollView extends HorizontalScrollView {

    private float downX;
    private float downY;
    private float lastX;
    /** 弹性偏移 px：正=左端右拖，负=右端左拖。 */
    private float bounceOffset;
    private boolean bouncing;
    private ValueAnimator springAnimator;
    private final int touchSlop;

    public BounceHorizontalScrollView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public BounceHorizontalScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public BounceHorizontalScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    private int maxScrollX() {
        if (getChildCount() == 0) return 0;
        View child = getChildAt(0);
        return Math.max(0, child.getWidth() - getWidth()
                + getPaddingLeft() + getPaddingRight());
    }

    private float maxBouncePx() {
        return 72f * getResources().getDisplayMetrics().density;
    }

    private boolean atLeft() {
        return getScrollX() <= 0;
    }

    private boolean atRight() {
        return getScrollX() >= maxScrollX();
    }

    /** 是否已在边缘且向外拖（左端右拖 / 右端左拖）。dx>0 手指向右。 */
    private boolean draggingOutward(float dx) {
        return (atLeft() && dx > 0) || (atRight() && dx < 0);
    }

    private void cancelSpringSyncOffset() {
        if (springAnimator != null) {
            springAnimator.cancel();
            springAnimator = null;
            if (getChildCount() > 0) {
                bounceOffset = getChildAt(0).getTranslationX();
            }
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = ev.getX();
                downY = ev.getY();
                cancelSpringSyncOffset();
                break;
            case MotionEvent.ACTION_MOVE: {
                float totalDx = ev.getX() - downX;
                float totalDy = ev.getY() - downY;
                if (Math.abs(totalDx) > touchSlop
                        && Math.abs(totalDx) > Math.abs(totalDy)) {
                    // 边缘向外拖必须自己拦截，否则父类不接管、边缘锁死；
                    // 能正常滚动时也拦截（与父类默认行为一致），后续 MOVE 进 onTouchEvent 分流
                    lastX = downX;
                    return true;
                }
                break;
            }
            default:
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = ev.getX();
                downY = ev.getY();
                cancelSpringSyncOffset();
                break;
            case MotionEvent.ACTION_MOVE: {
                float x = ev.getX();
                float dx = x - lastX;
                lastX = x;
                if (bouncing || bounceOffset != 0f || draggingOutward(dx)) {
                    bouncing = true;
                    // 阻尼跟随：越拖越沉，上限封顶
                    float resistance = 0.55f
                            * (1f - Math.min(1f, Math.abs(bounceOffset) / maxBouncePx()) * 0.55f);
                    bounceOffset += dx * resistance;
                    bounceOffset = Math.max(-maxBouncePx(),
                            Math.min(maxBouncePx(), bounceOffset));
                    applyBounce();
                    if (Math.abs(bounceOffset) > 0.5f) return true;
                    // 弹性已拖回零：交还正常滚动
                    bouncing = false;
                    bounceOffset = 0f;
                    applyBounce();
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (bouncing || bounceOffset != 0f) {
                    bouncing = false;
                    boolean consumed = Math.abs(bounceOffset) > 4f;
                    springBack();
                    // 已消费回弹手势，避免松手误触账号点击
                    if (consumed) return true;
                }
                break;
            default:
                break;
        }
        return super.onTouchEvent(ev);
    }

    private void applyBounce() {
        if (getChildCount() == 0) return;
        View child = getChildAt(0);
        child.setScaleX(1f);
        child.setTranslationX(bounceOffset);
    }

    private void springBack() {
        if (getChildCount() == 0) {
            bounceOffset = 0f;
            return;
        }
        final View child = getChildAt(0);
        final float from = bounceOffset;
        bounceOffset = 0f;
        if (springAnimator != null) springAnimator.cancel();
        springAnimator = ValueAnimator.ofFloat(from, 0f);
        springAnimator.setDuration(420);
        springAnimator.setInterpolator(new OvershootInterpolator(2.2f));
        springAnimator.addUpdateListener(anim -> {
            float v = (Float) anim.getAnimatedValue();
            // Overshoot 越过零点时钳制为 0：只回弹、不反向偏移
            if ((from > 0 && v < 0) || (from < 0 && v > 0)) v = 0f;
            child.setTranslationX(v);
        });
        springAnimator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (springAnimator != null) {
            springAnimator.cancel();
            springAnimator = null;
        }
        bounceOffset = 0f;
        bouncing = false;
        if (getChildCount() > 0) {
            View child = getChildAt(0);
            child.setScaleX(1f);
            child.setTranslationX(0f);
        }
        super.onDetachedFromWindow();
    }
}
