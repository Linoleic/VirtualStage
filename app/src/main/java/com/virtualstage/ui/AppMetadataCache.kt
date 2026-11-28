package com.virtualstage.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class AppEntry(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val hasLauncher: Boolean
)

data class AppDisplayMeta(
    val label: String,
    val icon: ImageBitmap?
)

object AppMetadataCache {
    private const val ICON_PX = 96
    private val metaCache = ConcurrentHashMap<String, AppDisplayMeta>()
    private val iconCache = ConcurrentHashMap<String, ImageBitmap>()

    fun peekMeta(packageName: String): AppDisplayMeta? = metaCache[packageName]

    fun peekIcon(packageName: String): ImageBitmap? = iconCache[packageName]

    suspend fun loadMeta(pm: PackageManager, packageName: String): AppDisplayMeta {
        metaCache[packageName]?.let { return it }
        return withContext(Dispatchers.IO) {
            val resolved = runCatching {
                val info = pm.getApplicationInfo(packageName, 0)
                val label = pm.getApplicationLabel(info).toString().ifBlank { packageName }
                val bmp = drawableToBitmap(pm.getApplicationIcon(info))
                bmp?.let { iconCache[packageName] = it }
                AppDisplayMeta(label = label, icon = bmp)
            }.getOrElse {
                AppDisplayMeta(label = packageName, icon = null)
            }
            metaCache[packageName] = resolved
            resolved
        }
    }

    suspend fun loadIcon(pm: PackageManager, packageName: String): ImageBitmap? {
        iconCache[packageName]?.let { return it }
        return withContext(Dispatchers.IO) {
            val bmp = runCatching {
                drawableToBitmap(pm.getApplicationIcon(packageName))
            }.getOrNull()
            if (bmp != null) {
                iconCache[packageName] = bmp
            }
            bmp
        }
    }

    suspend fun loadHomePackages(pm: PackageManager): Set<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                    .mapNotNull { it.activityInfo?.packageName }
                    .toSet()
            }.getOrDefault(emptySet())
        }

    suspend fun loadInstalledApps(pm: PackageManager, selfPackage: String): List<AppEntry> =
        withContext(Dispatchers.IO) {
            runCatching {
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val launchablePackages = pm.queryIntentActivities(launcherIntent, 0)
                    .mapNotNullTo(mutableSetOf()) { it.activityInfo?.packageName }

                pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .asSequence()
                    .filter { it.packageName != selfPackage }
                    .map { info ->
                        val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                            (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
                            info.packageName != "com.android.settings"
                        val hasLauncher = info.packageName in launchablePackages
                        val label = runCatching { pm.getApplicationLabel(info).toString() }
                            .getOrDefault(info.packageName)
                            .ifBlank { info.packageName }
                        AppEntry(
                            packageName = info.packageName,
                            label = label,
                            isSystem = isSys,
                            hasLauncher = hasLauncher
                        )
                    }
                    .toList()
            }.getOrDefault(emptyList())
        }

    private fun drawableToBitmap(drawable: Drawable): ImageBitmap? {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val src = drawable.bitmap
            return if (src.width > ICON_PX || src.height > ICON_PX) {
                Bitmap.createScaledBitmap(src, ICON_PX, ICON_PX, true).asImageBitmap()
            } else {
                src.asImageBitmap()
            }
        }
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }
}

@Composable
fun rememberAppMeta(packageName: String): AppDisplayMeta {
    val context = LocalContext.current
    var meta by remember(packageName) {
        mutableStateOf(
            AppMetadataCache.peekMeta(packageName)
                ?: AppDisplayMeta(label = packageName, icon = AppMetadataCache.peekIcon(packageName))
        )
    }
    LaunchedEffect(packageName) {
        if (AppMetadataCache.peekMeta(packageName) == null) {
            meta = AppMetadataCache.loadMeta(context.packageManager, packageName)
        }
    }
    return meta
}

@Composable
fun AppIconThumb(
    packageName: String,
    contentDescription: String,
    size: Dp = 40.dp
) {
    val context = LocalContext.current
    var icon by remember(packageName) { mutableStateOf(AppMetadataCache.peekIcon(packageName)) }
    LaunchedEffect(packageName) {
        if (icon == null) {
            icon = AppMetadataCache.loadIcon(context.packageManager, packageName)
        }
    }
    val shape = RoundedCornerShape(10.dp)
    if (icon != null) {
        Image(
            bitmap = icon!!,
            contentDescription = contentDescription,
            modifier = Modifier
                .size(size)
                .clip(shape)
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Android,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.58f)
            )
        }
    }
}
