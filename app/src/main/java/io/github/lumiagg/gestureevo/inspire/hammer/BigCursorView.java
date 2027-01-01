package io.github.lumiagg.gestureevo.inspire.hammer;

import io.github.lumiagg.gestureevo.R;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.AnimationDrawable;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.core.view.ViewCompat;

import java.util.ArrayList;

/**
 * The editor's floating cursor controls.  It deliberately owns only drawing and
 * touch feedback; {@link BoomChipPage} remains the single owner of text and
 * cursor-offset state.
 */
public final class BigCursorView extends FrameLayout {
    private static final long DELETE_REPEAT_DELAY_MS = 50L;

    public interface Callback {
        void onCursorHandleDragStart();

        /**
         * @param cursorScreenX mapped screen X for the blue insertion line
         * @param cursorScreenY mapped screen Y for the blue insertion line
         * @param fingerScreenY unadjusted finger Y, used only for edge scrolling
         */
        void onCursorHandleDrag(float cursorScreenX, float cursorScreenY, float fingerScreenY);

        void onCursorHandleDragEnd();

        /** A short press toggles the optional paste affordance above the cursor. */
        void onCursorHandleTap();

        void onCursorSpace();

        /** @return whether a character was removed and repeating may continue. */
        boolean onCursorBackspace();

        void onCursorEnter();

        void onCursorPaste();

        void onCursorSymbol(float cursorX, float cursorTop, float cursorBottom);
    }

    private final FrameLayout mHandle;
    private final FrameLayout mDragPanel;
    private final ImageView mDragShadow;
    private final ImageView mBlinkCursor;
    private final AnimationDrawable mBlinkAnimation;
    private final ImageView mSpace;
    private final ImageView mSymbol;
    private final ImageView mDelete;
    private final ImageView mEnter;
    private final ImageView mPaste;
    private final ArrayList<View> mActions = new ArrayList<View>();
    private final int mHandleWidth;
    private final int mHandleHeight;
    private final int mActionWidth;
    private final int mActionHeight;
    private final int mActionGap;
    private final int mEdgeInset;
    private final int mContentLeftInset;
    private final int mContentRightInset;
    private final int mCursorBlinkWidth;
    private final int mCursorBlinkHeight;
    private final int mCursorBlinkTopInset;
    private final int mCursorTopProtrusion;
    private final int mDragPanelWidth;
    private final int mDragPanelHeight;
    private final int mDragPanelBottomMargin;
    private final int mDragPanelLineWidth;
    private final int mDragPanelLineHeight;
    private final int mDragShadowWidth;
    private final int mDragShadowHeight;
    private final int mDragShadowTouchOffsetY;

    private Callback mCallback;
    private float mCursorX;
    private float mCursorTop;
    private float mCursorBottom;
    private boolean mCursorVisible;
    private boolean mHandleDragging;
    private boolean mDeletePressed;
    private boolean mPasteAvailable;
    private boolean mPasteShown;
    private float mHandleDownRawX;
    private float mHandleDownRawY;
    private float mHandleLastRawX;
    private float mHandleLastRawY;
    private float mCursorDownScreenX;
    private float mCursorDownScreenY;
    private ValueAnimator mCursorMoveAnimator;

    private final Runnable mStartDragRunnable = new Runnable() {
        @Override
        public void run() {
            // hideCursor() cancels this callback, and this guard covers a
            // callback that was already dequeued when the editor is frozen.
            if (mCursorVisible && mCallback != null) {
                mHandleDragging = true;
                // The original hides the whole control group and lets a
                // DragShadow follow the finger; only the blinking insertion
                // bar stays behind at the resolved text offset.
                setCursorControlsVisible(false);
                showDragShadow();
                showOriginalFlickerCursor();
                setPasteShown(false);
                mCallback.onCursorHandleDragStart();
                dispatchMappedCursorDrag();
            }
        }
    };

    private final Runnable mDeleteRepeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mDeletePressed || mCallback == null || !mCallback.onCursorBackspace()) {
                return;
            }
            postDelayed(this, DELETE_REPEAT_DELAY_MS);
        }
    };

    public BigCursorView(Context context) {
        super(context);
        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);

        final float density = getResources().getDisplayMetrics().density;
        // Keep the original xxhdpi assets at their intrinsic, density-scaled size.
        // The old layout used wrap_content for every one of these views.
        mHandleWidth = getDrawableWidth(R.drawable.boom_cursor_without_line, 47f * density);
        mHandleHeight = getDrawableHeight(R.drawable.boom_cursor_without_line, 109f * density);
        mActionWidth = getDrawableWidth(R.drawable.boom_chips_all_space, 47f * density);
        mActionHeight = getDrawableHeight(R.drawable.boom_chips_all_space, 51f * density);
        mCursorBlinkWidth = getDrawableWidth(R.drawable.boom_cursor, 7f * density);
        mCursorBlinkHeight = Math.round(20f * density);
        mCursorBlinkTopInset = Math.round(14f * density);
        // attach_dragview_margin_top: the frame starts 1dp above the word chip.
        mCursorTopProtrusion = Math.round(1f * density);
        // DragShadow metrics: boom_cursor_with_line is drawn from the finger's
        // grab point, which the original pins (bitmapHeight/2 + 48dp - 10dp)
        // below the bitmap's top edge.
        mDragShadowWidth = getDrawableWidth(R.drawable.boom_cursor_with_line, 47f * density);
        mDragShadowHeight = getDrawableHeight(R.drawable.boom_cursor_with_line, 113f * density);
        mDragShadowTouchOffsetY = mDragShadowHeight / 2
                + Math.round(38f * density);
        mDragPanelWidth = getDrawableWidth(R.drawable.boom_cursor_active_bg, 47f * density);
        mDragPanelHeight = getDrawableHeight(R.drawable.boom_cursor_active_bg, 40f * density);
        mDragPanelBottomMargin = Math.round(6f * density);
        mDragPanelLineWidth = getDrawableWidth(R.drawable.boom_cursor_line, 3f * density);
        mDragPanelLineHeight = getDrawableHeight(R.drawable.boom_cursor_line, 10f * density);
        mActionGap = Math.round(7f * density);
        mEdgeInset = Math.round(8f * density);
        // The original cursor changes its five-button order against the text
        // content bounds, rather than only when it touches the physical edge.
        mContentLeftInset = getResources().getDimensionPixelSize(R.dimen.page_margin_left);
        mContentRightInset = getResources().getDimensionPixelSize(R.dimen.page_margin_right);

        mHandle = new FrameLayout(getContext());
        mHandle.setFocusable(true);
        mHandle.setContentDescription(getContext().getString(R.string.hammer_a11y_cursor));
        addView(mHandle, new FrameLayout.LayoutParams(mHandleWidth, mHandleHeight));
        final ImageView cursorFrame = new ImageView(getContext());
        cursorFrame.setImageResource(R.drawable.boom_cursor_without_line);
        cursorFrame.setScaleType(ImageView.ScaleType.FIT_XY);
        mHandle.addView(cursorFrame, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));
        // The original cursor frame ends with a dark 47x40dp drag panel.  Its
        // three narrow bars are separate assets, not a glyph drawn on the
        // white circular base underneath.
        mDragPanel = new FrameLayout(getContext());
        mDragPanel.setBackgroundResource(R.drawable.boom_cursor_active_bg);
        final FrameLayout.LayoutParams dragPanelLayout = new FrameLayout.LayoutParams(
                mDragPanelWidth,
                mDragPanelHeight,
                Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM
        );
        dragPanelLayout.bottomMargin = mDragPanelBottomMargin;
        mHandle.addView(mDragPanel, dragPanelLayout);
        final int dragPanelLinesWidth = mDragPanelLineWidth * 3;
        for (int i = 0; i < 3; ++i) {
            final ImageView dragPanelLine = new ImageView(getContext());
            dragPanelLine.setImageResource(R.drawable.boom_cursor_line);
            dragPanelLine.setEnabled(false);
            final FrameLayout.LayoutParams lineLayout = new FrameLayout.LayoutParams(
                    mDragPanelLineWidth,
                    mDragPanelLineHeight,
                    Gravity.CENTER
            );
            lineLayout.leftMargin = (mDragPanelWidth - dragPanelLinesWidth) / 2
                    + i * mDragPanelLineWidth;
            lineLayout.gravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
            mDragPanel.addView(dragPanelLine, lineLayout);
        }
        mBlinkCursor = new ImageView(getContext());
        // This is the original 500ms boom_cursor/transparent animation, kept
        // separate from the white cursor frame so there is only one blue bar.
        mBlinkCursor.setImageResource(R.drawable.flicker_anim);
        mBlinkAnimation = (AnimationDrawable) mBlinkCursor.getDrawable();
        mBlinkCursor.setScaleType(ImageView.ScaleType.CENTER);
        mBlinkCursor.setVisibility(INVISIBLE);
        // Original: only the blue insertion bar toggles the paste affordance.
        mBlinkCursor.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mCallback != null) {
                    mCallback.onCursorHandleTap();
                }
            }
        });
        addView(mBlinkCursor, new FrameLayout.LayoutParams(mCursorBlinkWidth, mCursorBlinkHeight));
        // Original: only the 47x40dp panel under the knob starts a cursor drag.
        mDragPanel.setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        cancelCursorMoveAnimation();
                        mHandleDragging = false;
                        mHandleDownRawX = event.getRawX();
                        mHandleDownRawY = event.getRawY();
                        mHandleLastRawX = mHandleDownRawX;
                        mHandleLastRawY = mHandleDownRawY;
                        final int[] visibleCursorLocation = new int[2];
                        mBlinkCursor.getLocationOnScreen(visibleCursorLocation);
                        // Anchor the gesture to the blue bar the user sees,
                        // even when the logical text anchor is off-screen.
                        mCursorDownScreenX = visibleCursorLocation[0]
                                + mBlinkCursor.getWidth() / 2f;
                        mCursorDownScreenY = visibleCursorLocation[1]
                                + mBlinkCursor.getHeight() / 2f;
                        postDelayed(mStartDragRunnable, 150L);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        mHandleLastRawX = event.getRawX();
                        mHandleLastRawY = event.getRawY();
                        if (mHandleDragging && mCallback != null) {
                            updateDragShadowPosition();
                            dispatchMappedCursorDrag();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        final boolean wasDragging = mHandleDragging;
                        removeCallbacks(mStartDragRunnable);
                        if (wasDragging) {
                            mHandleDragging = false;
                            hideDragShadow();
                            setCursorControlsVisible(true);
                            if (mCallback != null) {
                                mCallback.onCursorHandleDragEnd();
                            }
                        } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                                && mCallback != null) {
                            // Original panel release toggles paste when the
                            // long-press drag never started.
                            mCallback.onCursorHandleTap();
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });

        mSpace = createImageButton(
                R.drawable.boom_chips_all_space,
                R.drawable.cursor_back_black_selector_extend
        );
        mSpace.setContentDescription(getContext().getString(R.string.hammer_a11y_insert_space));
        mSpace.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mCallback != null) {
                    mCallback.onCursorSpace();
                }
            }
        });
        addAction(mSpace);

        mSymbol = createImageButton(
                R.drawable.boom_chips_all_sym,
                R.drawable.cursor_back_black_selector_extend
        );
        mSymbol.setContentDescription(getContext().getString(R.string.hammer_a11y_symbol_panel));
        mSymbol.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mCallback != null) {
                    mCallback.onCursorSymbol(mCursorX, mCursorTop, mCursorBottom);
                }
            }
        });
        addAction(mSymbol);

        mDelete = createImageButton(
                R.drawable.boom_chips_cursor_delete,
                R.drawable.cursor_back_red_selector_extend
        );
        mDelete.setContentDescription(getContext().getString(R.string.hammer_a11y_delete_backward));
        mDelete.setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.setPressed(true);
                        mDeletePressed = true;
                        if (mCallback != null && mCallback.onCursorBackspace()) {
                            postDelayed(mDeleteRepeatRunnable, ViewConfiguration.getLongPressTimeout());
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.setPressed(false);
                        mDeletePressed = false;
                        removeCallbacks(mDeleteRepeatRunnable);
                        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                            view.performClick();
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
        addAction(mDelete);

        mEnter = createImageButton(
                R.drawable.boom_chips_cursor_enter,
                R.drawable.cursor_back_black_selector_extend
        );
        mEnter.setContentDescription(getContext().getString(R.string.hammer_a11y_insert_newline));
        mEnter.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mCallback != null) {
                    mCallback.onCursorEnter();
                }
            }
        });
        addAction(mEnter);

        mPaste = createImageButton(
                R.drawable.boom_extend_paste,
                R.drawable.cursor_back_black_selector_extend
        );
        mPaste.setContentDescription(getContext().getString(R.string.hammer_a11y_paste));
        mPaste.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                setPasteShown(false);
                if (mCallback != null) {
                    mCallback.onCursorPaste();
                }
            }
        });
        mPaste.setVisibility(GONE);
        addView(mPaste, new FrameLayout.LayoutParams(mActionWidth, mActionHeight));

        // The system DragShadow the original uses while dragging the cursor.
        mDragShadow = new ImageView(getContext());
        mDragShadow.setImageResource(R.drawable.boom_cursor_with_line);
        mDragShadow.setScaleType(ImageView.ScaleType.FIT_XY);
        mDragShadow.setVisibility(INVISIBLE);
        addView(mDragShadow, new FrameLayout.LayoutParams(mDragShadowWidth, mDragShadowHeight));

        setVisibility(GONE);
    }

    public void setCallback(Callback callback) {
        mCallback = callback;
    }

    public void showCursor(float x, float top, float bottom, boolean pasteAvailable) {
        cancelCursorMoveAnimation();
        mCursorVisible = true;
        mCursorX = x;
        mCursorTop = top;
        mCursorBottom = Math.max(top + 1f, bottom);
        // Matching Smartisan BigBang: clipboard availability only makes the
        // paste icon eligible; a tap on the cursor handle reveals it.
        mPasteAvailable = pasteAvailable;
        if (!mPasteAvailable) {
            mPasteShown = false;
        }
        updatePasteVisibility();
        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
        }
        if (!mHandleDragging) {
            hideDragShadow();
            setCursorControlsVisible(true);
            showOriginalFlickerCursor();
        } else {
            showOriginalFlickerCursor();
        }
        updateCursorChildLayout();
    }

    /**
     * Text mutations keep the existing cursor on screen and glide it to the
     * rebuilt insertion anchor instead of snapping after the chip animation.
     */
    public void showCursorAnimated(float x, float top, float bottom,
            boolean pasteAvailable, long duration) {
        final float targetBottom = Math.max(top + 1f, bottom);
        if (!mCursorVisible || mHandleDragging || duration <= 0L) {
            showCursor(x, top, targetBottom, pasteAvailable);
            return;
        }
        cancelCursorMoveAnimation();
        mPasteAvailable = pasteAvailable;
        if (!mPasteAvailable) {
            mPasteShown = false;
        }
        updatePasteVisibility();
        final float startX = mCursorX;
        final float startTop = mCursorTop;
        final float startBottom = mCursorBottom;
        showSolidBlinkCursor();
        mCursorMoveAnimator = ValueAnimator.ofFloat(0f, 1f);
        mCursorMoveAnimator.setDuration(duration);
        mCursorMoveAnimator.setInterpolator(new DecelerateInterpolator(1.5f));
        mCursorMoveAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                final float fraction = (Float) animation.getAnimatedValue();
                mCursorX = startX + (x - startX) * fraction;
                mCursorTop = startTop + (top - startTop) * fraction;
                mCursorBottom = startBottom + (targetBottom - startBottom) * fraction;
                updateCursorChildLayout();
            }
        });
        mCursorMoveAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation != mCursorMoveAnimator) {
                    return;
                }
                mCursorMoveAnimator = null;
                mCursorX = x;
                mCursorTop = top;
                mCursorBottom = targetBottom;
                updateCursorChildLayout();
                if (mCursorVisible && !mHandleDragging) {
                    showOriginalFlickerCursor();
                }
            }
        });
        mCursorMoveAnimator.start();
    }

    /**
     * During a manual drag the cursor follows the mapped pointer freely over
     * chip faces. BoomChipPage commits the nearest text offset only on release.
     */
    public void showDragPreview(float x, float top, float bottom) {
        cancelCursorMoveAnimation();
        if (!mCursorVisible) {
            return;
        }
        mCursorX = x;
        mCursorTop = top;
        mCursorBottom = Math.max(top + 1f, bottom);
        showOriginalFlickerCursor();
        updateCursorChildLayout();
    }

    public void hideCursor() {
        cancelCursorMoveAnimation();
        mCursorVisible = false;
        mHandleDragging = false;
        hideDragShadow();
        setCursorControlsVisible(true);
        mDeletePressed = false;
        mPasteAvailable = false;
        mPasteShown = false;
        updatePasteVisibility();
        hideBlinkCursor();
        removeCallbacks(mStartDragRunnable);
        removeCallbacks(mDeleteRepeatRunnable);
        setVisibility(GONE);
    }

    public boolean isCursorVisible() {
        return mCursorVisible;
    }

    /** Toggles paste only after an explicit cursor-handle tap. */
    public void togglePaste() {
        if (!mPasteAvailable) {
            setPasteShown(false);
            return;
        }
        setPasteShown(!mPasteShown);
    }

    /** Hides a previously revealed paste affordance when editing invalidates it. */
    public void hidePaste() {
        setPasteShown(false);
    }

    private void setPasteShown(boolean shown) {
        mPasteShown = shown && mPasteAvailable;
        updatePasteVisibility();
        updateCursorChildLayout();
    }

    private void updatePasteVisibility() {
        mPaste.setVisibility(mPasteShown ? VISIBLE : GONE);
    }

    /** Visible editor bottom after IME insets; used to place the symbol panel. */
    public int getVisibleBottomForEditor() {
        return getVisibleBottom(getHeight());
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int height = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(width, height);
        mHandle.measure(MeasureSpec.makeMeasureSpec(mHandleWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(mHandleHeight, MeasureSpec.EXACTLY));
        mBlinkCursor.measure(MeasureSpec.makeMeasureSpec(mCursorBlinkWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(mCursorBlinkHeight, MeasureSpec.EXACTLY));
        for (View action : mActions) {
            action.measure(MeasureSpec.makeMeasureSpec(mActionWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(mActionHeight, MeasureSpec.EXACTLY));
        }
        mPaste.measure(MeasureSpec.makeMeasureSpec(mActionWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(mActionHeight, MeasureSpec.EXACTLY));
        mDragShadow.measure(MeasureSpec.makeMeasureSpec(mDragShadowWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(mDragShadowHeight, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        layoutCursorChildren();
    }

    private void layoutCursorChildren() {
        if (!mCursorVisible) {
            return;
        }
        final int width = getWidth();
        final int visibleActionCount = getVisibleActionCount();
        final int controlsWidth = visibleActionCount * mActionWidth + mHandleWidth
                + visibleActionCount * mActionGap;
        final int handleSlot = getCursorHandleSlot(
                mCursorX,
                width,
                controlsWidth,
                mActionWidth,
                mActionGap,
                mContentLeftInset,
                mContentRightInset
        );
        // The five-button strip may extend slightly beyond a screen edge, but
        // its cursor slot must never be clamped away from the text insertion
        // point.  Otherwise the visual blue/white cursor cannot reach a row's
        // first or final character even though the offset resolver can.
        final int controlsLeft = getCursorControlsLeft(
                mCursorX,
                mActionWidth,
                mActionGap,
                handleSlot
        );
        final int handleLeft = controlsLeft + handleSlot * (mActionWidth + mActionGap)
                + (mActionWidth - mHandleWidth) / 2;
        // Original geometry: the frame is anchored 1dp above the word chip and
        // never rotates; its round stem knob hangs below the text line.
        final int handleTop = Math.round(mCursorTop) - mCursorTopProtrusion;
        mHandle.layout(handleLeft, handleTop, handleLeft + mHandleWidth, handleTop + mHandleHeight);
        final int blinkTop = handleTop + mCursorBlinkTopInset;
        final int blinkLeft = handleLeft + (mHandleWidth - mCursorBlinkWidth) / 2;
        mBlinkCursor.layout(blinkLeft, blinkTop,
                blinkLeft + mCursorBlinkWidth, blinkTop + mCursorBlinkHeight);
        final int actionTop = handleTop + mHandleHeight - mActionHeight;

        // Original five-slot ordering: cursor swaps places with the four
        // actions as it approaches an edge, keeping every button reachable.
        layoutAction(mSpace, handleSlot == 0 ? 1 : 0, controlsLeft, actionTop);
        layoutAction(mSymbol, handleSlot <= 1 ? 2 : 1, controlsLeft, actionTop);
        layoutAction(mDelete, handleSlot <= 2 ? 3 : 2, controlsLeft, actionTop);
        layoutAction(mEnter, handleSlot <= 3 ? 4 : 3, controlsLeft, actionTop);

        // insert_view_layout_extend: paste above the row, voice below it, both
        // sharing the cursor slot's left edge.
        final int slotLeft = controlsLeft + handleSlot * (mActionWidth + mActionGap);
        if (mPaste.getVisibility() == VISIBLE) {
            final int pasteTop = handleTop - mActionHeight - mActionGap;
            mPaste.layout(slotLeft, pasteTop,
                    slotLeft + mActionWidth, pasteTop + mActionHeight);
        }
        updateDragShadowPosition();
    }

    /** Keeps the drag shadow under the finger while the handle group is hidden. */
    private void updateDragShadowPosition() {
        if (mDragShadow.getVisibility() != VISIBLE) {
            return;
        }
        final int[] location = new int[2];
        getLocationOnScreen(location);
        final int left = Math.round(mHandleLastRawX - location[0] - mDragShadowWidth / 2f);
        final int top = Math.round(mHandleLastRawY - location[1] - mDragShadowTouchOffsetY);
        mDragShadow.layout(left, top, left + mDragShadowWidth, top + mDragShadowHeight);
    }

    private void showDragShadow() {
        mDragShadow.setVisibility(VISIBLE);
        updateDragShadowPosition();
    }

    private void hideDragShadow() {
        mDragShadow.setVisibility(INVISIBLE);
    }

    /**
     * Hides or restores the complete cursor control group the way the original
     * does while a system drag shadow is on screen.
     */
    private void setCursorControlsVisible(boolean visible) {
        final int visibility = visible ? VISIBLE : INVISIBLE;
        mHandle.setVisibility(visibility);
        for (View action : mActions) {
            action.setVisibility(visibility);
        }
        if (!visible) {
            mPaste.setVisibility(INVISIBLE);
        } else {
            updatePasteVisibility();
        }
    }

    private void updateCursorChildLayout() {
        if (ViewCompat.isLaidOut(this)) {
            layoutCursorChildren();
            invalidate();
        } else {
            requestLayout();
        }
    }

    private void cancelCursorMoveAnimation() {
        if (mCursorMoveAnimator == null) {
            return;
        }
        final ValueAnimator animator = mCursorMoveAnimator;
        mCursorMoveAnimator = null;
        animator.removeAllListeners();
        animator.cancel();
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private void addAction(ImageView action) {
        mActions.add(action);
        addView(action, new FrameLayout.LayoutParams(mActionWidth, mActionHeight));
    }

    private ImageView createImageButton(int iconRes, int backgroundRes) {
        ImageView view = new ImageView(getContext());
        view.setImageResource(iconRes);
        view.setScaleType(ImageView.ScaleType.CENTER);
        view.setBackgroundResource(backgroundRes);
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    /** INVISIBLE still reserves its slot; only GONE actions leave the strip. */
    private int getVisibleActionCount() {
        int count = 0;
        for (View action : mActions) {
            if (action.getVisibility() != GONE) {
                ++count;
            }
        }
        return count;
    }

    private void layoutAction(View action, int slot, int controlsLeft, int actionTop) {
        if (action.getVisibility() == GONE) {
            action.layout(0, 0, 0, 0);
            return;
        }
        final int actionLeft = controlsLeft + slot * (mActionWidth + mActionGap);
        action.layout(actionLeft, actionTop,
                actionLeft + mActionWidth, actionTop + mActionHeight);
    }

    private void showOriginalFlickerCursor() {
        if (!mCursorVisible) {
            return;
        }
        if (mBlinkCursor.getDrawable() != mBlinkAnimation) {
            mBlinkCursor.setImageDrawable(mBlinkAnimation);
        }
        mBlinkCursor.setVisibility(VISIBLE);
        if (!mBlinkAnimation.isRunning()) {
            mBlinkAnimation.start();
        }
    }

    private void showSolidBlinkCursor() {
        mBlinkAnimation.stop();
        mBlinkCursor.setImageResource(R.drawable.boom_cursor);
        mBlinkCursor.setVisibility(VISIBLE);
    }

    private void hideBlinkCursor() {
        mBlinkAnimation.stop();
        mBlinkCursor.setVisibility(INVISIBLE);
    }

    /**
     * Chooses the original cursor's slot among five controls.  Slot 0 is the
     * leftmost position and slot 4 the rightmost; the preferred middle slot is
     * retained whenever the whole control strip still fits beside the text.
     */
    static int getCursorHandleSlot(float cursorX, int viewportWidth, int controlsWidth,
            int actionWidth, int actionGap, int contentLeftInset, int contentRightInset) {
        final int step = actionWidth + actionGap;
        final float desiredLeftAtSlotZero = cursorX - actionWidth / 2f;
        final int minimumSlot = Math.max(0, (int) Math.ceil(
                (desiredLeftAtSlotZero - (viewportWidth - contentRightInset - controlsWidth))
                        / step
        ));
        final int maximumSlot = Math.min(4, (int) Math.floor(
                (desiredLeftAtSlotZero - contentLeftInset) / step
        ));
        if (minimumSlot > maximumSlot) {
            return cursorX <= viewportWidth / 2f ? 0 : 4;
        }
        return clampStatic(2, minimumSlot, maximumSlot);
    }

    /** Keeps the handle centre exactly on the insertion X for every slot. */
    static int getCursorControlsLeft(float cursorX, int actionWidth, int actionGap,
            int handleSlot) {
        return Math.round(cursorX - actionWidth / 2f
                - handleSlot * (actionWidth + actionGap));
    }

    /** Pure transform used by the drag gesture and unit tests. */
    static float mapHandleDragCoordinate(float pointerDown, float pointerNow, float cursorDown) {
        return cursorDown + (pointerNow - pointerDown);
    }

    private void dispatchMappedCursorDrag() {
        if (mCallback == null) {
            return;
        }
        mCallback.onCursorHandleDrag(
                mapHandleDragCoordinate(mHandleDownRawX, mHandleLastRawX, mCursorDownScreenX),
                mapHandleDragCoordinate(mHandleDownRawY, mHandleLastRawY, mCursorDownScreenY),
                mHandleLastRawY
        );
    }

    private int getDrawableWidth(int drawableRes, float fallback) {
        final Drawable drawable = getResources().getDrawable(drawableRes);
        return drawable.getIntrinsicWidth() > 0 ? drawable.getIntrinsicWidth() : Math.round(fallback);
    }

    private int getDrawableHeight(int drawableRes, float fallback) {
        final Drawable drawable = getResources().getDrawable(drawableRes);
        return drawable.getIntrinsicHeight() > 0 ? drawable.getIntrinsicHeight() : Math.round(fallback);
    }

    private int getVisibleBottom(int height) {
        // Compose already measures this overlay to the editor body above the
        // bottom bar/IME spacer. Subtracting the root IME inset here would
        // shorten the cursor viewport a second time.
        return Math.max(mEdgeInset, height);
    }

    private static int clampStatic(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }
}
