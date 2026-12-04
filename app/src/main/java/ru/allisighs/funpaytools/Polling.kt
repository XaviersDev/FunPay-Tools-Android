package ru.allisighs.funpaytools

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.delay

/** Ждёт, пока экран снова станет видимым: опросы интерфейса не работают в свёрнутом приложении. */
suspend fun awaitForeground(owner: LifecycleOwner) {
    while (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) delay(1000)
}
