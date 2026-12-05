// SPDX-License-Identifier: GPL-3.0-only
package com.mboard.keyboard.compat

import android.app.KeyguardManager
import android.content.Context
import android.os.Build

fun isDeviceLocked(context: Context): Boolean {
    val keyguardManager = runCatching { context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager }
        .getOrNull() ?: return false // necessary so things can work in preview mode
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1)
        keyguardManager.isDeviceLocked
    else
        keyguardManager.isKeyguardLocked
}
