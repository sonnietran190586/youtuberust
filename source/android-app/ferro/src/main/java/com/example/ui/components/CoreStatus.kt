package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.example.core.CoreStatusSnapshot
import com.example.core.RustNativeBridge
import kotlinx.coroutines.delay

/** Memory and thread numbers, refreshed only while something on screen shows them. */
@Composable
fun rememberCoreStatus(): CoreStatusSnapshot {
    val status by produceState(RustNativeBridge.snapshot()) {
        while (true) {
            delay(3_000L)
            value = RustNativeBridge.snapshot()
        }
    }
    return status
}
