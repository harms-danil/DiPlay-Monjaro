package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import java.lang.ref.WeakReference

/**
 * The open CarPlay screen, and how to open it.
 *
 * [CarPlayHostActivity] runs in DiPlay's own task, so the running apps list and Recents show one DiPlay. From 0.2.12
 * to 1.1.0 it had a task of its own (taskAffinity `.carplay`); a switch put it back in DiPlay's task, and the driver
 * made that the only way after it ran without trouble on the Monjaro (2026-12-12).
 */
internal object CarPlayScreen {
    @Volatile private var open: WeakReference<CarPlayHostActivity>? = null

    fun target(@Suppress("UNUSED_PARAMETER") context: Context): Class<out CarPlayHostActivity> =
        CarPlayHostActivity::class.java

    fun intent(context: Context): Intent = Intent(context, target(context))

    /** The open CarPlay screen, if it is not closing. */
    fun current(): CarPlayHostActivity? = open?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    fun opened(screen: CarPlayHostActivity) {
        open = WeakReference(screen)
    }

    fun destroyed(screen: CarPlayHostActivity) {
        if (open?.get() === screen) open = null
    }

    /** One diagnostic-report line: where the open screen runs. */
    fun report(): String = buildString {
        val screen = current()
        if (screen == null) {
            append("open=none")
        } else {
            append("open=${screen.javaClass.simpleName} task=${screen.taskId}")
            append(" taskRoot=${runCatching { screen.isTaskRoot }.getOrNull()}")
            append(" multiWindow=${screen.isInMultiWindowMode}")
            append(" display=${screen.window?.decorView?.display?.displayId}")
        }
    }
}
