package io.github.lumiagg.gestureevo.inspire

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.Point
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import io.github.lumiagg.gestureevo.R
import io.github.lumiagg.gestureevo.gesture.EventBusManager
import io.github.lumiagg.gestureevo.gesture.InspireEvent
import io.github.lumiagg.gestureevo.gesture.GestureService
import io.github.lumiagg.gestureevo.inspire.hammer.BoomAnimator
import io.github.lumiagg.gestureevo.inspire.hammer.BoomChipPage
import io.github.lumiagg.gestureevo.inspire.hammer.HammerOcrLoader
import io.github.lumiagg.gestureevo.inspire.hammer.HammerSession
import io.github.lumiagg.gestureevo.inspire.hammer.runSuspendCatching
import io.github.lumiagg.gestureevo.utils.TransparentActivityLauncher
import io.github.lumiagg.gestureevo.utils.CurrentPackageProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Smartisan-style exploded-text screen.
 *
 * This is a separate activity on purpose. Nesting Smartisan's page inside GestureEVO's
 * MaterialCardView constrained its size and offset, which broke the selection toolbar's
 * placement and made the overlay flash the GestureEVO layout first. Nova Text launches the same
 * page from its own activity, and so does this.
 */
class HammerActivity : AppCompatActivity() {

    private var page: BoomChipPage? = null
    private var currentWords: List<String> = emptyList()
    private lateinit var sheet: View
    private var applyEditingState: ((Boolean) -> Unit)? = null
    /** 重新炸词时盖住整屏的涟漪；只在点过那个按钮之后才创建。 */
    private var reboomRipple: View? = null
    /** 当前这一轮重新炸词的编号；用来丢掉慢到的上一轮结果。 */
    private var reboomToken = 0
    /** Height the sheet wants before the IME is taken into account. */
    private var desiredSheetHeight = 0
    private var imeBottomInset = 0
    /** Capture generation this sheet was opened for; see [HammerSession.generation]. */
    private var sessionGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(R.anim.no_anim, R.anim.no_anim)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBack()
            }
        })

        val card = layoutInflater.inflate(R.layout.boom_activity_layout, null, false)
        sheet = card
        sessionGeneration = HammerSession.generation
        setContentView(card)

        // setContentView(View) re-creates the params as MATCH_PARENT and throws away the
        // margins declared on the XML root, so the insets have to be applied here.
        val density = resources.displayMetrics.density
        val sideInset = (HammerAppearance.sideInsetDp * density).toInt()
        // Height follows the chip rows; the container's AT_MOST spec keeps it on screen.
        // Start at the minimum size; applyContentHeight() grows it once the chips exist.
        card.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (320 * density).toInt(),
            Gravity.CENTER
        ).apply {
            val bottomGap = maxOf(navigationBarHeight(), statusBarHeight())
            setMargins(sideInset, statusBarHeight(), sideInset, bottomGap)
        }
        card.clipToOutline = true
        card.elevation = 12 * density

        val editorArea = card.findViewById<View>(R.id.boom_page)
        page = BoomChipPage(this, editorArea, false)
        bindHeader(card)
        bindAdjacentPull()
        applyNightHeaderIcons(card)
        liftAboveKeyboard(card)

        // The sheet height follows its content, so header and dismiss button need real space
        // reserved inside the scrolling area instead of floating over it.
        card.findViewById<View>(R.id.hammer_dismiss)?.apply {
            bringToFront()
            setOnClickListener { finish() }
        }
        loadWords()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.no_anim, R.anim.no_anim)
    }

    override fun onResume() {
        super.onResume()
        HammerSession.sheetVisible = true
    }

    override fun onPause() {
        HammerSession.sheetVisible = false
        super.onPause()
    }

    /**
     * The panel is a one-shot sheet: once something else covers it, the words on screen belong
     * to the previous press.
     *
     * Without this, tapping a URL (or any action that leaves for another app) parked the
     * activity in the background. `singleTask` then brought that same instance back on the next
     * press, so the previous result reappeared instead of the new one.
     */
    override fun onStop() {
        super.onStop()
        if (!isFinishing && !isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        (reboomRipple as? HammerActivationView)?.cancel()
        reboomRipple = null
        if (::sheet.isInitialized) sheet.animate().cancel()
        // BoomChipPage 在构造时把剪贴板监听注册到了系统服务上，只有 release() 会注销。
        // 监听器是匿名内部类，持有整个页面、页面又持有这个 Activity；不调用的话每按
        // 一次就留下一个活着的 Activity 和它整棵词块视图树。
        page?.release()
        page = null
        // 全屏截图和裁剪图只在面板活着的时候有用（OCR 换源、上下拉补段）。留在
        // HammerSession 会一直占着十几 MB 像素数据，下次按压才被覆盖。
        // 只在真正关面板、且没有新会话接手时丢：旋转屏幕会重建 Activity，而面板刚
        // 关就按下的下一次按压可能已经在截图了。
        if (isFinishing && HammerSession.generation == sessionGeneration) {
            HammerSession.clearScreenshot()
        }
        // 面板自己关掉时，服务端还在等"词准备好了"这个信号（最多 8 秒）。不补这一下，
        // 关掉面板后的几秒里按压是死的，看着就像卡住了。
        if (isFinishing) HammerSession.markReady()
        super.onDestroy()
    }

    /** Mirrors the original back key: clear selection, then leave edit mode, then close. */
    private fun handleBack() {
        // 重新炸词期间面板是隐藏的，屏幕上只有涟漪在转：这个阶段的返回先取消这一轮，
        // 把原来的词表原样放回来，而不是把面板整个关掉。
        if (sheet.visibility != View.VISIBLE) {
            reboomToken += 1
            restoreSheet(reboomToken)
            return
        }
        val current = page
        if (current != null) {
            if (current.hasSelection()) {
                current.handleClick()
                return
            }
            if (current.isEditMode()) {
                commitEdit {
                    applyEditingState?.invoke(false)
                    window.decorView.post { applyContentHeight() }
                }
                return
            }
        }
        finish()
    }

    /**
     * The sheet must hug its chips. `wrap_content` inside a FrameLayout only yields the
     * AT_MOST bound, which lets the scroll view stretch and leaves a large empty tail,
     * so the height is measured from the chip container and clamped to [min, max].
     */
    private fun applyContentHeight() {
        val content = sheet.findViewById<View>(R.id.boom_content) ?: return
        val table = sheet.findViewById<View>(R.id.boom_table) ?: return
        val scroller = sheet.findViewById<View>(R.id.boom_scroller) ?: return
        if (content.height <= 0) return

        // Read the bars from their declared dimens. Measuring them here is racy:
        // right after a mode switch the header can still report 0 and the sheet
        // ends up one bar short.
        val header = resources.getDimensionPixelSize(R.dimen.top_bar_content_height)
        val footer = resources.getDimensionPixelSize(R.dimen.bottom_bar_content_height)
        desiredSheetHeight = header + footer +
                verticalMargins(scroller) + scroller.paddingTop + scroller.paddingBottom +
                verticalMargins(table) + table.paddingTop + table.paddingBottom +
                content.height
        applySheetHeight()
    }

    /**
     * Applies [desiredSheetHeight] while respecting the keyboard. The original page keeps
     * its header pinned and lets the content area give way; sliding the whole card up
     * pushes the header off-screen, so the sheet shrinks instead.
     */
    private fun applySheetHeight() {
        if (!::sheet.isInitialized || desiredSheetHeight <= 0) return
        val params = sheet.layoutParams as? FrameLayout.LayoutParams ?: return
        val density = resources.displayMetrics.density
        val screenHeight = resources.displayMetrics.heightPixels
        val topGap = statusBarHeight()
        val bottomGap = maxOf(navigationBarHeight(), statusBarHeight())
        val normalMax = screenHeight - topGap - bottomGap
        val imeOpen = imeBottomInset > 0
        val heightLimit = if (imeOpen) {
            (screenHeight - imeBottomInset - topGap).coerceAtLeast((160 * density).toInt())
        } else {
            normalMax
        }
        val maxAllowed = minOf(normalMax, heightLimit)
        val minAllowed = minOf((320 * density).toInt(), maxAllowed)
        val newHeight = desiredSheetHeight.coerceIn(minAllowed, maxAllowed)
        // Keyboard open: stay below the status bar. Closed: keep the stock centering.
        val newGravity = if (imeOpen) Gravity.TOP else Gravity.CENTER
        sheet.translationY = 0f
        // Assigning layoutParams always schedules a layout pass, and applyContentHeight()
        // is driven by a layout listener on the chip container. Writing the same height
        // back would make that listener fire again for every measurement, so stop here
        // when nothing actually changed.
        if (params.height == newHeight && params.gravity == newGravity) return
        params.height = newHeight
        params.gravity = newGravity
        sheet.layoutParams = params
    }

    /** The sheet height has to reserve the margins the scroll view and table declare. */
    private fun verticalMargins(view: View): Int {
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return 0
        return params.topMargin + params.bottomMargin
    }


    private fun bindHeader(root: View) {
        val leadingNormal = root.findViewById<View>(R.id.boom_header_leading_normal)
        val leadingEdit = root.findViewById<View>(R.id.boom_header_leading_edit)
        val trailingNormal = root.findViewById<View>(R.id.boom_header_trailing_normal)
        val trailingEdit = root.findViewById<View>(R.id.boom_header_trailing_edit)

        val dismiss = root.findViewById<View>(R.id.hammer_dismiss)
        val keyboard = root.findViewById<View>(R.id.hammer_keyboard)
        val footerHistory = root.findViewById<View>(R.id.boom_footer_history)
        val undo = root.findViewById<View>(R.id.boom_footer_undo)
        val redo = root.findViewById<View>(R.id.boom_footer_redo)
        val header = root.findViewById<View>(R.id.boom_header)
        val titlebar = root.findViewById<View>(R.id.boom_titlebar)
        val footer = root.findViewById<View>(R.id.boom_footer)
        val pageArea = root.findViewById<View>(R.id.boom_page)

        fun setEditing(editing: Boolean) {
            leadingNormal.visibility = if (editing) View.GONE else View.VISIBLE
            trailingNormal.visibility = if (editing) View.GONE else View.VISIBLE
            leadingEdit.visibility = if (editing) View.VISIBLE else View.GONE
            trailingEdit.visibility = if (editing) View.VISIBLE else View.GONE
            dismiss.visibility = if (editing) View.GONE else View.VISIBLE
            keyboard.visibility = if (editing) View.VISIBLE else View.GONE
            footerHistory.visibility = if (editing) View.VISIBLE else View.GONE

            // Same 48dp row in both states: the floating card has no status bar to
            // reserve, so only the background and the icons change.
            val headerHeight = resources.getDimensionPixelSize(R.dimen.top_bar_content_height)
            header.layoutParams = header.layoutParams.apply { height = headerHeight }
            // Keep the 9-patch at its natural 48dp row: stretching it to 120dp makes
            // its top-anchored stretch band smear. Only the content row carries it.
            titlebar.setBackgroundResource(
                if (editing) R.drawable.titlebar_bg_edit else R.drawable.v2_normal_title_bar_bg
            )
            // swapDrawable would otherwise re-apply the bitmap's own padding and
            // shove the buttons out of the 48dp row.
            titlebar.setPadding(0, 0, 0, 0)
            (pageArea.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                topMargin = headerHeight
                pageArea.layoutParams = this
            }
            footer.setBackgroundResource(
                if (editing) R.drawable.boom_mask_bottom_edit else R.drawable.v2_normal_bottom_bar_bg
            )
            footer.setPadding(0, 0, 0, 0)
        }
        applyEditingState = { editing -> setEditing(editing) }

        keyboard.setOnClickListener { page?.showEditorKeyboard() }
        undo.setOnClickListener { page?.undoEdit() }
        redo.setOnClickListener { page?.redoEdit() }
        page?.setOnEditUiStateListener { _, _, canUndo, canRedo ->
            undo.isEnabled = canUndo
            redo.isEnabled = canRedo
        }

        root.findViewById<View>(R.id.boom_header_edit).setOnClickListener {
            if (page?.enterEditMode() == true) {
                setEditing(true)
                // The footer has its own keyboard button, so edit mode starts
                // without forcing the IME up.
                window.decorView.post { applyContentHeight() }
            }
        }
        root.findViewById<View>(R.id.boom_header_exit_edit).setOnClickListener {
            commitEdit {
                setEditing(false)
                window.decorView.post { applyContentHeight() }
            }
        }

        // Selection shows the action bar inside the chip table, so the sheet has to
        // re-measure whenever the chip content grows or shrinks.
        root.findViewById<View>(R.id.boom_content)?.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) {
                sheet.post { applyContentHeight() }
            }
        }
        root.findViewById<View>(R.id.boom_header_close).setOnClickListener { finish() }
        val selectAllNormal = root.findViewById<ImageView>(R.id.boom_header_select_all)
        val selectAllEdit = root.findViewById<ImageView>(R.id.boom_header_edit_select_all)
        fun refreshSelectAllIcon() {
            val icon = if (page?.isAllSelected() == true) {
                R.drawable.action_bar_cancel_selected_selector
            } else {
                R.drawable.action_bar_choosetext_selector
            }
            selectAllNormal.setImageResource(icon)
            selectAllEdit.setImageResource(icon)
        }
        selectAllNormal.setOnClickListener {
            page?.selectAll()
            refreshSelectAllIcon()
        }
        selectAllEdit.setOnClickListener {
            page?.selectAll()
            refreshSelectAllIcon()
        }
        root.findViewById<View>(R.id.boom_header_share).setOnClickListener { shareAll() }
        // The original edit bar uses a save icon on the right; saving commits the edit.
        root.findViewById<View>(R.id.boom_header_edit_share).setOnClickListener {
            commitEdit {
                setEditing(false)
                window.decorView.post { applyContentHeight() }
            }
        }
        // Tap switches between the accessibility and OCR readings of the same region;
        // long press hands the screen over to a manual box selection.
        root.findViewById<View>(R.id.boom_header_copy).apply {
            setOnClickListener { toggleWordSource() }
            setOnLongClickListener {
                startOcrSelection()
                true
            }
        }
    }

    /**
     * 重新炸词：把面板收掉、在按压点播放一次涟漪，等取词真正完成再把面板弹回来。
     *
     * 涟漪是**真实的等待过程**，不是凑时长的装饰：词一准备好就立刻收掉，不额外拖延。
     * 面板隐藏用 [View.INVISIBLE] 而不是 GONE —— 卡片高度要留着，否则底部按钮位置会跳。
     */
    private fun reboom(next: List<String>?, nextSource: String, runOcr: Boolean) {
        // 每次重新炸词都给这一轮编号。退场动画是异步的，而取词可能比它更快返回；
        // 只有最新一轮才有权收场，否则慢到的旧轮次会把新面板又设成不可见。
        val token = ++reboomToken
        val ripple = ensureReboomRipple()
        val origin = rippleOrigin()
        // Accessibility never takes a screenshot (it is the fast path). The first OCR
        // request for such a round therefore has to capture the screen itself, after the
        // sheet has faded out and before the ripple appears, so neither ends up in the crop.
        val needsCapture = runOcr && !HammerSession.hasScreenshot()
        val hidden = CompletableDeferred<Unit>()

        sheet.animate().cancel()
        sheet.animate()
            .alpha(0f)
            .scaleX(0.96f)
            .scaleY(0.96f)
            .setDuration(REBOOM_HIDE_MS)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                hidden.complete(Unit)
                if (token != reboomToken) return@withEndAction
                sheet.visibility = View.INVISIBLE
                if (!needsCapture) {
                    ripple.alpha = 1f
                    ripple.startRepeating(origin.x.toFloat(), origin.y.toFloat())
                }
            }
            .start()

        lifecycleScope.launch {
            if (needsCapture) {
                val hiddenInTime = withTimeoutOrNull(REBOOM_HIDE_WAIT_MS) {
                    hidden.await()
                    true
                } ?: false
                if (token != reboomToken) return@launch
                if (!hiddenInTime) sheet.visibility = View.INVISIBLE
                // Let the compositor present the sheet-less frame before reading the screen.
                delay(REBOOM_CAPTURE_SETTLE_MS)
                if (token != reboomToken) return@launch
                captureOcrScreenshot()
                if (token != reboomToken) return@launch
                ripple.alpha = 1f
                ripple.startRepeating(origin.x.toFloat(), origin.y.toFloat())
            }
            val words = when {
                next != null -> next
                runOcr -> withContext(Dispatchers.Default) {
                    runSuspendCatching {
                        HammerOcrLoader(this@HammerActivity).recognizeSelection()?.words.orEmpty()
                    }.getOrDefault(emptyList())
                }
                else -> currentWords
            }

            if (token != reboomToken) return@launch

            if (words.isEmpty()) {
                // 没拿到任何词就如实收场，不留一块空面板等在那里
                ripple.cancel()
                Toast.makeText(
                    this@HammerActivity,
                    R.string.inspire_content_ocr_empty,
                    Toast.LENGTH_SHORT
                ).show()
                restoreSheet(token)
                return@launch
            }

            if (runOcr) {
                HammerSession.wordsOcr = words
            }
            HammerSession.words = words
            HammerSession.wordsSource = nextSource
            showWords(words, reboomToken = token)
        }
    }

    /** Grabs the screen while the sheet is hidden; used when the first source was accessibility. */
    private suspend fun captureOcrScreenshot() {
        if (HammerSession.hasScreenshot()) return
        val service = CurrentPackageProvider.accessibilityService() as? GestureService ?: return
        val rect = HammerSession.dragRect ?: return
        val shot = runSuspendCatching { service.takeManagedScreenshot() }.getOrNull() ?: return
        val cropped = shot.use { it.cropByRect(rect) } ?: return
        HammerSession.replaceScreenshot(cropped)
    }

    /** 取词失败时把面板原样放回来，并把涟漪收干净。 */
    private fun restoreSheet(token: Int) {
        if (token != reboomToken) return
        (reboomRipple as? HammerActivationView)?.cancel()
        sheet.animate().cancel()
        sheet.alpha = 1f
        sheet.scaleX = 1f
        sheet.scaleY = 1f
        sheet.visibility = View.VISIBLE
    }

    /** 涟漪要盖住整块屏幕，所以挂在 decorView 上而不是面板内部。 */
    private fun ensureReboomRipple(): HammerActivationView {
        (reboomRipple as? HammerActivationView)?.let { return it }
        val decor = window.decorView as ViewGroup
        val view = HammerActivationView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        decor.addView(view)
        reboomRipple = view
        return view
    }

    /** 涟漪优先从当初按压的位置扩散；没有记录就退到屏幕中央。 */
    private fun rippleOrigin(): Point {
        val origin = HammerSession.boomOrigin
        if (origin != null) return origin
        val metrics = resources.displayMetrics
        return Point(metrics.widthPixels / 2, metrics.heightPixels / 2)
    }

    /**
     * Swaps the sheet between the accessibility words and the OCR words for the same
     * region. Accessibility is computed before the sheet opens; OCR is only run the first
     * time the user asks for it.
     */
    private fun toggleWordSource() {
        when (HammerSession.wordsSource) {
            "a11y" -> {
                val ocr = HammerSession.wordsOcr
                if (!ocr.isNullOrEmpty()) {
                    reboom(ocr, "ocr", runOcr = false)
                } else {
                    reboom(null, "ocr", runOcr = true)
                }
            }
            "ocr", null -> {
                val a11y = HammerSession.wordsA11y
                if (!a11y.isNullOrEmpty()) {
                    reboom(a11y, "a11y", runOcr = false)
                } else {
                    // 这一轮本来就没有无障碍文本（走的就是 OCR 路径），
                    // 再点一次等于重新识别一遍，而不是什么都不做。
                    reboom(null, "ocr", runOcr = true)
                }
            }
            else -> reboom(null, "ocr", runOcr = true)
        }
    }

    /** Rebuilds the chip page for a new word list without recreating the activity. */
    private fun showWords(words: List<String>, reboomToken: Int = 0) {
        if (words.isEmpty()) return
        val text = words.joinToString("")
        val segment = buildSegment(words)
        val origin: Point? = HammerSession.boomOrigin
        window.decorView.post {
            if (reboomToken != 0 && reboomToken != this@HammerActivity.reboomToken) return@post
            currentWords = words
            // initWords appends rows; drop the previous reading first so a source
            // switch replaces the chips instead of stacking the OCR words below them.
            page?.prepareForReinit()
            page?.initWords(segment, text, -1, origin?.x ?: -1, origin?.y ?: -1)
            window.decorView.post {
                if (reboomToken != 0 && reboomToken != this@HammerActivity.reboomToken) return@post
                applyContentHeight()
                if (reboomToken != 0) {
                    finishReboom(reboomToken)
                } else if (sheet.visibility != View.VISIBLE) {
                    sheet.alpha = 1f
                    sheet.visibility = View.VISIBLE
                }
                // Hand the screen over: the ripple that has been running since the press
                // can stop now that the chips are actually on screen.
                HammerSession.markReady()
            }
        }
    }

    /**
     * 新一批词已经排版完成：收掉涟漪，把面板重新「炸」出来。
     *
     * 这里用项目里已有的 [BoomAnimator.makeBoomAnimation]（缩放 + 淡入，200ms），
     * 和首次炸词时词块出现的方式一致，所以看起来就是又炸了一次。
     */
    private fun finishReboom(token: Int) {
        if (token != reboomToken) return
        (reboomRipple as? HammerActivationView)?.fadeOutAndStop { }
        // 先把还没跑完的退场动画掐掉，否则它的 withEndAction 会把刚恢复的面板又设成不可见
        sheet.animate().cancel()
        sheet.alpha = 0f
        sheet.scaleX = 1f
        sheet.scaleY = 1f
        sheet.visibility = View.VISIBLE
        sheet.post {
            if (token == reboomToken) {
                // 这一次是整个面板一起缩放 + 淡入。开硬件层只为了这 200ms：让几百个词块
                // 光栅化成一张图再整体淡入，而不是每帧把每个子视图的半透明叠一遍。
                // 常驻硬件层则相反 —— 滚动、选中、动画每帧都要整层重传。
                sheet.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                BoomAnimator.makeBoomAnimation(sheet)
                sheet.postDelayed({
                    if (!isFinishing && !isDestroyed) {
                        sheet.setLayerType(View.LAYER_TYPE_NONE, null)
                    }
                }, BoomAnimator.BOOM_DURATION + 60L)
            }
        }
    }

    /** Commits the edit session, then re-segments the edited text with GestureEVO's segmenter. */
    private fun commitEdit(onDone: () -> Unit) {
        val current = page ?: return
        if (!current.beginEditCommit()) return
        val editedText = current.getEditText()
        if (editedText.isNullOrBlank()) {
            if (current.commitEditMode(intArrayOf(-1))) onDone() else current.cancelEditCommit()
            return
        }
        lifecycleScope.launch {
            val words = withContext(Dispatchers.Default) {
                SmartSegmenter.segment(this@HammerActivity.applicationContext, editedText)
            }
            if (current.commitEditMode(buildSegment(words))) {
                onDone()
            } else {
                current.cancelEditCommit()
            }
        }
    }

    private fun shareAll() {
        val text = page?.originalText ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, getString(R.string.hammer_action_share)))
    }

    private fun copyAll() {
        val text = page?.originalText ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("bigbang", text))
    }


    /**
     * Lifts the sheet so its bottom sits above the keyboard. The window itself keeps
     * its layout untouched; only a translation is applied, so no re-measure happens
     * when the IME appears or disappears.
     */
    private fun liftAboveKeyboard(root: View) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            if (ime != imeBottomInset) {
                imeBottomInset = ime
                view.post { applySheetHeight() }
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    /** Leaves a fading fingerprint at the press point once the chips have exploded. */
    private fun showPressMarker(root: View, origin: Point) {
        if (isFinishing || isDestroyed) return
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        val marker = HammerActivationView(this)
        (root as? ViewGroup)?.addView(
            marker,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        marker.showMarker(
            origin.x - location[0].toFloat(),
            origin.y - location[1].toFloat()
        ) {
            (marker.parent as? ViewGroup)?.removeView(marker)
        }
    }


    /** Pull up/down to append the rows above/below the current band. */
    private fun bindAdjacentPull() {
        val loader = HammerOcrLoader(this)
        page?.setOnAdjacentRequestListener(object : BoomChipPage.OnAdjacentRequestListener {
            override fun onAdjacentRequest(direction: String) {
                lifecycleScope.launch {
                    val extra = withContext(Dispatchers.Default) {
                        runSuspendCatching { loader.recognizeAdjacent(direction) }.getOrNull()
                    }
                    val current = page ?: return@launch
                    if (extra == null || extra.words.isEmpty() || currentWords.isEmpty()) {
                        current.finishAdjacentPull()
                        return@launch
                    }
                    val merged = if (extra.prepend) {
                        extra.words + currentWords
                    } else {
                        currentWords + extra.words
                    }
                    val mergedText = merged.joinToString("")
                    val segment = buildSegment(merged)
                    val charOffset =
                        if (extra.prepend) extra.words.joinToString("").length else 0
                    val targetIndex =
                        if (extra.prepend) extra.words.size - 1 else currentWords.size
                    if (current.replaceWords(segment, mergedText, targetIndex, charOffset)) {
                        currentWords = merged
                        // Only now that the chips really exist does the shown range move.
                        // If the relayout had failed, the same rows would otherwise be
                        // marked as consumed and never come back.
                        HammerSession.shownStart = extra.newStart
                        HammerSession.shownEnd = extra.newEnd
                    } else {
                        current.finishAdjacentPull()
                    }
                }
            }

            override fun canPullAdjacent(direction: String): Boolean = loader.hasAdjacent(direction)
        })
    }

    /**
     * Accessibility text is the default source. When that result is wrong, this closes the
     * sheet, brings up the screen-content selector, and reopens the sheet with whatever the
     * box the user drags turns into after OCR.
     */
    private fun startOcrSelection() {
        finish()
        Handler(Looper.getMainLooper()).postDelayed({
            CoroutineScope(Dispatchers.IO).launch {
                EventBusManager.produceInspireEvent(InspireEvent())
            }
        }, 200L)
    }

    /**
     * The original ships no dark variant, so the sheet keeps its light icons on the tinted
     * night 9-patches by repainting them white here.
     */
    private fun applyNightHeaderIcons(root: View) {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        if (!night) return
        // The two bar shadows are white gradients from the light theme (there is no night
        // variant). On the #25282D sheet they read as a pale band wedged between the content
        // and the bar; edit mode only looked right because the editor covers that strip.
        // The bars already sit lighter than the content, so the glow adds nothing here.
        root.findViewById<View>(R.id.titlebar_shadow)?.visibility = View.GONE
        root.findViewById<View>(R.id.bottombar_shadow)?.visibility = View.GONE
        // rgb(87,89,94): the night reference's header/footer button glyph colour.
        // The source icons are baked at ~58% alpha, so SRC_IN would blend them into the bar
        // and render ~#484B51. This matrix pins the RGB and doubles alpha so the glyph is
        // actually #57595E while keeping anti-aliased edges.
        val matrix = ColorMatrix(
            floatArrayOf(
                0f, 0f, 0f, 0f, 87f,
                0f, 0f, 0f, 0f, 89f,
                0f, 0f, 0f, 0f, 94f,
                0f, 0f, 0f, 2f, 0f
            )
        )
        val filter = ColorMatrixColorFilter(matrix)
        intArrayOf(
            R.id.boom_header_edit,
            R.id.boom_header_select_all,
            R.id.boom_header_share,
            R.id.boom_header_copy,
            R.id.boom_header_exit_edit,
            R.id.boom_header_close,
            R.id.boom_header_edit_select_all,
            R.id.boom_header_edit_share,
            R.id.hammer_dismiss,
            R.id.hammer_keyboard,
            R.id.boom_footer_undo,
            R.id.boom_footer_redo,
        ).forEach { id ->
            root.findViewById<ImageView>(id)?.colorFilter = filter
        }
    }

    private fun statusBarHeight(): Int = systemDimension("status_bar_height")

    private fun navigationBarHeight(): Int = systemDimension("navigation_bar_height")

    private fun systemDimension(name: String): Int {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun loadWords() {
        lifecycleScope.launch {
            val words = withContext(Dispatchers.Default) { resolveWords() }
            if (words.isEmpty()) {
                // Nothing to explode: release the ripple before closing, otherwise it keeps
                // spinning over the app until the timeout fires.
                HammerSession.markReady()
                finish()
                return@launch
            }
            android.util.Log.d(
                "HammerActivity",
                "words=${words.size} textLen=${words.joinToString("").length} " +
                    "text=${words.joinToString("").take(80)}"
            )
            // The original has no card fade: the page is there at once and every chip
            // flies out of the press point (BoomChipPage.mDoBoomAnimation).
            showWords(words)
        }
    }

    /**
     * 取词优先级：无障碍节点树 → GestureEVO 共享的屏幕 OCR。
     *
     * 无障碍永远排第一：它不需要截图、不需要额外权限、也没有任何副作用，
     * 绝大多数 App 都能直接给出文字。截图 OCR 只在节点树取不到内容时才走。
     */
    private suspend fun resolveWords(): List<String> {
        // 已计算好的词表是权威结果，即使为空也不重跑（重跑只会再烧一次引擎）
        HammerSession.words?.let { return it }

        // 1) Accessibility was already segmented while the ripple played.
        HammerSession.wordsA11y?.takeIf { it.isNotEmpty() }?.let { return it }

        // 2) No usable node tree: recognise the cropped screenshot with the app OCR engine.
        val result = HammerOcrLoader(this).recognizeSelection() ?: return emptyList()
        HammerSession.wordsOcr = result.words
        HammerSession.wordsSource = "ocr"
        return result.words
    }

    /**
     * Rebuilds the `int[]` layout Smartisan's chip page expects:
     * `[start, end, ..., -1, punctuationStart, punctuationEnd, ...]`, inclusive indices.
     */
    private fun buildSegment(words: List<String>): IntArray {
        val wordBounds = ArrayList<Int>()
        val puncBounds = ArrayList<Int>()
        var cursor = 0
        words.forEach { word ->
            if (word.isNotEmpty()) {
                val target = if (isPunctuation(word)) puncBounds else wordBounds
                target.add(cursor)
                target.add(cursor + word.length - 1)
            }
            cursor += word.length
        }
        return (wordBounds + listOf(-1) + puncBounds).toIntArray()
    }

    private fun isPunctuation(word: String): Boolean =
        word.all { it in "，。！？；：、“”‘’（）《》【】…—·,.!?;:\"'()[]{}<>" }

    companion object {
        fun start(context: Context) {
            TransparentActivityLauncher.start(context, Intent(context, HammerActivity::class.java))
        }

        /** 面板退场的时长。短一点，让「点下去有反应」来得干脆。 */
        private const val REBOOM_HIDE_MS = 120L
        /** How long OCR waits for the hide animation before forcing the sheet invisible. */
        private const val REBOOM_HIDE_WAIT_MS = 800L
        /** Extra frames so the sheet is really gone from the display before the screenshot. */
        private const val REBOOM_CAPTURE_SETTLE_MS = 64L
    }
}
