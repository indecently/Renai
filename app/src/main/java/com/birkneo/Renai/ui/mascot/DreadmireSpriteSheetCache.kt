package com.birkneo.Renai.ui.mascot

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Thread-safe singleton cache for the Dreadmire extended sprite sheet (`spritesheet-extended.png`,
 * 1536x2288 RGBA, 8x11 cells of 192x208 px) and its assembly manifest.
 *
 * Decoding once with `inScaled = false` guarantees exact pixel-grid cell coordinates across all
 * screen densities and allows multiple simultaneous mascot instances across the UI to share a
 * single GPU-uploaded [ImageBitmap] with zero duplicate allocations.
 */
object DreadmireSpriteSheetCache {
    private const val SPRITE_SHEET_ASSET_PATH = "dreadmire/spritesheet-extended.png"

    private val loadMutex = Mutex()

    @Volatile
    private var cachedBitmap: ImageBitmap? = null

    @Volatile
    private var cachedManifest: DreadmireAssemblyManifest = DreadmireManifest.DEFAULT_MANIFEST

    /**
     * Returns the cached [ImageBitmap] if already loaded on the current process, or null.
     */
    fun peekBitmap(): ImageBitmap? = cachedBitmap

    /**
     * Returns the cached [DreadmireAssemblyManifest] (defaults to [DreadmireManifest.DEFAULT_MANIFEST]).
     */
    fun peekManifest(): DreadmireAssemblyManifest = cachedManifest

    /**
     * Suspends and loads the sprite sheet and assembly manifest on [Dispatchers.IO] if not yet cached.
     */
    suspend fun getOrLoad(context: Context): Pair<ImageBitmap?, DreadmireAssemblyManifest> {
        cachedBitmap?.let { return it to cachedManifest }
        return loadMutex.withLock {
            cachedBitmap?.let { return@withLock it to cachedManifest }
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext ?: context
                val manifest = DreadmireManifest.loadAssemblyManifestFromAssets(appContext)
                cachedManifest = manifest

                val bitmap = runCatching {
                    appContext.assets.open(SPRITE_SHEET_ASSET_PATH).use { stream ->
                        val options = BitmapFactory.Options().apply {
                            inScaled = false
                            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                        }
                        BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                    }
                }.getOrNull()

                cachedBitmap = bitmap
                bitmap to manifest
            }
        }
    }

    /**
     * Synchronous fallback loader used if the first frame needs immediate rendering or in previews.
     */
    fun getOrLoadBlocking(context: Context): Pair<ImageBitmap?, DreadmireAssemblyManifest> {
        cachedBitmap?.let { return it to cachedManifest }
        synchronized(this) {
            cachedBitmap?.let { return it to cachedManifest }
            val appContext = context.applicationContext ?: context
            val manifest = DreadmireManifest.loadAssemblyManifestFromAssets(appContext)
            cachedManifest = manifest
            val bitmap = runCatching {
                appContext.assets.open(SPRITE_SHEET_ASSET_PATH).use { stream ->
                    val options = BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                    }
                    BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
                }
            }.getOrNull()
            cachedBitmap = bitmap
            return bitmap to manifest
        }
    }

    /**
     * Releases the cached bitmap under extreme system memory pressure (`TRIM_MEMORY_COMPLETE`).
     * Next active composable will lazily reload it on demand.
     */
    fun trimMemory() {
        cachedBitmap = null
    }
}

/**
 * Remembers the shared Dreadmire [ImageBitmap] and [DreadmireAssemblyManifest] across compositions.
 */
@Composable
fun rememberDreadmireAssets(): State<Pair<ImageBitmap?, DreadmireAssemblyManifest>> {
    val context = LocalContext.current
    val initial = remember {
        DreadmireSpriteSheetCache.peekBitmap() to DreadmireSpriteSheetCache.peekManifest()
    }
    val state = remember { mutableStateOf(initial) }

    LaunchedEffect(context) {
        if (state.value.first == null) {
            state.value = DreadmireSpriteSheetCache.getOrLoad(context)
        }
    }
    return state
}
