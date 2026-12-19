package com.fuan.notes.ui.note

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.fuan.notes.core.markdown.MarkdownScanner
import com.fuan.notes.core.settings.EditorTypography
import com.fuan.notes.core.settings.NoteDisplayState
import com.fuan.notes.core.stereo.PhotoPlaylistExtractor
import com.fuan.notes.core.vault.VaultPaths
import com.fuan.notes.data.ApplyChangesResult
import com.fuan.notes.data.NoteDocumentChange
import com.fuan.notes.data.VaultRepository
import com.fuan.notes.data.ai.AiServices
import com.fuan.notes.data.stereo.StereoDisplayCache
import com.fuan.notes.ui.page.PageDialog
import com.fuan.notes.ui.page.PageState
import com.pico.spatial.ui.design.LocalDisableAlpha
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.SpatialPopup
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import com.pico.spatial.ui.design.windows.rememberSpatialPopupPositionProvider
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.vibrant.Vibrant
import com.pico.spatial.ui.foundation.vibrant.vibrantEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "FuanWebEditor"
private const val ASSET_HOST = "appassets.androidplatform.net"
private const val ENTRY_URL = "https://$ASSET_HOST/assets/editor/fuan-note.html"
private const val KEYBOARD_DELAY_MS = 80L

private val ALLOWED_EDITOR_ASSETS = mapOf(
    "fuan-note.html" to "text/html",
    "fuan-editor.js" to "application/javascript",
    "fuan-note.css" to "text/css",
)

private class FrozenSizeHolder {
    var width: Int = 0
    var height: Int = 0
}

private data class WebContextMenuState(
    val kind: String,
    val target: String?,
    val text: String?,
    val xDp: Float,
    val yDp: Float,
)

/**
 * 约束 [NoteWebViewHost] 的 Compose 副作用销毁与 `AndroidView(onRelease)` 释放时序，
 * 保证 `WebView` 与其宿主 `ViewFactoryHolder` 保持 1:1 生命周期，绝不从存活的宿主中强摘销毁。
 */
internal class WebViewHostLifecycle<T : Any> {
    var activeView: T? = null
        private set
    var disposed: Boolean = false
        private set
    private var bridgeDetached: Boolean = false

    fun attach(view: T) {
        activeView = view
    }

    fun isActive(view: T): Boolean = !disposed && activeView === view

    fun detachBridge(onDetachBridge: () -> Unit) {
        disposed = true
        if (!bridgeDetached) {
            bridgeDetached = true
            onDetachBridge()
        }
    }

    fun releaseView(
        target: T,
        onDetachBridge: () -> Unit,
        onDestroyView: (T) -> Unit,
    ) {
        detachBridge(onDetachBridge)
        if (activeView === target) {
            activeView = null
            onDestroyView(target)
        }
    }

    fun dispose(
        isAttached: (T) -> Boolean,
        onDetachBridge: () -> Unit,
        postFallbackDestroy: (() -> Unit) -> Unit,
        onDestroyView: (T) -> Unit,
    ) {
        detachBridge(onDetachBridge)
        val current = activeView ?: return
        if (!isAttached(current)) {
            activeView = null
            onDestroyView(current)
        } else {
            // DisposableEffect 可能早于 AndroidView.onRelease 触发；等待节点退出组合时由 onRelease 销毁。
            postFallbackDestroy {
                if (activeView === current) {
                    activeView = null
                    onDestroyView(current)
                }
            }
        }
    }
}

@Composable
fun NoteWebViewHost(
    repo: VaultRepository,
    page: PageState?,
    ctrl: EditorController?,
    display: NoteDisplayState,
    compact: Boolean,
    onChangeFontSize: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hiddenForResize: Boolean = false,
    interactionLocked: Boolean = false,
    onEscape: (() -> Unit)? = null,
    onUserInteract: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val playTaskDone = rememberTaskDoneSound()
    val reduceMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    val docText = ctrl?.doc?.text
    val docPath = ctrl?.doc?.path
    val missingTargets = remember(repo, docText, docPath, repo.index) {
        if (docText != null) {
            NoteWebBridge.computeMissingTargets(docText, docPath, repo.index)
        } else {
            emptyList()
        }
    }
    val stereoTargets by produceState(initialValue = emptyList<String>(), repo, docText, docPath, repo.index) {
        value = if (docText != null) {
            withContext(Dispatchers.IO) {
                NoteWebBridge.computeStereoTargets(docText, docPath, repo.index) { resolvedPath ->
                    StereoDisplayCache.isStereoCached(repo.files.file(resolvedPath))
                }
            }
        } else {
            emptyList()
        }
    }
    val config = WebEditorConfig(
        editing = page?.editing == true,
        source = display.sourceMode,
        theme = display.toWebTheme(),
        size = display.bodyFontSize,
        pageWidth = display.toWebPageWidth(),
        compact = compact,
        missing = missingTargets,
        stereoTargets = stereoTargets,
        readOnly = interactionLocked,
        reduceMotion = reduceMotion,
    )
    // WebView 恒定保持透明底，纸张/暗色/毛玻璃底面统一由外层 PageCard / Compare 容器承接，
    // 避免切换外观时反复在透明与不透明合成模式间翻转引起闪烁或撕裂。
    val bgColor = android.graphics.Color.TRANSPARENT
    val ai = ctrl?.ai
    val aiDraft = ai?.draft
    val aiPatch = ai?.patch
    val aiTagDiff = ai?.pendingTagDiff
    val aiActiveIndex = ai?.activeChangeIndex ?: 0
    val aiShowOriginal = ai?.showDiffOriginal ?: false
    val aiReview = remember(aiDraft, aiPatch, aiTagDiff, aiActiveIndex, aiShowOriginal) {
        NoteWebBridge.buildWebAiReview(
            draft = aiDraft,
            patch = aiPatch,
            pendingTagDiff = aiTagDiff,
            activeIndex = aiActiveIndex,
            showOriginal = aiShowOriginal,
        )
    }

    val currentFontCallback = rememberUpdatedState(onChangeFontSize)
    val currentPlayTaskDone = rememberUpdatedState(playTaskDone)
    val currentOnEscape = rememberUpdatedState(onEscape)
    val currentOnUserInteract = rememberUpdatedState(onUserInteract)
    val renderedClientId = remember(repo) { mutableStateOf<String?>(null) }
    var contextMenuState by remember { mutableStateOf<WebContextMenuState?>(null) }
    LaunchedEffect(ctrl?.clientId, interactionLocked, hiddenForResize) {
        if (interactionLocked || hiddenForResize || ctrl == null) {
            contextMenuState = null
        }
    }

    val host = remember(repo) {
        NoteWebViewBridgeController(
            context = context.applicationContext,
            repo = repo,
            initialConfig = config,
            initialAiReview = aiReview,
            initialInteractionLocked = interactionLocked,
            onChangeFontSize = { delta -> currentFontCallback.value(delta) },
            onTaskDone = { currentPlayTaskDone.value() },
            onEscape = {
                if (contextMenuState != null) {
                    contextMenuState = null
                } else {
                    currentOnEscape.value?.invoke()
                }
            },
            onContextMenu = { menu -> contextMenuState = menu },
            onUserInteract = { currentOnUserInteract.value?.invoke() },
            onRenderedClientIdChange = { id -> renderedClientId.value = id },
        )
    }

    DisposableEffect(host) {
        onDispose { host.dispose() }
    }

    LaunchedEffect(host, page, ctrl, config, aiReview, interactionLocked) {
        host.syncSession(
            nextPage = page,
            nextCtrl = ctrl,
            nextConfig = config,
            nextAiReview = aiReview,
            interactionLocked = interactionLocked,
        )
    }

    val pendingHeading = ctrl?.pendingHeading
    val jumpTo = ctrl?.jumpTo
    LaunchedEffect(host, ctrl, pendingHeading, jumpTo) {
        if (ctrl != null) host.consumeNavigationRequests()
    }

    val pinnedRange = ctrl?.ai?.pinnedSelection?.resolveNoteRange(ctrl.doc.text)
    LaunchedEffect(host, ctrl, pinnedRange) {
        if (ctrl != null) host.syncPinnedSelection(pinnedRange?.start, pinnedRange?.end)
    }

    val restoreFocusNonce = ctrl?.ai?.restoreEditorFocusNonce ?: 0
    LaunchedEffect(host, ctrl, restoreFocusNonce) {
        if (ctrl != null && page != null && restoreFocusNonce > 0) {
            val sel = ctrl.value.selection
            if (page.editing && !interactionLocked) {
                host.setSelection(sel.start, sel.end)
                host.requestFocusAndKeyboard()
            } else if (!sel.collapsed) {
                host.setSelection(sel.start, sel.end)
            }
        }
    }

    // 拖拽缩放期间保持 WebView 挂载并冻结子视图测量约束，恢复时晚 1 帧再显现，避免未排版闪烁
    var visuallyHidden by remember(host) { mutableStateOf(hiddenForResize) }
    LaunchedEffect(host, hiddenForResize) {
        if (hiddenForResize) {
            visuallyHidden = true
        } else if (visuallyHidden) {
            withFrameNanos { }
            visuallyHidden = false
        }
    }

    val hasActiveNote = page != null && ctrl != null
    val canFocus = hasActiveNote && !interactionLocked
    val waitingForRender = hasActiveNote && renderedClientId.value != ctrl?.clientId
    val hideWebView = !hasActiveNote || visuallyHidden || waitingForRender

    val lastSize = remember(host) { FrozenSizeHolder() }
    val chromePalette = WindowChromePalette.of(display.theme)
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .vibrantEffect(Vibrant.None)
            .then(if (hideWebView) Modifier.graphicsLayer { alpha = 0f } else Modifier)
            .layout { measurable, constraints ->
                val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
                val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
                if (!hiddenForResize && maxW > 0 && maxH > 0) {
                    lastSize.width = maxW
                    lastSize.height = maxH
                }
                val useFrozen = hiddenForResize && lastSize.width > 0 && lastSize.height > 0
                val childConstraints = if (useFrozen) {
                    Constraints.fixed(lastSize.width, lastSize.height)
                } else {
                    constraints
                }
                val placeable = measurable.measure(childConstraints)
                val layoutW = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
                val layoutH = if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height
                layout(layoutW, layoutH) {
                    placeable.place(0, 0)
                }
            },
    ) {
        key(host) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    host.getOrCreateWebView(ctx, bgColor, hidden = hideWebView).apply {
                        visibility = if (hasActiveNote) View.VISIBLE else View.INVISIBLE
                        alpha = if (hideWebView) 0f else 1f
                        if (!canFocus && hasFocus()) clearFocus()
                        isFocusable = canFocus
                        isFocusableInTouchMode = canFocus
                    }
                },
                update = { wv ->
                    if (!host.isActiveWebView(wv)) return@AndroidView
                    wv.visibility = if (hasActiveNote) View.VISIBLE else View.INVISIBLE
                    wv.alpha = if (hideWebView) 0f else 1f
                    if (!canFocus && wv.hasFocus()) wv.clearFocus()
                    wv.isFocusable = canFocus
                    wv.isFocusableInTouchMode = canFocus
                },
                onRelease = { wv ->
                    host.releaseWebView(wv)
                },
            )
        }
        val activeMenu = contextMenuState
        if (activeMenu != null && page != null && ctrl != null && !hideWebView) {
            val anchorX = activeMenu.xDp.dp.coerceIn(8.dp, (maxWidth - 180.dp).coerceAtLeast(8.dp))
            val anchorY = activeMenu.yDp.dp.coerceIn(8.dp, (maxHeight - 160.dp).coerceAtLeast(8.dp))
            val popupRadius = 16.dp
            val popupShape = RoundedCornerShape(popupRadius)
            Box(Modifier.offset(x = anchorX, y = anchorY).size(1.dp)) {
                SpatialPopup(
                    onDismissRequest = { contextMenuState = null },
                    popupPositionProvider = rememberSpatialPopupPositionProvider(
                        HorizontalPlacement.alignStart(),
                        VerticalPlacement.below(4.dp),
                    ),
                    cornerRadius = popupRadius,
                    defaultMinWidth = Dp.Unspecified,
                    defaultMinHeight = Dp.Unspecified,
                ) {
                    val popupBg = chromePalette.popupSurface ?: Color.Transparent
                    val popupBorder = if (chromePalette.popupSurface != null) chromePalette.popupBorder else Color.Transparent
                    val surface = Modifier
                        .clip(popupShape)
                        .background(popupBg, popupShape)
                        .border(1.dp, popupBorder, popupShape)
                        .then(if (chromePalette.popupSurface != null) Modifier.vibrantEffect(Vibrant.None) else Modifier)
                    CompositionLocalProvider(LocalDisableAlpha provides 0.3f) {
                        Column(
                            surface
                                .widthIn(min = 152.dp, max = 220.dp)
                                .padding(vertical = 6.dp),
                        ) {
                            fun copyText(copied: String, msg: String) {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("浮案", copied))
                                page.notify(msg, null, null)
                            }
                            if (activeMenu.kind == "wikilink" && !activeMenu.target.isNullOrBlank()) {
                                val target = activeMenu.target
                                WebContextMenuRow("打开", chromePalette) {
                                    contextMenuState = null
                                    host.openLinkFromMenu(page, target, newWindow = false)
                                }
                                WebContextMenuRow("在新窗口打开", chromePalette) {
                                    contextMenuState = null
                                    host.openLinkFromMenu(page, target, newWindow = true)
                                }
                                WebContextMenuRow("复制双链", chromePalette) {
                                    contextMenuState = null
                                    copyText("[[$target]]", "已复制 [[$target]]")
                                }
                            } else if (activeMenu.kind == "selection" && !activeMenu.text.isNullOrBlank()) {
                                val selText = activeMenu.text
                                if (AiServices.isUiVisible) {
                                    WebContextMenuRow("问 AI", chromePalette) {
                                        contextMenuState = null
                                        ctrl.ai?.openCommandBar()
                                    }
                                }
                                WebContextMenuRow("复制", chromePalette) {
                                    contextMenuState = null
                                    copyText(selText, "已复制选中文本")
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
private fun WebContextMenuRow(
    label: String,
    palette: WindowChromePalette,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .spatialHoverEffect()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, style = PicoTheme.typography.bodyMedium, color = palette.primary, maxLines = 1)
    }
}

private class NoteWebViewBridgeController(
    private val context: Context,
    private val repo: VaultRepository,
    initialConfig: WebEditorConfig,
    initialAiReview: WebAiReview?,
    initialInteractionLocked: Boolean,
    private val onChangeFontSize: (Int) -> Unit,
    private val onTaskDone: () -> Unit,
    private val onEscape: (() -> Unit)?,
    private val onContextMenu: (WebContextMenuState?) -> Unit,
    private val onUserInteract: () -> Unit,
    private val onRenderedClientIdChange: (String?) -> Unit,
) : WebEditorHost {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lifecycle = WebViewHostLifecycle<WebView>()
    private val webView: WebView? get() = lifecycle.activeView
    private val disposed: Boolean get() = lifecycle.disposed
    private var pageReady = false

    private var boundPage: PageState? = null
    private var boundCtrl: EditorController? = null
    private var bindGeneration: Long = 0L

    @Volatile
    private var activeNotePath: String? = null

    private var latestConfig: WebEditorConfig = initialConfig
    private var latestAiReview: WebAiReview? = initialAiReview
    private var latestInteractionLocked: Boolean = initialInteractionLocked
    private var pendingShowKeyboardRunnable: Runnable? = null
    private var pendingConfigRunnable: Runnable? = null
    private var pendingVisualRepaint = false
    private val pendingRepaintRunnables = mutableListOf<Runnable>()
    private var pendingFocusOnWindowFocus = false

    private val imageProvider = NoteImageProvider(
        indexProvider = { repo.index },
        files = repo.files,
        currentPathProvider = { activeNotePath },
    )

    private val docListener: (NoteDocumentChange) -> Unit = { event ->
        val ctrl = boundCtrl
        if (ctrl != null && event.originClientId != ctrl.clientId && pageReady && !disposed) {
            val script = if (event.fullText != null) {
                NoteWebBridge.buildApplyRemoteScript(revision = event.revision, fullText = event.fullText)
            } else {
                NoteWebBridge.buildApplyRemoteScript(revision = event.revision, changes = event.changes)
            }
            eval(script)
        }
    }

    fun isActiveWebView(target: WebView): Boolean = lifecycle.isActive(target)

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    fun getOrCreateWebView(viewContext: Context, initialBgColor: Int, hidden: Boolean = false): WebView {
        webView?.let { return it }

        val debuggable = (viewContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(debuggable)

        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain(ASSET_HOST)
            .addPathHandler("/assets/editor/", EditorAssetsPathHandler(viewContext))
            .build()

        val focusable = !latestInteractionLocked
        val wv = object : WebView(viewContext) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                val targetView = this
                if (
                    hasWindowFocus &&
                    !disposed &&
                    webView === targetView &&
                    pendingFocusOnWindowFocus &&
                    latestConfig.editing &&
                    !latestInteractionLocked
                ) {
                    pendingFocusOnWindowFocus = false
                    mainHandler.post {
                        if (!disposed && webView === targetView && latestConfig.editing && !latestInteractionLocked) {
                            requestFocusAndKeyboard()
                        }
                    }
                }
            }
        }.apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(initialBgColor)
            alpha = if (hidden) 0f else 1f
            visibility = if (boundCtrl != null) View.VISIBLE else View.INVISIBLE
            isFocusable = focusable
            isFocusableInTouchMode = focusable
            overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                builtInZoomControls = false
                displayZoomControls = false
                useWideViewPort = true
            }

            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    onUserInteract()
                }
                false
            }
            setOnGenericMotionListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
                    onUserInteract()
                }
                false
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse {
                    val url = request?.url ?: return NoteImageProvider.notFoundResponse()
                    return when {
                        url.scheme == NoteImageProvider.SCHEME -> imageProvider.intercept(url)
                        url.scheme == "https" && url.host == ASSET_HOST ->
                            assetLoader.shouldInterceptRequest(url) ?: NoteImageProvider.notFoundResponse()
                        else -> NoteImageProvider.notFoundResponse()
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val url = request?.url ?: return true
                    val allowed = url.scheme == "https" &&
                        url.host == ASSET_HOST &&
                        (url.encodedPath ?: "").startsWith("/assets/editor/")
                    return !allowed
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        Log.e(
                            TAG,
                            "[JS] ${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})",
                        )
                    }
                    return super.onConsoleMessage(consoleMessage)
                }
            }

            addJavascriptInterface(BridgeInterface(), "FuanAndroidBridge")
            loadUrl(ENTRY_URL)
        }

        lifecycle.attach(wv)
        return wv
    }

    fun syncSession(
        nextPage: PageState?,
        nextCtrl: EditorController?,
        nextConfig: WebEditorConfig,
        nextAiReview: WebAiReview?,
        interactionLocked: Boolean,
    ) {
        if (disposed) return

        if (nextCtrl == null || nextPage == null) {
            onRenderedClientIdChange(null)
            detachCurrent(blurIfEditing = true)
            boundPage = null
            boundCtrl = null
            activeNotePath = null
            latestConfig = nextConfig
            latestAiReview = nextAiReview
            latestInteractionLocked = interactionLocked
            webView?.visibility = View.INVISIBLE
            applyFocusable(false)
            return
        }

        if (nextCtrl !== boundCtrl || nextPage !== boundPage) {
            onRenderedClientIdChange(null)
            detachCurrent(blurIfEditing = true)
            bindGeneration += 1
            boundPage = nextPage
            boundCtrl = nextCtrl
            activeNotePath = nextCtrl.doc.path
            nextCtrl.syncFromDocument()
            nextCtrl.webHost = this
            if (docListener !in nextCtrl.doc.changeListeners) {
                nextCtrl.doc.changeListeners.add(docListener)
            }
            latestConfig = nextConfig
            latestAiReview = nextAiReview
            latestInteractionLocked = interactionLocked
            webView?.let { wv ->
                wv.visibility = View.VISIBLE
            }
            applyFocusable(!interactionLocked)
            if (pageReady) {
                startBoundSession()
            }
            return
        }

        webView?.let { wv ->
            if (wv.visibility != View.VISIBLE) {
                wv.visibility = View.VISIBLE
            }
        }
        if (latestInteractionLocked != interactionLocked) {
            latestInteractionLocked = interactionLocked
            if (interactionLocked) {
                pendingFocusOnWindowFocus = false
            }
            applyFocusable(!interactionLocked)
        }
        updateConfig(nextConfig)
        updateAiReview(nextAiReview)
    }

    private fun detachCurrent(blurIfEditing: Boolean) {
        val oldCtrl = boundCtrl ?: return
        val oldPage = boundPage
        captureViewStateFor(oldCtrl, bindGeneration)
        pendingFocusOnWindowFocus = false
        cancelPendingKeyboard()
        cancelPendingConfig()
        cancelPendingRepaint()
        if (blurIfEditing && latestConfig.editing) {
            blurAndHideKeyboard()
            oldPage?.repo?.flushAll()
        }
        oldCtrl.doc.changeListeners.remove(docListener)
        if (oldCtrl.webHost === this) {
            oldCtrl.webHost = null
        }
    }

    private fun applyFocusable(focusable: Boolean) {
        val wv = webView ?: return
        if (!focusable && wv.hasFocus()) {
            wv.clearFocus()
        }
        wv.isFocusable = focusable
        wv.isFocusableInTouchMode = focusable
    }

    private fun startBoundSession() {
        val ctrl = boundCtrl ?: return
        val page = boundPage ?: return
        if (!pageReady || disposed) return

        val doc = ctrl.doc
        val sel = ctrl.value.selection
        val shouldFocus = latestConfig.editing && !latestInteractionLocked
        val tapOffset = ctrl.pendingEditAtOffset
        ctrl.pendingEditAtOffset = null
        val initialAnchor = if (shouldFocus && tapOffset != null) {
            tapOffset.coerceIn(0, doc.text.length)
        } else {
            sel.start.coerceIn(0, doc.text.length)
        }
        val initialHead = if (shouldFocus && tapOffset != null) {
            initialAnchor
        } else {
            sel.end.coerceIn(0, doc.text.length)
        }
        val payload = WebStartPayload(
            clientId = ctrl.clientId,
            text = doc.text,
            revision = doc.revision,
            selection = WebSelection(
                anchor = initialAnchor,
                head = initialHead,
            ),
            scrollTop = ctrl.savedScrollTop,
            config = latestConfig,
            aiReview = latestAiReview,
        )
        val script = NoteWebBridge.buildStartScript(payload)
        cancelPendingConfig()
        cancelPendingRepaint()
        val wv = webView
        if (wv != null) {
            if (shouldFocus) {
                wv.visibility = View.VISIBLE
                wv.isFocusable = true
                wv.isFocusableInTouchMode = true
                wv.requestFocus()
                wv.requestFocusFromTouch()
            }
            wv.evaluateJavascript(script) {
                wv.postOnAnimation {
                    if (!disposed && boundCtrl === ctrl) {
                        onRenderedClientIdChange(ctrl.clientId)
                        if (latestConfig.editing && !latestInteractionLocked) {
                            requestFocusAndKeyboard()
                        }
                    }
                }
            }
        } else {
            eval(script)
        }
        val pinned = ctrl.ai?.pinnedSelection?.resolveNoteRange(doc.text)
        if (pinned != null) {
            setPinnedSelection(pinned.start, pinned.end)
        }
        consumeNavigationRequests()
        // boundPage 仅作绑定态守卫使用
        page.let { }
    }

    private fun updateConfig(nextConfig: WebEditorConfig) {
        val ctrl = boundCtrl ?: return
        val page = boundPage ?: return
        val previous = latestConfig
        latestConfig = nextConfig

        if (!pageReady || disposed) return
        val editingChanged = nextConfig.editing != previous.editing
        val visualChanged =
            nextConfig.theme != previous.theme ||
                nextConfig.pageWidth != previous.pageWidth ||
                nextConfig.size != previous.size ||
                nextConfig.source != previous.source ||
                nextConfig.compact != previous.compact
        if (nextConfig != previous) {
            if (editingChanged) {
                cancelPendingConfig()
                eval(NoteWebBridge.buildConfigureScript(latestConfig))
                if (visualChanged) {
                    scheduleNativeRepaintSettle()
                }
            } else {
                scheduleCoalescedConfigure(visualChanged)
            }
        }
        if (editingChanged) {
            if (nextConfig.editing && !latestInteractionLocked) {
                val tapOffset = ctrl.pendingEditAtOffset
                ctrl.pendingEditAtOffset = null
                if (tapOffset != null) {
                    setSelection(tapOffset, tapOffset)
                }
                requestFocusAndKeyboard()
            } else {
                ctrl.pendingEditAtOffset = null
                blurAndHideKeyboard()
                page.repo.flushAll()
            }
        }
    }

    private fun scheduleCoalescedConfigure(visualChanged: Boolean) {
        if (visualChanged) {
            pendingVisualRepaint = true
        }
        if (pendingConfigRunnable != null) return
        val wv = webView
        val task = Runnable {
            pendingConfigRunnable = null
            if (disposed || !pageReady || boundCtrl == null) {
                pendingVisualRepaint = false
                return@Runnable
            }
            val shouldRepaint = pendingVisualRepaint
            pendingVisualRepaint = false
            val target = webView
            val script = NoteWebBridge.buildConfigureScript(latestConfig)
            if (target != null) {
                target.evaluateJavascript(script) {
                    if (!disposed && webView === target && shouldRepaint) {
                        target.postInvalidateOnAnimation()
                    }
                }
                if (shouldRepaint) {
                    scheduleNativeRepaintSettle()
                }
            } else {
                eval(script)
            }
        }
        pendingConfigRunnable = task
        if (wv != null) {
            wv.postOnAnimation(task)
        } else {
            mainHandler.post(task)
        }
    }

    private fun scheduleNativeRepaintSettle() {
        cancelPendingRepaint()
        val target = webView ?: return
        target.postInvalidateOnAnimation()
        for (delayMs in longArrayOf(110L, 240L)) {
            val settleTask = object : Runnable {
                override fun run() {
                    pendingRepaintRunnables.remove(this)
                    if (disposed || !pageReady || webView !== target) return
                    target.invalidate()
                    target.postInvalidateOnAnimation()
                }
            }
            pendingRepaintRunnables.add(settleTask)
            mainHandler.postDelayed(settleTask, delayMs)
        }
    }

    fun consumeNavigationRequests() {
        val ctrl = boundCtrl ?: return
        val page = boundPage ?: return
        if (!pageReady || disposed) return

        val heading = ctrl.pendingHeading
        if (heading != null) {
            ctrl.pendingHeading = null
            val target = MarkdownScanner.scan(ctrl.doc.text).headings
                .firstOrNull { it.text.equals(heading, ignoreCase = true) }
            if (target == null) {
                page.notify("没有找到标题「$heading」", null, null)
            } else {
                scrollToOffset(target.offset)
            }
        }

        val offset = ctrl.jumpTo
        if (offset != null) {
            ctrl.jumpTo = null
            val ai = ctrl.ai
            val mappedOffset = ai?.patch?.mapOffset(offset) ?: offset
            when {
                ai?.citationHighlightOffset == offset -> highlightCitation(mappedOffset, 2400L)
                ai?.draft != null -> scrollToAiTarget(mappedOffset)
                else -> scrollToOffset(offset)
            }
        }
    }

    private fun updateAiReview(nextReview: WebAiReview?) {
        val ctrl = boundCtrl ?: return
        val previous = latestAiReview
        latestAiReview = nextReview
        if (nextReview == null) {
            ctrl.activeChangeBounds = null
        }
        if (!pageReady || disposed) return
        if (nextReview != previous) {
            setAiReview(nextReview)
        }
    }

    fun syncPinnedSelection(start: Int?, end: Int?) {
        if (boundCtrl == null || !pageReady || disposed) return
        setPinnedSelection(start, end)
    }

    override fun undo() {
        eval(NoteWebBridge.buildCommandScript("undo"))
    }

    override fun redo() {
        eval(NoteWebBridge.buildCommandScript("redo"))
    }

    override fun insert(text: String) {
        eval(NoteWebBridge.buildCommandScript("insert", text))
    }

    override fun toggleTaskPrefix() {
        eval(NoteWebBridge.buildCommandScript("toggleTask"))
    }

    override fun scrollToOffset(offset: Int) {
        eval(NoteWebBridge.buildCommandScript("scrollOffset", offset))
    }

    override fun scrollToAiTarget(offset: Int) {
        eval(NoteWebBridge.buildCommandScript("scrollAiTarget", offset))
    }

    override fun highlightCitation(offset: Int, durationMs: Long) {
        eval(NoteWebBridge.buildHighlightCitationScript(offset, durationMs))
    }

    override fun setSelection(anchor: Int, head: Int) {
        eval(
            NoteWebBridge.buildCommandScript(
                "setSelection",
                linkedMapOf("anchor" to anchor, "head" to head),
            ),
        )
    }

    override fun setPinnedSelection(start: Int?, end: Int?) {
        eval(NoteWebBridge.buildSetPinnedSelectionScript(start, end))
    }

    override fun setAiReview(review: WebAiReview?) {
        eval(NoteWebBridge.buildSetAiReviewScript(review))
    }

    override fun requestFocusAndKeyboard() {
        val wv = webView ?: return
        if (latestInteractionLocked || disposed) return
        cancelPendingKeyboard()
        pendingFocusOnWindowFocus = !wv.hasWindowFocus()
        wv.isFocusable = true
        wv.isFocusableInTouchMode = true
        wv.requestFocus()
        wv.requestFocusFromTouch()
        eval(NoteWebBridge.buildCommandScript("focus"))
        val task = Runnable {
            pendingShowKeyboardRunnable = null
            if (disposed || webView !== wv || !latestConfig.editing || latestInteractionLocked) return@Runnable
            if (!wv.hasWindowFocus()) {
                pendingFocusOnWindowFocus = true
                return@Runnable
            }
            pendingFocusOnWindowFocus = false
            if (!wv.hasFocus()) {
                wv.requestFocus()
                wv.requestFocusFromTouch()
            }
            val imm = wv.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            if (imm != null) {
                if (!imm.isActive(wv)) {
                    imm.restartInput(wv)
                }
                imm.showSoftInput(wv, InputMethodManager.SHOW_IMPLICIT)
            }
        }
        pendingShowKeyboardRunnable = task
        mainHandler.postDelayed(task, KEYBOARD_DELAY_MS)
    }

    override fun blurAndHideKeyboard() {
        pendingFocusOnWindowFocus = false
        cancelPendingKeyboard()
        val wv = webView ?: return
        eval(NoteWebBridge.buildCommandScript("blur"))
        val imm = wv.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(wv.windowToken, 0)
        wv.clearFocus()
    }

    override fun captureViewState() {
        val target = boundCtrl ?: return
        captureViewStateFor(target, bindGeneration)
    }

    private fun captureViewStateFor(targetCtrl: EditorController, snapshotGen: Long) {
        val wv = webView ?: return
        if (!pageReady || disposed) return
        wv.evaluateJavascript(NoteWebBridge.buildViewStateScript()) { raw ->
            if (disposed) return@evaluateJavascript
            val snap = NoteWebBridge.parseViewStateResult(raw) ?: return@evaluateJavascript
            if (boundCtrl !== targetCtrl || bindGeneration == snapshotGen) {
                targetCtrl.applyViewStateSnapshot(snap.anchor, snap.head, snap.scrollTop)
            }
        }
    }

    fun releaseWebView(target: WebView) {
        lifecycle.releaseView(
            target = target,
            onDetachBridge = ::detachBridgeInternal,
            onDestroyView = ::destroyWebViewInternal,
        )
    }

    fun dispose() {
        lifecycle.dispose(
            isAttached = { it.parent != null },
            onDetachBridge = ::detachBridgeInternal,
            postFallbackDestroy = { fallback -> mainHandler.post(fallback) },
            onDestroyView = ::destroyWebViewInternal,
        )
    }

    private fun detachBridgeInternal() {
        pageReady = false
        pendingFocusOnWindowFocus = false
        onRenderedClientIdChange(null)
        cancelPendingKeyboard()
        cancelPendingConfig()
        cancelPendingRepaint()
        mainHandler.removeCallbacksAndMessages(null)
        boundCtrl?.let { ctrl ->
            ctrl.doc.changeListeners.remove(docListener)
            if (ctrl.webHost === this) {
                ctrl.webHost = null
            }
        }
        boundCtrl = null
        boundPage = null
        activeNotePath = null
    }

    private fun destroyWebViewInternal(wv: WebView) {
        wv.stopLoading()
        wv.removeJavascriptInterface("FuanAndroidBridge")
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.destroy()
    }

    private fun cancelPendingKeyboard() {
        pendingShowKeyboardRunnable?.let(mainHandler::removeCallbacks)
        pendingShowKeyboardRunnable = null
    }

    private fun cancelPendingConfig() {
        val task = pendingConfigRunnable
        pendingConfigRunnable = null
        pendingVisualRepaint = false
        if (task != null) {
            webView?.removeCallbacks(task)
            mainHandler.removeCallbacks(task)
        }
    }

    private fun cancelPendingRepaint() {
        for (task in pendingRepaintRunnables) {
            mainHandler.removeCallbacks(task)
        }
        pendingRepaintRunnables.clear()
    }

    private fun eval(script: String) {
        val wv = webView ?: return
        if (disposed) return
        wv.evaluateJavascript(script, null)
    }

    private inner class BridgeInterface {
        @JavascriptInterface
        fun postMessage(rawJson: String) {
            mainHandler.post {
                if (!disposed) {
                    handleEvent(rawJson)
                }
            }
        }
    }

    private fun handleEvent(rawJson: String) {
        val event = NoteWebBridge.parseEvent(rawJson) ?: return
        if (event is WebBridgeEvent.Ready) {
            pageReady = true
            if (boundCtrl != null && boundPage != null) {
                startBoundSession()
            }
            return
        }
        if (event is WebBridgeEvent.JsError) {
            Log.e(TAG, "WebView JS error: ${event.message}")
            return
        }

        val ctrl = boundCtrl ?: return
        val page = boundPage ?: return
        if (event.clientId.isNotEmpty() && event.clientId != ctrl.clientId) return

        when (event) {
            is WebBridgeEvent.Change -> {
                val result = ctrl.onWebChange(event.baseRevision, event.changes, event.selection)
                if (result is ApplyChangesResult.RevisionMismatch) {
                    eval(
                        NoteWebBridge.buildApplyRemoteScript(
                            revision = result.currentRevision,
                            fullText = result.currentText,
                        ),
                    )
                }
            }

            is WebBridgeEvent.History -> ctrl.onWebHistory(event.canUndo, event.canRedo)

            is WebBridgeEvent.Viewport -> ctrl.onWebViewport(
                selectionStart = event.selectionStart,
                selectionEnd = event.selectionEnd,
                visibleOffset = event.visibleOffset,
                scrollTop = event.scrollTop,
            )

            is WebBridgeEvent.EnterEditAt -> {
                if (!latestInteractionLocked && !page.editing) {
                    ctrl.pendingEditAtOffset = event.offset
                    page.editing = true
                }
            }

            is WebBridgeEvent.Link -> {
                if (!latestInteractionLocked) {
                    onContextMenu(null)
                    handleLink(page, event.target, event.newWindow)
                }
            }

            is WebBridgeEvent.ContextMenu -> {
                if (!latestInteractionLocked) {
                    onContextMenu(
                        WebContextMenuState(
                            kind = event.kind,
                            target = event.target,
                            text = event.text,
                            xDp = event.xDp,
                            yDp = event.yDp,
                        ),
                    )
                }
            }

            is WebBridgeEvent.Tag -> {
                if (!latestInteractionLocked) {
                    page.showTag(event.tag)
                }
            }

            is WebBridgeEvent.Image -> {
                if (!latestInteractionLocked) {
                    val decoded = VaultPaths.urlDecode(event.target)
                    val resolved = page.repo.index.resolve(decoded, ctrl.doc.path)
                        ?: page.repo.index.resolve(event.target, ctrl.doc.path)
                    if (resolved != null) {
                        val playlist = PhotoPlaylistExtractor.fromNote(ctrl.doc.text, ctrl.doc.path, page.repo.index)
                        page.dialog = PageDialog.ViewImage(
                            path = resolved,
                            playlist = playlist,
                            origin = com.fuan.notes.ui.page.PhotoLightboxOrigin.NOTE,
                        )
                    } else {
                        page.notify("找不到图片：${event.target}", null, null)
                    }
                }
            }

            is WebBridgeEvent.TaskDone -> if (!latestInteractionLocked) onTaskDone()

            is WebBridgeEvent.Shortcut -> {
                if (!latestInteractionLocked) {
                    handleShortcut(page, ctrl, event.name)
                }
            }

            is WebBridgeEvent.Flush -> page.repo.flushAll()

            is WebBridgeEvent.AiChangeBounds -> {
                ctrl.activeChangeBounds = if (ctrl.ai?.draft != null) {
                    ChangeViewportBounds(
                        topPx = event.topPx,
                        bottomPx = event.bottomPx,
                        viewportHeightPx = event.viewportHeightPx,
                        visible = event.visible,
                    )
                } else {
                    null
                }
            }

            is WebBridgeEvent.AiSelectChange -> ctrl.ai?.selectChange(event.index)

            is WebBridgeEvent.Ready, is WebBridgeEvent.JsError -> Unit
        }
    }

    fun openLinkFromMenu(page: PageState, target: String, newWindow: Boolean) {
        handleLink(page, target, newWindow)
    }

    private fun handleLink(page: PageState, target: String, newWindow: Boolean) {
        if (NoteWebBridge.isExternalUrl(target)) {
            val uri = Uri.parse(target.trim())
            val scheme = uri.scheme?.lowercase()
            if (!NoteWebBridge.isAllowedExternalScheme(scheme)) {
                page.notify("出于安全考虑，暂不支持打开此类型的外部链接", null, null)
                return
            }
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure {
                page.notify("无法打开外部链接", null, null)
            }
            return
        }
        val (noteTarget, heading) = NoteWebBridge.parseInternalLinkTarget(target)
        page.followLink(noteTarget, heading, newWindow)
    }

    private fun handleShortcut(page: PageState, ctrl: EditorController, name: String) {
        when (name) {
            "cmdJ" -> ctrl.ai?.toggleCommandBar()
            "cmdE" -> if (!page.editing) page.editing = true
            "escape" -> {
                val cb = onEscape
                if (cb != null) {
                    cb()
                } else if (page.editing && ctrl.ai?.commandBarOpen != true && !ctrl.toolbarPanelOpen) {
                    page.editing = false
                    page.repo.flushAll()
                }
            }
            "fontUp" -> onChangeFontSize(EditorTypography.STEP)
            "fontDown" -> onChangeFontSize(-EditorTypography.STEP)
            "fontReset" -> onChangeFontSize(EditorTypography.DEFAULT - latestConfig.size)
            "toggleTask" -> if (page.editing) ctrl.toggleTaskPrefix()
        }
    }

    private class EditorAssetsPathHandler(
        private val context: Context,
    ) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse {
            val clean = path.trimStart('/')
            val mime = ALLOWED_EDITOR_ASSETS[clean] ?: return NoteImageProvider.notFoundResponse()
            return try {
                val stream = context.assets.open("editor/$clean")
                WebResourceResponse(mime, "utf-8", 200, "OK", emptyMap(), stream)
            } catch (_: Exception) {
                NoteImageProvider.notFoundResponse()
            }
        }
    }
}
