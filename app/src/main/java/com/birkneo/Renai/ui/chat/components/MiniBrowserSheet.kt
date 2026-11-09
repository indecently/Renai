package com.birkneo.Renai.ui.chat.components

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.birkneo.Renai.di.GemmaContainer
import com.birkneo.Renai.ui.mascot.DreadmireAnimationState
import com.birkneo.Renai.ui.mascot.DreadmireAvatarBadge
import com.birkneo.Renai.ui.mascot.DreadmireSprite
import com.birkneo.Renai.ui.theme.AppIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniBrowserSheet(
    initialUrl: String,
    onDismiss: () -> Unit,
    onSendPageToChat: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val coroutineScope = rememberCoroutineScope()

    val cleanInitialUrl = remember(initialUrl) {
        var u = initialUrl.trim()
        if (u.contains("](") || u.contains("%5D%28")) {
            val parts = u.split("](", "%5D%28")
            u = parts.lastOrNull { it.startsWith("http://") || it.startsWith("https://") } ?: parts.first()
        }
        u.trimEnd(')', ']', '>', ';', '.', ',')
    }

    var currentUrl by remember { mutableStateOf(cleanInitialUrl) }
    var pageTitle by remember { mutableStateOf(extractHost(cleanInitialUrl)) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }

    var isReaderMode by remember { mutableStateOf(false) }
    var readerContent by remember { mutableStateOf<String?>(null) }
    var isDistillingReader by remember { mutableStateOf(false) }
    var showCopiedBadge by remember { mutableStateOf(false) }

    LaunchedEffect(showCopiedBadge) {
        if (showCopiedBadge) {
            delay(1800)
            showCopiedBadge = false
        }
    }

    fun switchReaderMode(targetMode: Boolean) {
        if (isReaderMode == targetMode) return
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        isReaderMode = targetMode
        if (targetMode && readerContent == null) {
            isDistillingReader = true
            coroutineScope.launch(Dispatchers.IO) {
                val manager = GemmaContainer.getWebBrowsingManager()
                val markdown = manager.fetchPageMarkdown(currentUrl, maxTokens = 1800)
                val fetchedText = markdown.getOrNull()?.let { cleanDistilledMarkdown(it) }
                withContext(Dispatchers.Main) {
                    if (!fetchedText.isNullOrBlank() && fetchedText.length > 80) {
                        readerContent = fetchedText
                        isDistillingReader = false
                    } else {
                        // Fallback: Extract rendered DOM text directly from the live WebView!
                        // This works even on JS-rendered or anti-bot sites (like Reuters/Bloomberg).
                        val wv = webViewInstance
                        if (wv != null) {
                            wv.evaluateJavascript(
                                """(function() {
                                    var root = document.querySelector('article') || document.querySelector('main') || document.body;
                                    if (!root) return '';
                                    var blocks = root.querySelectorAll('h1, h2, h3, p, li');
                                    if (blocks && blocks.length > 3) {
                                        var out = [];
                                        for (var i = 0; i < blocks.length; i++) {
                                            var el = blocks[i];
                                            var txt = (el.innerText || '').trim();
                                            if (txt.length < 18) continue;
                                            var tag = (el.tagName || '').toLowerCase();
                                            if (tag === 'h1' || tag === 'h2' || tag === 'h3') {
                                                out.push('### ' + txt);
                                            } else if (tag === 'li') {
                                                out.push('- ' + txt);
                                            } else {
                                                out.push(txt);
                                            }
                                        }
                                        if (out.length > 0) return out.join('\n');
                                    }
                                    return root.innerText || '';
                                })();""".trimIndent()
                            ) { rawJsResult ->
                                val decoded = decodeJsStringResult(rawJsResult)
                                if (decoded.isNotBlank()) {
                                    readerContent = cleanDistilledMarkdown(decoded).take(6000)
                                }
                                isDistillingReader = false
                            }
                        } else {
                            isDistillingReader = false
                        }
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(enabled = true) {
            if (isReaderMode) {
                isReaderMode = false
            } else if (webViewInstance?.canGoBack() == true) {
                webViewInstance?.goBack()
            } else {
                onDismiss()
            }
        }

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
        ) {
            // Backdrop tap area above the sheet
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.06f)
                    .clickable(onClick = onDismiss)
            )

            // Main Floating Sheet Container
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .align(Alignment.BottomCenter),
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                color = MaterialTheme.colorScheme.background,
                tonalElevation = 2.dp,
                shadowElevation = 16.dp,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                )
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // 1. Main Content Layer (Keep WebView alive underneath Reader Mode so back/scroll state & JS DOM stay intact)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 74.dp)
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    setupWebViewSecurityAndSettings(this)

                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            loadProgress = newProgress
                                        }

                                        override fun onReceivedTitle(view: WebView?, title: String?) {
                                            if (!title.isNullOrBlank()) {
                                                pageTitle = title
                                            }
                                        }
                                    }

                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            url?.let {
                                                currentUrl = it
                                                readerContent = null
                                            }
                                            canGoBack = canGoBack()
                                            canGoForward = canGoForward()
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            url?.let { currentUrl = it }
                                            canGoBack = canGoBack()
                                            canGoForward = canGoForward()
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            canGoBack = canGoBack()
                                            canGoForward = canGoForward()
                                        }
                                    }

                                    webViewInstance = this
                                    loadUrl(cleanInitialUrl)
                                }
                            },
                            update = { wv ->
                                webViewInstance = wv
                                wv.visibility = if (isReaderMode) android.view.View.INVISIBLE else android.view.View.VISIBLE
                            }
                        )

                        if (isReaderMode) {
                            Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background
                            ) {
                                ReaderModeContent(
                                    pageTitle = pageTitle,
                                    currentUrl = currentUrl,
                                    isDistilling = isDistillingReader,
                                    content = readerContent
                                )
                            }
                        }
                    }

                    // 2. Top Floating Islands Header (matches ChatScreen Status + Control Islands)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
                    ) {
                        // Subtle pill handle
                        Box(
                            modifier = Modifier
                                .padding(top = 8.dp, bottom = 2.dp)
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                .align(Alignment.CenterHorizontally)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Left Bubble: Address & Security Island
                            Surface(
                                onClick = {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    copyToClipboard(context, currentUrl)
                                    showCopiedBadge = true
                                },
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                                tonalElevation = 2.dp,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(start = 14.dp, end = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = "HTTPS",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )

                                    Spacer(modifier = Modifier.width(10.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (showCopiedBadge) "Link copied to clipboard" else pageTitle.ifBlank { extractHost(currentUrl) },
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (showCopiedBadge) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = extractHost(currentUrl),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            readerContent = null
                                            if (isReaderMode) {
                                                switchReaderMode(true)
                                            } else {
                                                webViewInstance?.reload()
                                            }
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Refresh,
                                            contentDescription = "Reload",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            // Right Bubble: Close Island
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                                tonalElevation = 2.dp,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                ),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            onDismiss()
                                        },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Close,
                                            contentDescription = "Close",
                                            tint = MaterialTheme.colorScheme.onBackground,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = loadProgress in 1..99 && !isReaderMode,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            LinearProgressIndicator(
                                progress = { loadProgress / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp)
                                    .height(2.dp)
                                    .clip(CircleShape),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.Transparent
                            )
                        }
                    }

                    // 3. Bottom Floating "Big Pill" Control Island (matches ChatInput design)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(36.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                            shadowElevation = 8.dp,
                            tonalElevation = 4.dp,
                            border = BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                // Back & Forward Group
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            webViewInstance?.goBack()
                                        },
                                        enabled = canGoBack && !isReaderMode,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "Back",
                                            tint = if (canGoBack && !isReaderMode) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            webViewInstance?.goForward()
                                        },
                                        enabled = canGoForward && !isReaderMode,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = "Forward",
                                            tint = if (canGoForward && !isReaderMode) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                // Center Nested Mode Switcher Pill (Web vs Reader)
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                                    ),
                                    modifier = Modifier.height(38.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
                                    ) {
                                        val webBg by animateColorAsState(
                                            if (!isReaderMode) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent,
                                            label = "web_bg"
                                        )
                                        val readerBg by animateColorAsState(
                                            if (isReaderMode) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent,
                                            label = "reader_bg"
                                        )

                                        // Web Pill
                                        Surface(
                                            onClick = { switchReaderMode(false) },
                                            shape = RoundedCornerShape(18.dp),
                                            color = webBg,
                                            border = if (!isReaderMode) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else null,
                                            modifier = Modifier.fillMaxHeight()
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Public,
                                                    contentDescription = "Web Mode",
                                                    tint = if (!isReaderMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = "Web",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (!isReaderMode) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (!isReaderMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(4.dp))

                                        // Reader Pill
                                        Surface(
                                            onClick = { switchReaderMode(true) },
                                            shape = RoundedCornerShape(18.dp),
                                            color = readerBg,
                                            border = if (isReaderMode) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else null,
                                            modifier = Modifier.fillMaxHeight()
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Rounded.Article,
                                                    contentDescription = "Reader Mode",
                                                    tint = if (isReaderMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = "Reader",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (isReaderMode) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isReaderMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                                )
                                            }
                                        }
                                    }
                                }

                                // Right Actions: Send to Chat, Copy & Open External
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (onSendPageToChat != null) {
                                        IconButton(
                                            onClick = {
                                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                                val prompt = if (isReaderMode && !readerContent.isNullOrBlank()) {
                                                    "Analyze this page ($currentUrl):\n\n${readerContent!!.take(1200)}"
                                                } else {
                                                    "Summarize and analyze this web page: $currentUrl"
                                                }
                                                onSendPageToChat(prompt)
                                                onDismiss()
                                            },
                                            modifier = Modifier.size(38.dp)
                                        ) {
                                            Icon(
                                                imageVector = AppIcons.Send,
                                                contentDescription = "Send Page to Dreadmire",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            val textToCopy = if (isReaderMode && !readerContent.isNullOrBlank()) {
                                                "$pageTitle\n$currentUrl\n\n$readerContent"
                                            } else {
                                                currentUrl
                                            }
                                            copyToClipboard(context, textToCopy)
                                            showCopiedBadge = true
                                        },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Copy,
                                            contentDescription = "Copy Link",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                            runCatching {
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl))
                                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                context.startActivity(intent)
                                            }
                                        },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = "Open in External Browser",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderModeContent(
    pageTitle: String,
    currentUrl: String,
    isDistilling: Boolean,
    content: String?
) {
    if (isDistilling) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Distilling article view...",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    } else {
        val blocks = remember(content) {
            (content ?: "Unable to distill article content from this page.")
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Article Header Island Card
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "READER VIEW",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }

                        Text(
                            text = extractHost(currentUrl),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = pageTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        lineHeight = 28.sp
                    )
                }
            }

            // Distilled Article Body Island
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    blocks.forEach { line ->
                        when {
                            line.startsWith("### ") || line.startsWith("## ") || line.startsWith("# ") -> {
                                val headingText = line.trimStart('#', ' ')
                                Text(
                                    text = headingText,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            line.startsWith("- ") || line.startsWith("* ") -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = "•",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(end = 8.dp)
                                    )
                                    Text(
                                        text = line.substring(2).trim(),
                                        style = MaterialTheme.typography.bodyLarge,
                                        lineHeight = 24.sp,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodyLarge,
                                    lineHeight = 25.sp,
                                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.92f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun extractHost(url: String): String {
    return runCatching {
        Uri.parse(url).host?.removePrefix("www.") ?: url
    }.getOrDefault(url)
}

private fun decodeJsStringResult(rawJs: String?): String {
    if (rawJs.isNullOrBlank() || rawJs == "null") return ""
    val unwrapped = rawJs.removeSurrounding("\"")
    return unwrapped
        .replace("\\n", "\n")
        .replace("\\r", "")
        .replace("\\t", " ")
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
        .trim()
}

private fun cleanDistilledMarkdown(raw: String): String {
    var text = raw
    // Remove wiki-style reference links like [[1]](https://...)
    text = text.replace(Regex("""\[\[\d+\]\]\([^\)]*\)"""), "")
    // Convert standard markdown links [label](url) -> label while preserving surrounding line breaks
    text = text.replace(Regex("""\[([^\]]+)\]\((https?://[^\s\)]+)\)"""), "$1")
    // Clean up multiple horizontal spaces without collapsing newlines
    text = text.replace(Regex("""[ \t]{2,}"""), " ")
    return text.trim()
}

private fun copyToClipboard(context: Context, text: String) {
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("URL", text))
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun setupWebViewSecurityAndSettings(webView: WebView) {
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false

        // Security Hardening
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        safeBrowsingEnabled = true
    }
}

