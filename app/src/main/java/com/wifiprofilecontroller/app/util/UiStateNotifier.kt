package com.wifiprofilecontroller.app.util

import java.util.concurrent.CopyOnWriteArraySet

object UiStateNotifier {
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyUpdated() {
        for (listener in listeners) {
            listener.invoke()
        }
    }
}
