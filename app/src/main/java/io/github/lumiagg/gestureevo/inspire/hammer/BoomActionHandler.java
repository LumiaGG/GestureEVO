package io.github.lumiagg.gestureevo.inspire.hammer;

import io.github.lumiagg.gestureevo.R;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.res.Resources;
import android.graphics.Rect;
import android.text.SpannableString;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.Toast;


import java.util.TreeSet;

public class BoomActionHandler implements CustomScrollView.OnScrollListener {

    private final BoomChipPage mBoomPage;
    private final Toast mToast;

    private final int mRowMoveUpOffset;
    private final int mRowMoveDownOffset;
    private final int mSelectRectMarginTop;
    private final int mSelectRectTopOffset;

    int mSelectedTopRow = -1;
    int mSelectedBottomRow = -1;
    RelativeLayout mSelectBar;
    RelativeLayout mFakeSelectBar;
    LinearLayout mSelectRect;
    TreeSet<Integer> mSelectedId = new TreeSet<Integer>();
    private Rect mSelectBarRect = new Rect();
    private final boolean mEnableFakeSelectBar;

    public BoomActionHandler(BoomChipPage boomPage, boolean enableFakeSelectBar) {
        mBoomPage = boomPage;
        mEnableFakeSelectBar = enableFakeSelectBar;
        mToast = Toast.makeText(boomPage.mActivity, "", Toast.LENGTH_SHORT);

        final Resources res = boomPage.mActivity.getResources();
        mRowMoveUpOffset = res.getDimensionPixelOffset(R.dimen.chip_row_move_up_offset);
        mRowMoveDownOffset = res.getDimensionPixelOffset(R.dimen.chip_row_move_down_offset);
        mSelectRectMarginTop = res.getDimensionPixelOffset(R.dimen.select_rect_margin_top);
        mSelectRectTopOffset = res.getDimensionPixelOffset(R.dimen.select_rect_top_offset);

        initViews(mBoomPage.mBoomTable);
        initFakeViews(mBoomPage.mBoomPage);
    }

    public void onSelect(TreeSet<Integer> savedState) {
        mSelectedId.clear();
        final int wordCount = mBoomPage.mLayout.getWordCount();
        if (savedState != null) {
            for (Integer id : savedState) {
                if (id != null && id >= 0 && id < wordCount) {
                    mSelectedId.add(id);
                }
            }
        }
        normalizeEditSelectionToSingleBatch();
        mBoomPage.syncEditChipSelectionVisuals(mSelectedId);
        if (!mSelectedId.isEmpty()) {
            onSelectInternal(mSelectedId.first(), mSelectedId.last());
        }
    }

    public void onSelect(int start, int end) {
        for (int i = start; i <= end; ++i) {
            mSelectedId.add(new Integer(i));
        }
        normalizeEditSelectionToSingleBatch();
        mBoomPage.syncEditChipSelectionVisuals(mSelectedId);
        if (!mSelectedId.isEmpty()) {
            onSelectInternal(mSelectedId.first(), mSelectedId.last());
        }
    }

    /** Editor selections are a single replacement range; ordinary BigBang keeps multi-select. */
    private void normalizeEditSelectionToSingleBatch() {
        if (mBoomPage.isEditMode() && !mSelectedId.isEmpty()) {
            final TreeSet<Integer> normalized = normalizeToSingleEditBatch(mSelectedId);
            mSelectedId.clear();
            mSelectedId.addAll(normalized);
        }
    }

    /** Package-private for the edit-selection contract tests. */
    static TreeSet<Integer> normalizeToSingleEditBatch(TreeSet<Integer> selectedIds) {
        final TreeSet<Integer> normalized = new TreeSet<Integer>();
        if (selectedIds == null || selectedIds.isEmpty()) {
            return normalized;
        }
        for (int index = selectedIds.first(); index <= selectedIds.last(); ++index) {
            normalized.add(index);
        }
        return normalized;
    }

    private void onSelectInternal(int start, int end) {
        refreshToolbarForCurrentMode();
        final int topRow = mBoomPage.mLayout.getRowForIndex(start);
        final int bottomRow = mBoomPage.mLayout.getRowForIndex(end);

        if (mSelectedTopRow == -1) {
            mSelectedTopRow = topRow;
            mSelectedBottomRow = bottomRow;
            showSelBarAndBgRect(topRow);
        } else {
            if (topRow < mSelectedTopRow) {
                mSelectedTopRow = topRow;
            }
            if (bottomRow > mSelectedBottomRow) {
                mSelectedBottomRow = bottomRow;
            }
            positionSelBar(mSelectedTopRow);
            positionSelectRect(mSelectedTopRow);
        }

        moveChipRows();
        mBoomPage.syncEditSelectionStateFromHandler();

        mSelectBar.post(new Runnable() {
            @Override
            public void run() {
                if (hasSelection() && mSelectedTopRow != -1) {
                    positionSelBar(mSelectedTopRow);
                    positionSelectRect(mSelectedTopRow);
                }
            }
        });
        notifyEditUiStateChanged();
    }

    public void deSelect(int stat, int end) {
        for (int i = stat; i <= end; ++i) {
            mSelectedId.remove(new Integer(i));
        }
        normalizeEditSelectionToSingleBatch();
        mBoomPage.syncEditChipSelectionVisuals(mSelectedId);
        if (mSelectedId.size() > 0) {
            final int min = mBoomPage.mLayout.getRowForIndex(mSelectedId.first());
            final int max = mBoomPage.mLayout.getRowForIndex(mSelectedId.last());
            if (min > mSelectedTopRow) {
                mSelectedTopRow = min;
                positionSelBar(min);
                positionSelectRect(min);
            } else if (max < mSelectedBottomRow) {
                mSelectedBottomRow = max;
                positionSelBar(min);
                positionSelectRect(min);
            }
        } else {
            hideSelectBarAndRect();
            mBoomPage.resetChips();
        }
        moveChipRows();
        mBoomPage.syncEditSelectionStateFromHandler();
        notifyEditUiStateChanged();
    }

    public boolean handleClick() {
        if (mSelectedId.size() > 0) {
            mSelectedId.clear();
            mBoomPage.resetChips();
            hideSelectBarAndRect();
            mBoomPage.syncEditSelectionStateFromHandler();
            notifyEditUiStateChanged();
            return true;
        }
        return false;
    }

    void clearSelectionStateForRelayout() {
        clearSelectionStateForRelayout(true);
    }

    void clearSelectionStateForRelayout(boolean notifyStateChanged) {
        mSelectedId.clear();
        mSelectedTopRow = -1;
        mSelectedBottomRow = -1;
        if (mSelectBar != null) {
            mSelectBar.setVisibility(View.INVISIBLE);
        }
        if (mSelectRect != null) {
            ViewGroup.LayoutParams params = mSelectRect.getLayoutParams();
            params.height = 0;
            mSelectRect.setLayoutParams(params);
            mSelectRect.setVisibility(View.INVISIBLE);
        }
        if (mFakeSelectBar != null && mFakeSelectBar.getVisibility() == View.VISIBLE) {
            mFakeSelectBar.setVisibility(View.INVISIBLE);
        }
        if (notifyStateChanged) {
            notifyEditUiStateChanged();
        }
    }

    private boolean isChineseWord(char c) {
        Character.UnicodeBlock ub = Character.UnicodeBlock.of(c);
        if (ub == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || ub == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || ub == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || ub == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B) {
            return true;
        }
        return false;
    }

    private int getContentType(String text) {
        int type = 0;
        for (int i = 0; i < text.length(); ++i) {
            char ch = text.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) {
                type |= 1;
            } else if (isChineseWord(ch)) {
                type |= 2;
            } else {
                return 3;
            }
        }
        return type == 0 ? 3 : type - 1;
    }

    private void copy(String text, int toolbarActionId) {
        // The copy animation already reports success; no toast here.
        ClipboardManager clipboard = (ClipboardManager) mBoomPage.mActivity.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(null, text));
        Runnable closeAfterCopy = null;
        if (!mBoomPage.isEditMode()
                && BigBangSettings.get(mBoomPage.mActivity).isCloseBigBangAfterCopyEnabled()) {
            closeAfterCopy = new Runnable() {
                @Override
                public void run() {
                    if (!mBoomPage.isEditMode()) {
                        mBoomPage.requestCloseAfterCopy();
                    }
                }
            };
        }
        mBoomPage.playCopyChipAnimation(toolbarActionId, closeAfterCopy);
    }

    public void search(String text, int type) {
        // The Nova Text search overlay is not part of this port; hand the query to the browser.
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.bing.com/search?q=" + Uri.encode(text)));
        mBoomPage.mActivity.startActivity(intent);
    }

    private void share() {
        final String shareText = getSelectedText();
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, shareText);
        Intent i = Intent.createChooser(send, null);
        i.setFlags(Intent.FLAG_ACTIVITY_NO_HISTORY);
        mBoomPage.mActivity.startActivity(i);
    }

    private void initViews(View contentView) {
        mSelectRect = (LinearLayout) contentView.findViewById(R.id.boom_multi_selected_bg);
        mSelectBar = (RelativeLayout) contentView.findViewById(R.id.multi_selected_bar);
        mSelectBar.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                onScrollChanged();
            }
        });
        bindToolbarActions(mSelectBar);
    }

    private void initFakeViews(View contentView) {
        mFakeSelectBar = (RelativeLayout) contentView.findViewById(R.id.fake_multi_selected_bar);
        bindToolbarActions(mFakeSelectBar);
        refreshToolbarForCurrentMode();
    }

    private void bindToolbarActions(RelativeLayout toolbar) {
        final int[] actionIds = {
                R.id.all_search,
                R.id.all_dict,
                R.id.all_cut,
                R.id.all_share,
                R.id.all_copy,
                R.id.all_url,
                R.id.all_contact
        };
        for (int actionId : actionIds) {
            final View actionView = toolbar.findViewById(actionId);
            actionView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dispatchToolbarAction(v.getId());
                }
            });
            if (actionId == R.id.all_search) {
                // Long press = open the result in a freeform window, the same as holding
                // the engine icon in Gevo's quick search.
                actionView.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        HammerActions.search(mBoomPage.mActivity, getSelectedText(), true);
                        return true;
                    }
                });
            }
        }
        final View cancel = toolbar.findViewById(R.id.all_cancel);
        if (cancel != null) {
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mBoomPage.handleClick();
                }
            });
        }
    }

    private void dispatchToolbarAction(int actionId) {
        if (mBoomPage.isEditMode()) {
            if (!mBoomPage.canModifyEditText()) {
                return;
            }
            if (actionId == R.id.all_search) {
                mBoomPage.deleteEditSelection();
            } else if (actionId == R.id.all_dict) {
                mBoomPage.clearEditSelection();
            } else if (actionId == R.id.all_cut) {
                mBoomPage.cutEditSelection();
            } else if (actionId == R.id.all_share) {
                mBoomPage.copyEditSelection(actionId);
            } else if (actionId == R.id.all_copy) {
                mBoomPage.pasteEditSelection();
            }
            return;
        }
        if (actionId == R.id.all_search) {
            // Same search flow as GestureEVO: configured link/app, or the QuickSearch
            // overlay, where a long press on the engine icon opens results in freeform.
            HammerActions.search(mBoomPage.mActivity, getSelectedText(), false);
        } else if (actionId == R.id.all_dict) {
            // The dictionary slot now hands the selection to GestureEVO's translation
            // target (the app chosen under 屏幕内容设置 → 翻译应用).
            HammerActions.translate(mBoomPage.mActivity, getSelectedText());
        } else if (actionId == R.id.all_cut) {
            mBoomPage.splitSelectedWordsToChars();
        } else if (actionId == R.id.all_share) {
            share();
        } else if (actionId == R.id.all_copy) {
            copy(getSelectedText(), actionId);
        } else if (actionId == R.id.all_url) {
            openSelectedUrl();
        } else if (actionId == R.id.all_contact) {
            dialSelectedNumber();
        }
    }

    /**
     * Original conditional slot: a selection that is exactly one URL or phone number gets a
     * dedicated button between the word tools and share.
     */
    private void updateContextualButtons(RelativeLayout toolbar) {
        final ImageView urlButton = (ImageView) toolbar.findViewById(R.id.all_url);
        final ImageView contactButton = (ImageView) toolbar.findViewById(R.id.all_contact);
        if (urlButton == null || contactButton == null) {
            return;
        }
        String url = null;
        String phone = null;
        if (!mBoomPage.isEditMode() && hasSelection()) {
            final String selected = getSelectedText().trim();
            url = extractSingleUrl(selected);
            if (url == null) {
                phone = extractSinglePhoneNumber(selected);
            }
        }
        urlButton.setVisibility(url != null ? View.VISIBLE : View.GONE);
        contactButton.setVisibility(phone != null ? View.VISIBLE : View.GONE);
    }

    /** Mirrors Utils.getSelTextUrl: Linkify must cover the whole selection. */
    private static String extractSingleUrl(String text) {
        if (text.isEmpty()) {
            return null;
        }
        final SpannableString linked = new SpannableString(text);
        if (!Linkify.addLinks(linked, Linkify.WEB_URLS)) {
            return null;
        }
        final URLSpan[] spans = linked.getSpans(0, linked.length(), URLSpan.class);
        if (spans.length == 0) {
            return null;
        }
        final String url = spans[0].getURL();
        int length = url.length();
        if (!text.startsWith("http")) {
            if (url.startsWith("https://")) {
                length -= 8;
            }
            if (url.startsWith("http://")) {
                length -= 7;
            }
        }
        return length == text.length() ? url : null;
    }

    /** Mirrors ContactUtils.isPhoneNumberValid without pulling in libphonenumber. */
    private static String extractSinglePhoneNumber(String text) {
        if (text.length() < 5 || text.length() > 16) {
            return null;
        }
        int digits = 0;
        for (int i = 0; i < text.length(); ++i) {
            final char c = text.charAt(i);
            if (Character.isDigit(c)) {
                ++digits;
            } else if (c == '+' && i == 0) {
                // country prefix
            } else if (c == ' ' || c == '-') {
                // separators are allowed inside a number
            } else {
                return null;
            }
        }
        return digits >= 5 ? text : null;
    }

    private void openSelectedUrl() {
        final String url = extractSingleUrl(getSelectedText().trim());
        if (url == null) {
            return;
        }
        try {
            mBoomPage.mActivity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {
            // No browser installed; the original swallows the same failure.
        }
    }

    private void dialSelectedNumber() {
        final String phone = extractSinglePhoneNumber(getSelectedText().trim());
        if (phone == null) {
            return;
        }
        try {
            mBoomPage.mActivity.startActivity(
                    new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone)));
        } catch (Exception ignored) {
            // No dialer installed.
        }
    }

    /** Reuses the same five slots while preventing normal-mode actions from leaking into edit mode. */
    public void refreshToolbarForCurrentMode() {
        updateFakeToolbarContainerForCurrentMode();
        configureToolbar(mSelectBar);
        configureToolbar(mFakeSelectBar);
        // Original: the selection frame uses a lighter outline while editing.
        if (mSelectRect != null) {
            mSelectRect.setBackgroundResource(mBoomPage.isEditMode()
                    ? R.drawable.boom_multi_select_bg_edit
                    : R.drawable.boom_multi_select_bg);
        }
    }

    private void updateFakeToolbarContainerForCurrentMode() {
        if (mFakeSelectBar == null || !(mFakeSelectBar.getParent() instanceof View)) {
            return;
        }
        final View container = (View) mFakeSelectBar.getParent();
        final ViewGroup.LayoutParams layoutParams = container.getLayoutParams();
        if (!(layoutParams instanceof ViewGroup.MarginLayoutParams)) {
            return;
        }
        final ViewGroup.MarginLayoutParams marginParams =
                (ViewGroup.MarginLayoutParams) layoutParams;
        final int expectedTopMargin = mBoomPage.isEditMode()
                ? 0
                : mBoomPage.mActivity.getResources().getDimensionPixelOffset(
                        R.dimen.fake_select_bar_margin_top);
        if (marginParams.topMargin == expectedTopMargin) {
            return;
        }
        // A pinned edit toolbar belongs in the header gap. The normal toolbar
        // retains its legacy inset, while this prevents it covering row one.
        marginParams.topMargin = expectedTopMargin;
        container.setLayoutParams(marginParams);
    }

    private void configureToolbar(RelativeLayout toolbar) {
        if (toolbar == null) {
            return;
        }
        // The original keeps the round cancel button in the centre of the normal
        // selection bar; edit mode already carries the same glyph as its middle icon.
        final View cancelBtn = toolbar.findViewById(R.id.all_cancel);
        if (cancelBtn != null) {
            cancelBtn.setVisibility(mBoomPage.isEditMode() ? View.GONE : View.VISIBLE);
        }
        final ImageView first = (ImageView) toolbar.findViewById(R.id.all_search);
        final ImageView second = (ImageView) toolbar.findViewById(R.id.all_dict);
        final ImageView third = (ImageView) toolbar.findViewById(R.id.all_cut);
        final ImageView fourth = (ImageView) toolbar.findViewById(R.id.all_share);
        final ImageView fifth = (ImageView) toolbar.findViewById(R.id.all_copy);
        if (mBoomPage.isEditMode()) {
            configureEditToolbarLayout(first, second, third, fourth, fifth);
            final boolean editActionsEnabled = mBoomPage.canModifyEditText();
            setToolbarButton(first, R.drawable.boom_edit_selection_delete,
                    R.string.bigbang_edit_selection_delete, editActionsEnabled);
            setToolbarButton(second, R.drawable.boom_edit_selection_cancel,
                    R.string.bigbang_edit_selection_cancel, editActionsEnabled);
            setToolbarButton(third, R.drawable.boom_edit_selection_cut,
                    R.string.bigbang_edit_selection_cut, editActionsEnabled);
            setToolbarButton(fourth, R.drawable.boom_edit_selection_copy,
                    R.string.bigbang_edit_selection_copy, editActionsEnabled);
            // Original BigBang keeps selection-paste actionable whenever the
            // edit session is actionable. Clipboard contents are read on click,
            // avoiding a disabled button caused by clipboard callback timing.
            setToolbarButton(fifth, R.drawable.boom_edit_selection_paste,
                    R.string.bigbang_edit_selection_paste,
                    editActionsEnabled);
            updateContextualButtons(toolbar);
            return;
        }
        restoreNormalToolbarLayout(first, second, third, fourth, fifth);
        setToolbarButton(first, R.drawable.selector_bigbang_btn_search, 0, true);
        setToolbarButton(second, R.drawable.selector_bigbang_btn_dictionary, 0, true);
        setToolbarButton(third, R.drawable.selector_bigbang_btn_participle, 0, true);
        setToolbarButton(fourth, R.drawable.selector_bigbang_btn_share, 0, true);
        setToolbarButton(fifth, R.drawable.selector_bigbang_btn_copy, 0, true);
        updateContextualButtons(toolbar);
    }

    private void setToolbarButton(ImageView button, int drawableRes, int descriptionRes, boolean enabled) {
        button.setImageResource(drawableRes);
        button.setContentDescription(descriptionRes == 0
                ? null : mBoomPage.mActivity.getString(descriptionRes));
        button.setEnabled(enabled);
        // Edit icons carry the original disabled bitmap in their selectors;
        // applying an extra alpha here would make that state darker than stock.
        button.setAlpha(enabled || mBoomPage.isEditMode() ? 1f : 0.38f);
    }

    /** Returns the on-screen toolbar instance, including the pinned fake bar. */
    ImageView getVisibleToolbarAction(int actionId) {
        final RelativeLayout toolbar = mFakeSelectBar != null
                && mFakeSelectBar.getVisibility() == View.VISIBLE
                ? mFakeSelectBar
                : mSelectBar;
        return toolbar == null ? null : (ImageView) toolbar.findViewById(actionId);
    }

    /** Matches the original edit-selection bar: delete | cancel | cut, copy, paste. */
    private void configureEditToolbarLayout(ImageView delete, ImageView cancel, ImageView cut,
                                             ImageView copy, ImageView paste) {
        final int gap = mBoomPage.mActivity.getResources().getDimensionPixelSize(
                R.dimen.edit_selection_toolbar_gap);
        placeToolbarButton(delete, RelativeLayout.ALIGN_PARENT_START, 0, 0, 0, 0);
        placeToolbarButton(cancel, RelativeLayout.CENTER_HORIZONTAL, 0, 0, 0, 0);
        placeToolbarButton(cut, RelativeLayout.LEFT_OF, copy.getId(), 0, gap, 0);
        placeToolbarButton(copy, RelativeLayout.LEFT_OF, paste.getId(), 0, gap, 0);
        placeToolbarButton(paste, RelativeLayout.ALIGN_PARENT_END, 0, 0, 0, 0);
    }

    private void restoreNormalToolbarLayout(ImageView search, ImageView dict, ImageView cut,
                                             ImageView share, ImageView copy) {
        placeToolbarButton(search, RelativeLayout.ALIGN_PARENT_START, 0, 0, 0, 0);
        placeToolbarButton(dict, RelativeLayout.RIGHT_OF, search.getId(), 0, 0, 0);
        placeToolbarButton(cut, RelativeLayout.RIGHT_OF, dict.getId(), 0, 0, 0);
        placeToolbarButton(share, RelativeLayout.LEFT_OF, copy.getId(), 0,
                mBoomPage.mActivity.getResources().getDimensionPixelSize(
                        R.dimen.edit_selection_toolbar_normal_share_margin), 0);
        placeToolbarButton(copy, RelativeLayout.ALIGN_PARENT_END, 0, 0,
                mBoomPage.mActivity.getResources().getDimensionPixelSize(
                        R.dimen.edit_selection_toolbar_normal_copy_margin), 0);
    }

    private void placeToolbarButton(ImageView button, int rule, int anchorId,
                                    int leftMargin, int rightMargin, int topMargin) {
        final RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams)
                button.getLayoutParams();
        params.removeRule(RelativeLayout.ALIGN_PARENT_START);
        params.removeRule(RelativeLayout.ALIGN_PARENT_END);
        params.removeRule(RelativeLayout.RIGHT_OF);
        params.removeRule(RelativeLayout.LEFT_OF);
        params.removeRule(RelativeLayout.CENTER_HORIZONTAL);
        if (anchorId == 0) {
            params.addRule(rule);
        } else {
            params.addRule(rule, anchorId);
        }
        params.leftMargin = leftMargin;
        params.rightMargin = rightMargin;
        params.topMargin = topMargin;
        button.setLayoutParams(params);
    }

    private void notifyEditUiStateChanged() {
        if (mBoomPage.isEditMode()) {
            mBoomPage.notifyEditUiStateChanged();
        }
    }

    public boolean hasSelection() {
        return mSelectedId.size() > 0;
    }

    public boolean isAllSelected() {
        return mSelectedId.size() == mBoomPage.mLayout.getWordCount() && mSelectedId.size() > 0;
    }

    public String getSelectedText() {
        final int wordCount = mBoomPage.mLayout.getWordCount();
        if (mSelectedId.size() == wordCount) {
            return mBoomPage.mLayout.getOriText();
        }
        StringBuilder res = new StringBuilder();
        int last = -1;
        for (Integer cur : mSelectedId) {
            if (last == -1) {
                res.append(mBoomPage.mLayout.getWord(cur));
            } else if (cur == last + 1) {
                final int end = cur == wordCount - 1 ?
                        mBoomPage.mLayout.getOriText().length() : mBoomPage.mLayout.getWordEnd(cur);
                res.append(mBoomPage.mLayout.getOriText(mBoomPage.mLayout.getWordEnd(last), end));
            } else {
                res.append(mBoomPage.mLayout.getWord(cur));
            }
            last = cur;
        }
        return res.toString();
    }

    private int getSelectRectHeight() {
        // Original: (rows * chipRowHeight) + cancelButtonHeight, where the cancel
        // button is the 38dp toolbar icon. Image rows use their own height.
        return mBoomPage.getRowsHeight(mSelectedTopRow, mSelectedBottomRow)
                + getSelectBarHeight();
    }

    private int getSelectRectY(int row) {
        // Original: the selection rectangle's top border runs through the centre
        // of the toolbar buttons, so it is offset by half a button height.
        return mBoomPage.getRowTop(row) - getSelectBarHeight() / 2;
    }

    private int getSelectBarY(int row) {
        // Original has a single formula for both bar instances:
        // rectY - halfButtonHeight + rect.paddingTop (the padding is zero here).
        return getSelectRectY(row) - getSelectBarHeight() / 2;
    }

    /** Toolbar icon height, captured before the bar height is stretched. */
    private int mToolbarHeight;

    private int getSelectBarHeight() {
        if (mToolbarHeight > 0) {
            return mToolbarHeight;
        }
        // Never read mSelectBar.getHeight() here: by the second selection it has
        // already been stretched to rectHeight + iconHeight, which would make
        // every recalculation grow again. The icon drawable keeps the row height.
        final android.graphics.drawable.Drawable icon =
                mBoomPage.mActivity.getDrawable(R.drawable.selector_bigbang_btn_search);
        final int height = icon == null ? 0 : icon.getIntrinsicHeight();
        mToolbarHeight = height > 0
                ? height
                : (int) TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_DIP,
                        38,
                        mBoomPage.mActivity.getResources().getDisplayMetrics());
        return mToolbarHeight;
    }

    private void showSelBarAndBgRect(int row) {
        mSelectBar.setVisibility(View.VISIBLE);
        mSelectRect.setVisibility(View.VISIBLE);
        // Original: getSelectBarHeight() = rectHeight + cancelHeight. The cancel
        // button is bottom-aligned inside this bar, so it has to be taller than
        // the frame or it would sit in the icon row instead of on the border.
        final ViewGroup.LayoutParams barParams = mSelectBar.getLayoutParams();
        final int barHeight = getSelectRectHeight() + getSelectBarHeight();
        if (barParams.height != barHeight) {
            barParams.height = barHeight;
            mSelectBar.setLayoutParams(barParams);
        }
        mSelectBar.setTranslationY(getSelectBarY(row));
        mSelectRect.setTranslationY(getSelectRectY(row));
        BoomAnimator.makeBarAndRectShowAnimation(mSelectBar, mSelectRect, getSelectRectHeight());
    }

    private void hideSelectBarAndRect() {
        mSelectedTopRow = -1;
        mSelectedBottomRow = -1;
        BoomAnimator.makeBarAndRectHideAnimation(mSelectBar, mSelectRect);
        if (mFakeSelectBar != null && mFakeSelectBar.getVisibility() == View.VISIBLE) {
            mFakeSelectBar.setVisibility(View.INVISIBLE);
        }
    }

    private void positionSelBar(int row) {
        // Original positionSelBarAndRect() animates the bar height together with the
        // translation, so the bottom-aligned cancel button keeps riding the frame's
        // bottom edge as the selection grows across rows.
        BoomAnimator.makeHeightAnimation(
                mSelectBar,
                getSelectRectHeight() + getSelectBarHeight(),
                mSelectBar.getTranslationY(),
                getSelectBarY(row)
        );
    }

    private void positionSelectRect(int row) {
        BoomAnimator.makeHeightAnimation(mSelectRect, getSelectRectHeight(), mSelectRect.getTranslationY(), getSelectRectY(row));
    }

    private void moveChipRows() {
        final int rowCount = mBoomPage.mLayout.getRowCount();
        if (mSelectedTopRow == -1 || mSelectedBottomRow == -1) {
            for (int i = 0; i < rowCount; ++i) {
                mBoomPage.moveChipRow(i, 0);
            }
        } else {
            for (int i = 0; i < rowCount; ++i) {
                float end;
                if (i < mSelectedTopRow) {
                    end = mRowMoveUpOffset;
                } else if (i > mSelectedBottomRow) {
                    end = mRowMoveDownOffset;
                } else {
                    end = 0;
                }
                mBoomPage.moveChipRow(i, end);
            }
        }
    }

    @Override
    public void onScrollChanged() {
        mBoomPage.onScrollerChanged();
        if (!hasSelection()) return;
        if (mSelectBar != null && mFakeSelectBar != null) {
            final View pinnedBarContainer = (View) mFakeSelectBar.getParent();
            final Rect pinnedBarRect = new Rect();
            if (pinnedBarContainer == null || !pinnedBarContainer.getGlobalVisibleRect(pinnedBarRect)) {
                return;
            }
            final int[] selectBarLocation = new int[2];
            mSelectBar.getLocationOnScreen(selectBarLocation);
            mSelectBarRect.set(
                    selectBarLocation[0],
                    selectBarLocation[1],
                    selectBarLocation[0] + mSelectBar.getWidth(),
                    selectBarLocation[1] + mSelectBar.getHeight()
            );
            if (mEnableFakeSelectBar) {
                // Original SelectToolbar.onScrollChanged(): the top switch keys off the
                // bar's top edge, the bottom switch off the cancel button's own bottom.
                // Using the whole bar's bottom made any tall (multi-row) selection pin
                // the toolbar early and left the cancel glyph riding the icon row.
                final View cancelButton = mSelectBar.findViewById(R.id.all_cancel);
                final int cancelBottom;
                if (cancelButton != null && cancelButton.getHeight() > 0) {
                    final int[] cancelLocation = new int[2];
                    cancelButton.getLocationOnScreen(cancelLocation);
                    cancelBottom = cancelLocation[1] + cancelButton.getHeight();
                } else {
                    cancelBottom = mSelectBarRect.bottom;
                }
                if (mSelectBarRect.top <= pinnedBarRect.top) {
                    showFakeSelectBar(true);
                } else if (cancelBottom >= pinnedBarRect.bottom) {
                    showFakeSelectBar(false);
                } else {
                    mFakeSelectBar.setVisibility(View.INVISIBLE);
                    mSelectBar.setVisibility(View.VISIBLE);
                }
                return;
            }
            // The bar belongs to the selection, so it simply travels with the chips. Once the
            // selection is scrolled out of sight the bar goes with it, which is expected.
            if (mFakeSelectBar.getVisibility() == View.VISIBLE) {
                mFakeSelectBar.setVisibility(View.INVISIBLE);
            }
            if (mSelectBar.getVisibility() != View.VISIBLE) {
                mSelectBar.setVisibility(View.VISIBLE);
            }
        }
    }

    private void showFakeSelectBar(boolean alignTop) {
        RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) mFakeSelectBar.getLayoutParams();
        final int expectedRule = alignTop
                ? RelativeLayout.ALIGN_PARENT_TOP : RelativeLayout.ALIGN_PARENT_BOTTOM;
        final int oppositeRule = alignTop
                ? RelativeLayout.ALIGN_PARENT_BOTTOM : RelativeLayout.ALIGN_PARENT_TOP;
        // This method runs from scroll and global-layout callbacks. Reapplying
        // identical rules would schedule another layout and make an off-screen
        // selection bar continually relayout, so only move it when needed.
        if (mFakeSelectBar.getVisibility() == View.VISIBLE
                && mSelectBar.getVisibility() == View.INVISIBLE
                && params.getRule(expectedRule) != 0
                && params.getRule(oppositeRule) == 0) {
            return;
        }
        if (alignTop) {
            params.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            params.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        } else {
            params.removeRule(RelativeLayout.ALIGN_PARENT_TOP);
            params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        }
        mFakeSelectBar.setLayoutParams(params);
        refreshToolbarForCurrentMode();
        mSelectBar.setVisibility(View.INVISIBLE);
        mFakeSelectBar.setVisibility(View.VISIBLE);
    }
}
