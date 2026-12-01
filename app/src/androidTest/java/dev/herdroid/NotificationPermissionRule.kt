package dev.herdroid

import android.Manifest
import android.os.Build
import androidx.test.rule.GrantPermissionRule
import org.junit.rules.TestRule

internal fun notificationPermissionRule(): TestRule =
    if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
    else TestRule { base, _ -> base }
