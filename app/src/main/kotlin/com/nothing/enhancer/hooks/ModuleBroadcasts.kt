package com.nothing.enhancer.hooks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter

internal object ModuleBroadcasts {
    const val PREFERENCES_PERMISSION = "com.nothing.enhancer.permission.UPDATE_PREFERENCES"
    const val SYSTEM_UI_PERMISSION = "android.permission.STATUS_BAR"

    fun register(context: Context, receiver: BroadcastReceiver, filter: IntentFilter, permission: String) {
        context.registerReceiver(receiver, filter, permission, null, Context.RECEIVER_EXPORTED)
    }
}
