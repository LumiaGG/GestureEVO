package io.github.lumiagg.gestureevo.sideappindex

import io.github.lumiagg.gestureevo.db.APPModel
import io.github.lumiagg.gestureevo.db.getAPPDao
import kotlin.math.abs

internal const val APP_INDEX_LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ"
internal const val KEY_SIDE_APP_INDEX_REVERSE_LETTERS = "key_side_app_index_reverse_letters"

internal suspend fun loadSideAppIndexCandidates(appTypeFlag: Int = 0): List<APPModel> =
    getAPPDao().getAll(APPModel.FLAG_LAUNCHER or appTypeFlag)
        .filterNot { it.isRemove || it.pkgName.isBlank() }
        .distinctBy { it.pkgName to it.userId }

internal fun appIndexLetters(reverseLetters: Boolean): String =
    if (reverseLetters) APP_INDEX_LETTERS.reversed() else APP_INDEX_LETTERS

internal class AppIndexEdgePull {
    private var direction = 0
    private var startY = 0f

    fun update(y: Float, edgeDirection: Int, threshold: Float): Boolean {
        if (direction != edgeDirection) {
            direction = edgeDirection
            startY = y
        }
        if (direction == 0) return false
        val distance = (y - startY) * direction
        if (distance < 0) startY = y
        if (distance < threshold) return false
        startY = y
        return true
    }

    fun reset() { direction = 0 }
}

internal fun appIndexLetter(name: String, pinyin: String): Char {
    val trimmed = name.trimStart()
    if (trimmed.isEmpty()) return '#'
    val initial = if (Character.UnicodeScript.of(trimmed.codePointAt(0)) == Character.UnicodeScript.HAN) {
        pinyin.trimStart().firstOrNull() ?: return '#'
    } else {
        trimmed[0]
    }
    return initial.uppercaseChar().takeIf { it in 'A'..'Z' } ?: '#'
}

internal class SideAppIndexDrag(
    val pointerId: Int,
    private val startX: Float,
    private val startY: Float,
    private val left: Boolean,
    private val slop: Int,
) {
    var selectingApps = false
        private set
    private var hasDragged = false

    fun move(x: Float, y: Float, overIndex: Boolean): Boolean {
        val inward = if (left) x - startX else startX - x
        val moved = exceedsTouchSlop(x, y)
        hasDragged = hasDragged || moved
        if (!selectingApps && !moved) return false
        if (overIndex) {
            selectingApps = false
        } else if (inward > slop) {
            selectingApps = true
        }
        return true
    }

    fun confirms(highlightedPosition: Int, releasePosition: Int): Boolean =
        selectingApps && highlightedPosition >= 0 && highlightedPosition == releasePosition

    fun dismissesOnRelease(x: Float, y: Float, outsideCard: Boolean): Boolean =
        outsideCard && (hasDragged || exceedsTouchSlop(x, y))

    private fun exceedsTouchSlop(x: Float, y: Float): Boolean =
        abs(x - startX) > slop || abs(y - startY) > slop
}
