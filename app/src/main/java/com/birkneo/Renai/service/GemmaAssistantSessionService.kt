package com.birkneo.Renai.service

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.birkneo.Renai.MainActivity
import com.birkneo.Renai.ai.ModelPersistenceService
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.assistant.AssistantOverlaySheet
import com.birkneo.Renai.ui.theme.LocalGemmaChatTheme

class GemmaAssistantSessionService : VoiceInteractionSessionService() {

    companion object {
        private const val TAG = "GemmaAssistantSession"
    }

    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        Log.i(TAG, "GemmaAssistantSessionService.onNewSession() called with args: $args")
        return GemmaAssistantSession(this)
    }
}

/**
 * Floating system-wide Digital Assistant overlay session powered by Jetpack Compose and
 * [com.birkneo.Renai.ai.assistant.AssistantInferenceManager].
 *
 * Unlike traditional assistants that force an activity switch, [GemmaAssistantSession] mounts
 * [AssistantOverlaySheet] directly inside the system `TYPE_VOICE_INTERACTION` window over the
 * current foreground app, extracts `AssistStructure` / screenshot context, and keeps LLM
 * inference running in the background even if the overlay is dismissed.
 */
class GemmaAssistantSession(context: Context) : VoiceInteractionSession(context) {

    companion object {
        private const val TAG = "GemmaAssistantSession"
    }

    private val assistantManager = GemmaContainer.getAssistantInferenceManager(context.applicationContext)
    private var lifecycleOwner: OverlayComposeLifecycleOwner? = null

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "GemmaAssistantSession.onCreate() initialized")
        val owner = OverlayComposeLifecycleOwner().apply {
            performRestore(null)
            handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }
        lifecycleOwner = owner
    }

    override fun onCreateContentView(): View {
        Log.i(TAG, "GemmaAssistantSession.onCreateContentView() constructing overlay ComposeView")
        val owner = lifecycleOwner ?: OverlayComposeLifecycleOwner().apply {
            performRestore(null)
            handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleOwner = this
        }

        // Configure the system voice interaction window to be transparent, edge-to-edge, and resize with IME
        window?.window?.let { win ->
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            win.setGravity(Gravity.BOTTOM)
            @Suppress("DEPRECATION")
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            win.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            runCatching {
                win.decorView.setViewTreeLifecycleOwner(owner)
                win.decorView.setViewTreeViewModelStoreOwner(owner)
                win.decorView.setViewTreeSavedStateRegistryOwner(owner)
            }
        }

        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)

            setContent {
                LocalGemmaChatTheme {
                    AssistantOverlaySheet(
                        manager = assistantManager,
                        onDismissOverlay = {
                            Log.i(TAG, "User dismissed assistant overlay sheet; calling hide()")
                            hide()
                        },
                        onOpenInFullChat = { sessionId ->
                            Log.i(TAG, "Handoff to full chat requested for session: $sessionId")
                            val handoffIntent = Intent(context, MainActivity::class.java).apply {
                                putExtra(ModelPersistenceService.EXTRA_ASSISTANT_HANDOFF_SESSION_ID, sessionId)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                            context.startActivity(handoffIntent)
                            hide()
                        }
                    )
                }
            }
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        Log.i(TAG, "GemmaAssistantSession.onShow() flags=$showFlags, args=$args")
        window?.window?.let { win ->
            lifecycleOwner?.let { owner ->
                runCatching {
                    win.decorView.setViewTreeLifecycleOwner(owner)
                    win.decorView.setViewTreeViewModelStoreOwner(owner)
                    win.decorView.setViewTreeSavedStateRegistryOwner(owner)
                }
            }
        }
        lifecycleOwner?.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleOwner?.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        val forceNew = args?.getBoolean("force_new_session", false) ?: false
        assistantManager.onOverlayShown(forceNewSession = forceNew)
    }

    override fun onHide() {
        Log.i(TAG, "GemmaAssistantSession.onHide() overlay hidden; background inference will continue if active")
        // Intentionally DO NOT cancel background generation here!
        // AssistantInferenceManager continues streaming in appScope while ModelPersistenceService holds a WakeLock.
        assistantManager.onOverlayHidden()
        lifecycleOwner?.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleOwner?.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onHide()
    }

    override fun onDestroy() {
        Log.i(TAG, "GemmaAssistantSession.onDestroy()")
        lifecycleOwner?.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        lifecycleOwner?.clearViewModelStore()
        lifecycleOwner = null
        super.onDestroy()
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        Log.i(TAG, "onHandleAssist captured: structure=${state.assistStructure != null}, content=${state.assistContent != null}")
        assistantManager.onAssistDataCaptured(
            structure = state.assistStructure,
            content = state.assistContent
        )
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        Log.i(TAG, "onHandleScreenshot captured: bitmap=${screenshot != null} (${screenshot?.width}x${screenshot?.height})")
        assistantManager.onScreenshotCaptured(screenshot)
    }
}

/**
 * Self-contained [LifecycleOwner], [ViewModelStoreOwner], and [SavedStateRegistryOwner]
 * enabling Jetpack Compose to run inside Android's [VoiceInteractionSession] overlay window.
 */
private class OverlayComposeLifecycleOwner :
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    fun performRestore(savedState: Bundle?) {
        savedStateRegistryController.performRestore(savedState)
    }

    fun handleLifecycleEvent(event: Lifecycle.Event) {
        lifecycleRegistry.handleLifecycleEvent(event)
    }

    fun clearViewModelStore() {
        store.clear()
    }
}
