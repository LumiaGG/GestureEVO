package io.github.lumiagg.gestureevo.sideappindex

internal class AppSelectionHold<T : Any> {
    private var target: T? = null
    private var confirmed = false
    private var blocked = false

    fun select(app: T?): Boolean {
        if (blocked || target === app) return false
        target = app
        confirmed = false
        return true
    }

    fun confirm(app: T?): Boolean {
        if (!matches(app) || confirmed) return false
        confirmed = true
        return true
    }

    fun matches(app: T?): Boolean = app != null && app === target

    fun release(app: T?): Boolean {
        val freeform = matches(app) && confirmed
        select(null)
        return freeform
    }

    fun restart() {
        blocked = false
        select(null)
    }

    fun block() {
        select(null)
        blocked = true
    }
}

internal class SideAppIndexExit<T : Any> {
    private var pending: Pair<T, () -> Unit>? = null

    fun begin(panel: T, onClosed: () -> Unit) {
        pending = panel to onClosed
    }

    fun complete(panel: T): (() -> Unit)? {
        val exit = pending?.takeIf { it.first === panel } ?: return null
        pending = null
        return exit.second
    }

    fun cancel(): T? {
        val panel = pending?.first
        pending = null
        return panel
    }
}
