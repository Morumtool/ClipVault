package com.example.share

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R

data class ShareHealthStatus(
    val shareActivityEnabled: Boolean,
    val publishedShortcutCount: Int,
    val maxShortcutCount: Int
)

object ShareShortcutManager {
    const val CATEGORY_SHARE_MEDIA = "com.example.category.SHARE_MEDIA"
    const val SHORTCUT_PLAY_SAVE = "clipvault_play_and_save"

    fun publishShareShortcuts(context: Context) {
        val categories = setOf(CATEGORY_SHARE_MEDIA)

        val shortcut = ShortcutInfoCompat.Builder(context, SHORTCUT_PLAY_SAVE)
            .setShortLabel(context.getString(R.string.share_shortcut_save_short))
            .setLongLabel(context.getString(R.string.share_shortcut_save_long))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                }
            )
            .setCategories(categories)
            .setLongLived(true)
            .setRank(0)
            .build()

        runCatching {
            ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
        }
    }

    fun inspectShareHealth(context: Context): ShareHealthStatus {
        val pm = context.packageManager
        val component = android.content.ComponentName(context, ShareReceiverActivity::class.java)
        val state = pm.getComponentEnabledSetting(component)
        val enabled = state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ||
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val dynamicCount = runCatching {
            ShortcutManagerCompat.getDynamicShortcuts(context).size
        }.getOrDefault(0)
        val maxCount = runCatching {
            ShortcutManagerCompat.getMaxShortcutCountPerActivity(context)
        }.getOrDefault(4)
        return ShareHealthStatus(
            shareActivityEnabled = enabled,
            publishedShortcutCount = dynamicCount,
            maxShortcutCount = maxCount
        )
    }
}
