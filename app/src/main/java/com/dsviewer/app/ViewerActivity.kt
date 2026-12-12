package com.dsviewer.app

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.core.view.doOnLayout
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.dsviewer.app.conv.DocConvert
import com.dsviewer.app.conv.ImagePdf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.util.SizeF
import java.io.File
import kotlin.math.max
import kotlin.math.min

class ViewerActivity : AppCompatActivity() {

    /** 문서 화면 칸: 첫 칸(왼쪽·위)과 둘째 칸(오른쪽·아래, 분할 보기에서만 보임). 필기·툴바는 늘 [focused] 칸에 닿는다 */
    private lateinit var panes: List<ViewerPane>
    private lateinit var focused: ViewerPane
    private val docView get() = focused.view
    private lateinit var splitHost: SplitLayout
    /** 분할 보기(두 문서 나란히) 중인지 */
    private var split = false
    /** 분할 보기를 켜려고 다른 문서를 고르는 중 (골라 열면 그 문서가 둘째 칸에 뜬다) */
    private var pendingSplit = false
    private lateinit var splitButton: ImageButton
    private lateinit var progress: ProgressBar
    private lateinit var pageLabel: TextView
    private lateinit var textEditor: InlineTextEditor
    private lateinit var tools: ToolbarController
    private lateinit var floating: FloatingToolbar
    private lateinit var noteEditor: NoteInlineEditor

    private lateinit var docTabs: ChromeTabBar
    private lateinit var undoButton: View
    /** 하단(도구) 툴바 맨 앞의 실행 취소: [undoButton]과 같은 일 */
    private lateinit var toolUndoButton: View
    private lateinit var redoButton: View
    private lateinit var saveButton: View
    private lateinit var overviewButton: ImageButton
    private lateinit var insertButton: View
    private lateinit var wrongButton: View
    private lateinit var overview: PagePanel
    private lateinit var pagePanel: PagePanel
    private lateinit var pagesButton: ImageButton
    private lateinit var twoPageButton: ImageButton
    /** 보기 ▾ 메뉴 단추 (양쪽 보기·분할 보기·페이지 관리·쪽 한눈에 보기·읽기 모드·전체 화면) */
    private lateinit var viewMenuButton: ImageButton
    private lateinit var readModeButton: ImageButton
    private lateinit var fullscreenButton: ImageButton
    private lateinit var exitFullscreenButton: View
    /** 쓰기 / 읽기(툴바를 숨기고 펜으로도 넘겨 보기만 한다) / 읽기+필기 숨김 */
    private var viewMode = ViewMode.WRITE
    private val readMode get() = viewMode.readOnly
    /** 전체 화면: 탭 줄·상태 표시줄·페이지 관리 창을 숨기고 툴바만 남긴다 */
    private var fullscreen = false

    /** 발표 중: 가로 넘김 + 전체 화면 + 레이저, 가장자리 톡으로 쪽 넘기기. 끝낼 때 되돌릴 값은 [presentSaved] */
    private var presenting = false
    private var presentSaved: PresentSaved? = null
    private lateinit var presentToolsButton: ImageButton

    private class PresentSaved(val tool: Tool, val fingerDrawing: Boolean, val timerStarted: Boolean)

    private val docs = ArrayList<DocTab>()
    private var current: DocTab? = null
    private val ink get() = current?.ink
    private val saver: DocSaver by lazy {
        DocSaver(this, { docView }, textEditor, progress, { current }, { createDoc.launch(it) }, ::removeTab, ::updateTabTitle).also { sv ->
            // 닫으면서 뒤에 맡긴 저장이 끝났을 때: 되면 자동 저장본을 지우고, 안 되면 마지막 필기까지 자동 저장본에 남긴다
            sv.onLetGoDone = { t, ok -> if (ok) autoSaver.discard(t) else autoSaver.saveNow(t) }
        }
    }
    /** 필기 데이터 받기를 이번에 이미 물었는지 */
    private var handwritingAsked = false
    private val drafts by lazy { Drafts.store(this) }
    private val autoSaver: AutoSaver by lazy { AutoSaver(this, drafts) { docs } }
    /** 파일 탐색기에서 열었는지 (뒤로 가면 탭을 그대로 둔 채 탐색기로) */
    private var fromBrowser = false

    private val prefs by lazy { getSharedPreferences("tools", Context.MODE_PRIVATE) }
    private var autoOverwriteJob: Job? = null

    private val createDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val t = saver.takeSaveTarget()
        if (uri != null && t != null && t in docs) saver.saveTo(t, uri)
        else saver.closeAfterSave = null
    }

    /** PDF 넣기: 넣을 자리를 고른 뒤 파일 고르기 */
    private var pdfInsertAt: PdfInsertAt? = null
    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val at = pdfInsertAt
        pdfInsertAt = null
        if (uri != null && at != null) insertPdfFrom(uri, at)
    }

    /** 그림 넣기: 갤러리·파일에서 그림 고르기 */
    private var imageImportMode = ImageImportMode.IN_PAGE
    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            if (imageImportMode == ImageImportMode.NEW_PAGE) insertImagePageFrom(uri)
            else insertImageFrom(uri)
        }
    }

    private enum class ImageImportMode { IN_PAGE, NEW_PAGE }

    /** 다른 앱 화면 가져오기: 찍은 화면을 넣을 탭과 자리 (시작할 때 보던 쪽 다음) */
    private var captureTab: DocTab? = null
    private var captureIndex = 0

    /** '다른 앱 위에 표시' 권한 설정에서 돌아오면 이어서 화면 전송 허락을 묻는다 */
    private val overlayPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (android.provider.Settings.canDrawOverlays(this)) requestProjection()
        else toast("'다른 앱 위에 표시'를 허용해야 화면을 가져올 수 있습니다.")
    }

    private val projectionConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode != RESULT_OK || data == null) { captureTab = null; return@registerForActivityResult }
        CaptureService.start(this, r.resultCode, data)
        leaveForCapture()
    }

    /**
     * 뷰어를 뒤로 보내 바로 전에 쓰던 앱이 보이게 한다.
     * 분할 화면이면 그대로 둔다: 뒤로 보내면 분할이 풀려 다른 앱이 전체 화면이 되므로,
     * 분할 그대로 다른 칸의 화면만 찍는다 ([CaptureService.viewerBounds]).
     */
    private fun leaveForCapture() {
        if (!isInMultiWindowMode) moveTaskToBack(true)
    }

    /** 분할 화면일 때 뷰어 창이 차지한 자리 (화면 좌표). 분할이 아니면 null */
    private fun viewerWindowBounds(): android.graphics.Rect? {
        if (!isInMultiWindowMode) return null
        val v = window.decorView
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
    }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = goBack()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 기기가 다크 모드여도 밝은 바탕에 맞춰 상태 표시줄 아이콘을 어둡게
        enableEdgeToEdge(
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)
        // 화면 키보드가 올라오면 그 높이만큼 화면 전체를 줄여 아래 툴바·서식 줄이 키보드 위에 보이게 한다
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, maxOf(b.bottom, ime.bottom))
            insets
        }

        undoButton = findViewById(R.id.actionUndo)
        toolUndoButton = findViewById(R.id.toolUndo)
        redoButton = findViewById(R.id.actionRedo)
        saveButton = findViewById(R.id.actionSave)
        overviewButton = findViewById(R.id.actionOverview)
        insertButton = findViewById(R.id.actionInsert)
        wrongButton = findViewById(R.id.actionWrong)

        splitHost = findViewById(R.id.splitHost)
        panes = listOf(
            ViewerPane(findViewById(R.id.paneA), findViewById(R.id.docView), findViewById(R.id.textEditHost), findViewById(R.id.focusBarA)),
            ViewerPane(findViewById(R.id.paneB), findViewById(R.id.docView2), findViewById(R.id.textEditHost2), findViewById(R.id.focusBarB)),
        )
        focused = panes[0]
        textEditor = InlineTextEditor(focused.host, focused.view)
        noteEditor = NoteInlineEditor(focused.host, focused.view)
        // 글 상자를 닫는 모든 자리(도구 바꾸기·저장·탭 전환…)에서 포스트잇 입력도 함께 넣는다
        textEditor.alsoCommit = { noteEditor.commit() }
        progress = findViewById(R.id.progress)
        pageLabel = findViewById(R.id.pageLabel)
        // 쪽 번호를 누르면 쪽 이동
        pageLabel.setOnClickListener { showGoToPage() }
        tools = ToolbarController(this, { docView }, textEditor, prefs, { current?.ink }, { shot.onPickEnded(); wrong.startPick() }, { wrong.onPickEnded(); shot.startPick() }, ::showOptionsDialog)
        tools.onSelectionImage = { saver.showSelectionImageMenu(it) }
        tools.setupSelectionTools()
        tools.setupEraserTools()
        tools.setupToolbarDock()
        tools.allViews = { panes.map { it.view } }
        setupSplit()
        for (p in panes) {
            p.view.listener = paneListener(p)
            p.view.textProvider = { page -> pageTextOf(p, page) }
            p.view.textPrefetch = { page -> prefetchText(p, page) }
            p.view.textSay = ::toast
        }
        tools.setupTools()
        tools.setupFormatBar()
        tools.watchOverlays()
        setupTabs()
        setupActions()
        setupFloatingToolbar()
        onBackPressedDispatcher.addCallback(this, backCallback)
        timer.restore()
        calc.restore()

        if (!handleIntent(intent)) {
            Toast.makeText(this, "열 파일이 없습니다.", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    /** 문서 화면 칸 [pane]이 뷰어에 알리는 일. 쪽 번호·선택 막대·글 상자 따라가기처럼 눈에 보이는 것은 고른 칸의 것만 쓴다 */
    private fun paneListener(pane: ViewerPane) = object : DocumentView.Listener {
            override fun onPageChanged(page: Int, count: Int) {
                if (pane !== focused) return
                flashPageLabel()
                // 양쪽 보기면 나란히 놓인 두 쪽을 '1-2 / 20'처럼
                pageLabel.text = if (pane.view.isSpread && page + 1 < count) "${page + 1}-${page + 2} / $count" else "${page + 1} / $count"
                pagePanel.setCurrent(page)
                overview.setCurrent(page)
                if (current?.review != null) review.sync()
            }

            override fun onSelectionChanged(rect: RectF?, count: Int) {
                if (pane !== focused) return
                tools.placeSelectionBar(rect, count)
                tableBar.place(rect)
            }

            override fun onTableChanged() {
                if (pane === focused) tableBar.refresh()
            }

            override fun onPenDown() {
                tools.hideOptionBar()
                tools.closeFlyout()
            }

            override fun onTextTap(page: Int, x: Float, y: Float, existing: Stroke?) =
                this@ViewerActivity.onTextTap(page, x, y, existing)

            override fun onViewportChanged() {
                if (pane !== focused) return
                textEditor.reposition()
                noteEditor.reposition()
            }

            // 포스트잇 입력칸 밖을 누르면 친 글을 메모에 넣는다 (누름은 그대로 처리된다)
            override fun onTouchDown() = noteEditor.commit()

            override fun onScrolled() {
                if (pane === focused) flashPageLabel()
            }

            override fun onPullAddPage() = appendBlankPage()

            override fun onReadTap(page: Int, x: Float, y: Float) = followLinkAt(page, x, y)
            override fun onWrongTap(page: Int, x: Float, y: Float) {
                // 손가락 여유만큼 상자 밖을 눌렀어도 이동한다
                current?.ink?.wrongLinkAt(page, x, y, tol = 12f)?.let { (p, yy) -> wrong.goToSpot(p, yy) }
            }

            override fun onFingerTap(page: Int, x: Float, y: Float) {
                // 오답 배지가 먼저, 아니면 링크 (웹 주소는 물어보고 브라우저로, 문서 안 링크는 바로 그 쪽으로)
                val spot = current?.ink?.wrongLinkAt(page, x, y)
                if (spot != null) wrong.goToSpot(spot.first, spot.second) else followLinkAt(page, x, y, fromReadMode = false)
            }

            override fun onNoteEdit(page: Int, note: Stroke) {
                textEditor.commit()
                noteEditor.start(page, note)
            }

            override fun onNoteColorPicked(color: Int) {
                prefs.edit().putInt("noteColor", color).apply()
            }

            override fun onNotePlacementEnded() {
                placeHint?.let {
                    placeHint = null
                    it.dismiss()
                }
            }

            override fun onWrongPicked(page: Int, rect: RectF) = wrong.capture(page, rect)

            override fun onPenButtonTool(tool: Tool) = tools.selectTool(tool)

            override fun onRulerChanged() = tools.updateRulerButton()

            override fun onShotPicked(page: Int, rect: RectF) = shot.capture(page, rect)

            override fun onWrongPickEnded() {
                wrong.onPickEnded()
                shot.onPickEnded()
            }

            override fun onSymmetryChanged() = tools.onSymmetryChanged()

            override fun onSymmetryEnded() = tools.onSymmetryEnded()

            override fun onSymmetryApplied(message: String, undoable: Boolean) = tools.onSymmetryApplied(message, undoable)

            override fun onFillFailed() {
                Toast.makeText(
                    this@ViewerActivity, "닫힌 영역을 찾지 못했어요. 도형 안을 누르거나, 선이 끊긴 곳을 이어 그려 주세요.",
                    Toast.LENGTH_SHORT,
                ).show()
            }

            override fun onShapeFailed(kind: ShapeKind) {
                val hint = if (kind.isTapKind) "점이 한 줄에 놓이지 않게 넓게 찍어 보세요." else "조금 더 크게 그려 보세요."
                Toast.makeText(this@ViewerActivity, "${withRo(kind.label)} 맞추지 못했어요. $hint", Toast.LENGTH_SHORT).show()
            }
    }

    /**
     * 키보드·블루투스 페이지 터너 페달의 키(←/→ · PageUp/PageDown · Space …)로 쪽 넘기기.
     * 글을 치는 중(입력 칸에 초점)이거나 쪽 목록·한눈에 보기가 떠 있으면 건드리지 않는다. 대화상자가 떠 있으면 이 함수에 오지 않는다
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (prefs.getBoolean("pageKeys", true) && handlePageKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun handlePageKey(e: KeyEvent): Boolean {
        val dir = PageKeys.direction(e.keyCode, e.isShiftPressed, e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) ?: return false
        if (currentFocus is android.widget.EditText || overview.isShowing || pagePanel.isShowing) return false
        // 누르고 있어 되풀이되는 키는 한 번만 (페달을 꾹 밟아도 한 쪽)
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) docView.pageStep(dir)
        return true
    }

    override fun onResume() {
        super.onResume()
        // 둘째 칸에 띄울 문서를 고르러 갔다가 아무것도 안 고르고 돌아왔으면 분할 보기 준비를 거둔다
        pendingSplit = false
        // 탐색기의 '새 탭'을 닫고(취소하고) 돌아왔으면 탭 줄에서도 거둔다
        syncNewTab()
        timer.onResume()
        updater.onResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 다른 앱·알림 창에 다녀오면 탐색 바가 다시 나와 있을 수 있다
        if (hasFocus) applyNavBarHidden()
    }

    override fun onPause() {
        super.onPause()
        // 다른 앱으로 가거나 화면이 꺼지면 치던 글을 쪽에 넣어 둔다
        textEditor.commit()
        timer.onPause()
        calc.onPause()
    }

    override fun onStart() {
        super.onStart()
        startAutoOverwrite()
    }

    override fun onStop() {
        super.onStop()
        // 시스템이 뒤로 간 앱을 끌 수 있으니, 저장하지 않은 필기는 지금 자동 저장본에 적어 둔다
        autoSaver.flush()
        // 수업이 끝나 앱을 닫는 것도 여기로 오니, 옵션이 켜져 있으면 원본에도 덮어쓴다
        autoOverwriteJob?.cancel()
        if (autoOverwriteOn()) overwriteAll()
        docs.forEach { rememberPage(it) }
        // 앱을 나가 시스템이 뷰어를 닫아 버려도 다음에 같은 문서를 열면 나눠 보던 채로
        for (t in docs) {
            if (t.review != null || t.pdf == null) continue
            val shown = panesOf(t)
            if (shown.size > 1) rememberSplitPosition(t, shown.last().view.viewState())
            Recents.setSplit(this, t.uri.toString(), shown.size > 1)
        }
        publishTabs()
    }

    /** 옵션 ▸ 자동으로 덮어쓰기 저장 (기본은 켬) */
    private fun autoOverwriteOn() = prefs.getBoolean(KEY_AUTO_OVERWRITE, true)

    /** 화면이 보이는 동안 [AUTO_OVERWRITE_MS]마다, 옵션이 켜져 있으면 저장하지 않은 문서를 원본에 덮어쓴다 */
    private fun startAutoOverwrite() {
        autoOverwriteJob?.cancel()
        autoOverwriteJob = lifecycleScope.launch {
            while (true) {
                delay(AUTO_OVERWRITE_MS)
                if (autoOverwriteOn()) overwriteAll()
            }
        }
    }

    private fun overwriteAll() {
        for (t in docs.toList()) saver.autoOverwrite(t)
    }

    /** 뷰어가 이미 떠 있을 때 탐색기에서 문서를 고르면 새 탭으로 연다 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** 인텐트의 문서를 탭으로 연다. 열 문서가 없으면 false (탐색기에서 '뷰어로 돌아가기'만 한 경우) */
    private fun handleIntent(intent: Intent): Boolean {
        // 탐색기의 '새 탭' 화면에서 열린 문서 탭을 눌렀다: 그 탭으로 ('새 탭'은 탭 줄에 남는다)
        val selectTab = intent.getIntExtra(EXTRA_SELECT_TAB, -1)
        if (selectTab >= 0) {
            intent.removeExtra(EXTRA_SELECT_TAB)
            syncNewTab()
            docs.getOrNull(selectTab)?.let { docTabs.select(docs.indexOf(it), notify = true) }
            return true
        }
        intent.getStringExtra(EXTRA_CAPTURE)?.let { path ->
            intent.removeExtra(EXTRA_CAPTURE)
            val region = intent.getBooleanExtra(EXTRA_CAPTURE_REGION, false)
            intent.removeExtra(EXTRA_CAPTURE_REGION)
            if (region) pickCaptureRegion(File(path)) else insertCapturedPage(File(path))
            return true
        }
        if (intent.getBooleanExtra(EXTRA_FROM_BROWSER, false)) fromBrowser = true
        val uri = if (intent.action == Intent.ACTION_SEND)
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else intent.data
        uri ?: return false
        val writable = intent.getBooleanExtra(EXTRA_WRITABLE, false) ||
            (intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0
        val startReview = intent.getBooleanExtra(EXTRA_START_REVIEW, false)
        intent.removeExtra(EXTRA_START_REVIEW)
        openTab(uri, writable, intent.getBooleanExtra(EXTRA_NEW_NOTE, false), intent.getStringExtra(EXTRA_DRAFT), startReview = startReview)
        intent.removeExtra(EXTRA_DRAFT)
        return true
    }

    override fun onDestroy() {
        super.onDestroy()
        docs.forEach { it.pdf?.close(); it.quickPdf?.close() }
        if (isFinishing) MlKitInkRecognizer.release()
        openTabs = 0
        openUris = emptySet()
        CaptureService.viewerBounds = null
        if (isFinishing) CaptureService.stop(this)
    }

    // ================= 탭 =================

    private fun setupTabs() {
        docTabs = findViewById(R.id.docTabs)
        docTabs.showAddButton = true

        docTabs.listener = object : ChromeTabBar.Listener {
            override fun onTabSelected(index: Int) {
                // 맨 뒤 '새 탭'을 고르면 고르던 탐색기 화면으로
                if (newTabShown && index == docs.size) {
                    pickAnotherDocument()
                    return
                }
                docs.getOrNull(index)?.let(::showTab)
            }
            override fun onTabClose(index: Int) {
                if (newTabShown && index == docs.size) {
                    newTabOpen = false
                    syncNewTab()
                    return
                }
                docs.getOrNull(index)?.let(::closeTab)
            }
            override fun onAddTab() = pickAnotherDocument()
            override fun onTabMoved(from: Int, to: Int) {
                if (from !in docs.indices || to !in docs.indices) return
                docs.add(to, docs.removeAt(from))
            }
        }
    }

    /** 탭 줄 맨 뒤에 '새 탭'을 띄우고 있는지 (문서 탭 번호는 docs와 같고, 이 탭만 docs.size번) */
    private var newTabShown = false

    /** '새 탭'을 [newTabOpen]에 맞춰 띄우거나 거둔다. 거둘 때 고른 탭이 없어지면 보던 문서 탭을 고른다 */
    private fun syncNewTab() {
        if (newTabOpen != newTabShown) {
            if (newTabOpen) {
                docTabs.addTab(NEW_TAB_TITLE, R.drawable.ic_folder, TAB_ICON_GRAY, closable = true)
                docTabs.fixedTail = 1
            } else {
                docTabs.removeTab(docs.size)
                docTabs.fixedTail = 0
            }
            newTabShown = newTabOpen
        }
        if (!newTabShown && docTabs.selectedIndex !in docs.indices) current?.let { docTabs.select(docs.indexOf(it)) }
    }

    /** 탐색기의 '새 탭' 화면이 위에 그릴 열린 탭들을 적어 둔다 */
    private fun publishTabs() {
        tabSnapshot = docs.map { t ->
            val tint = when {
                t.review != null -> REVIEW_TAB_COLOR
                t.type == DocType.UNKNOWN -> TAB_ICON_GRAY
                else -> DocColors.of(t.type)
            }
            val dirty = t.ink?.dirty == true && t.review == null
            OpenTabInfo(t.name, if (t.review != null) R.drawable.ic_scrap_review else R.drawable.ic_doc, tint, dirty && !hideUnsavedMark(t), unsavedAsDot(t))
        }
    }

    /** [draftId]가 있으면 탐색기에서 고른 복구할 필기: 그 자동 저장본을 연다 */
    private fun openTab(
        uri: Uri, writable: Boolean, newNote: Boolean, draftId: String? = null, review: ReviewSession? = null,
        startReview: Boolean = false,
    ) {
        // 새 탭에서 문서를 골랐으면 '새 탭' 자리가 그 문서 탭이 된다
        if (newTabOpen || newTabShown) {
            newTabOpen = false
            syncNewTab()
        }
        docs.firstOrNull { it.uri == uri }?.let {
            // 이미 열려 있는 문서면 그 탭으로 (분할 보기용으로 골랐다면 둘째 칸에)
            if (pendingSplit) {
                pendingSplit = false
                beginSplit(it)
            }
            docTabs.select(docs.indexOf(it), notify = true)
            if (startReview && it.ink != null) docView.post { wrong.reviewDue() }
            else if (startReview) it.startReviewOnLoad = true
            return
        }
        if (docs.size >= MAX_TABS) {
            MaterialAlertDialogBuilder(this)
                .setMessage("문서는 ${MAX_TABS}개까지 열 수 있습니다.\n탭을 하나 닫고 다시 열어 주세요.")
                .setPositiveButton("확인", null)
                .show()
            return
        }
        // 나눠 보는 중에 연 새 문서는 고른 칸을 갈아치우지 않고 새 탭에 (분할 보기용으로 고른 것만 둘째 칸에).
        // 보던 칸의 문서만 남기고 나눠 보기를 끝낸 다음 새 탭으로 간다
        if (split && !pendingSplit) endSplit(keep = focused)
        val t = DocTab(uri, writable && !newNote, newNote)
        if (review != null) {
            t.review = review
            t.name = "복습 · " + FileUtil.baseName(review.source.name)
            t.type = DocType.PDF
        }
        t.startReviewOnLoad = startReview
        // 이 문서를 지난번에 본 방식(읽기 모드·페이지 넘김 방향)으로. 처음 여는 문서의 넘김 방향은 마지막에 고른 것
        val saved = if (review == null) Recents.get(this, uri.toString()) else null
        t.horizontal = saved?.horizontal ?: prefs.getBoolean("horizontalFlow", false)
        // 탐색기 옵션에서 '읽기 모드(뷰어)로 열기'를 골랐으면 읽기 모드로 (새 노트·복습은 쓰려고 여는 것이니 쓰기)
        if (!newNote && review == null) {
            val last = saved?.viewMode?.let { n -> ViewMode.entries.firstOrNull { it.name == n } }
            val open = OpenMode.current(this)
            t.viewMode = ViewMode.startMode(last, open)
            t.presentOnLoad = open == OpenMode.PRESENT && !startReview
            t.splitOnLoad = saved?.split == true && !t.presentOnLoad && !pendingSplit
        }
        docs.add(t)
        openTabs = docs.size
        openUris = docs.mapTo(HashSet()) { it.uri.toString() }
        updateAddButton()
        docTabs.addTab(t.name, R.drawable.ic_doc, TAB_ICON_GRAY, closable = true)
        updateTabTitle(t)
        if (pendingSplit) {
            pendingSplit = false
            beginSplit(t)
        }
        docTabs.select(docs.lastIndex, notify = true)
        if (t.viewMode.readOnly && current === t) {
            val remembered = saved?.viewMode?.let { n -> ViewMode.entries.firstOrNull { it.name == n } }?.readOnly == true
            toast(if (remembered) "지난번처럼 읽기 모드로 엽니다." else "읽기 모드로 엽니다. 쓰려면 위의 읽기 모드 단추를 누르세요.")
        }
        if (review != null) {
            load(t)
            return
        }
        // 방금 닫은 같은 문서를 뒤에서 아직 저장하고 있으면 끝나기를 기다린다 (그 문서의 자동 저장본은 다 쓴 뒤에 지워진다)
        if (draftId == null && DocSaver.isPending(uri)) {
            lifecycleScope.launch {
                DocSaver.awaitPending(uri)
                if (t in docs) openOrRecover(t, null)
            }
            return
        }
        openOrRecover(t, draftId)
    }

    /** 이 문서의 저장하지 않은 필기(자동 저장본)가 있으면 복구하고, 없으면 그냥 연다 */
    private fun openOrRecover(t: DocTab, draftId: String?) {
        val meta = drafts.meta(draftId ?: drafts.idOf(t.uri.toString()))
        when {
            meta == null -> load(t)
            draftId != null -> { useDraft(t, meta); load(t) }
            // 앱을 켤 때 '저장하지 않은 필기' 창에서 이미 물었으면 또 묻지 않고 그 필기를 되살린다 (저장 전이라 언제든 버릴 수 있다)
            meta.id in Drafts.asked -> { useDraft(t, meta); load(t) }
            else -> askRecover(t, meta)
        }
    }

    /** 자동 저장본을 문서 대신 열도록 탭을 맞춘다 (저장은 원래 문서 자리로) */
    private fun useDraft(t: DocTab, meta: DraftMeta) {
        t.draftFile = drafts.pdf(meta.id)
        t.draftBase = if (meta.lite) drafts.base(meta.id) else null
        t.name = meta.name
        t.type = DocType.entries.firstOrNull { it.name == meta.type } ?: DocType.PDF
        t.canOverwrite = meta.canOverwrite
        t.isNewNote = meta.isNewNote
        t.draft.draftId = meta.id
        t.draft.savedChange = System.currentTimeMillis()  // 이 자동 저장본은 방금 연 그대로이니 새 변경이 있을 때까지 다시 쓰지 않는다
    }

    /** 이 문서의 저장하지 않은 필기가 자동 저장돼 있으면 복구할지 묻는다 */
    private fun askRecover(t: DocTab, meta: DraftMeta) {
        Drafts.asked.add(meta.id)
        val whenText = android.text.format.DateFormat.format("M월 d일 a h:mm", meta.time)
        MaterialAlertDialogBuilder(this)
            .setTitle("저장하지 않은 필기가 있습니다")
            .setMessage("'${meta.name}'에 ${whenText}까지 쓴 필기가 저장되지 않은 채 남아 있습니다.\n복구할까요?")
            .setCancelable(false)
            .setPositiveButton("복구") { _, _ -> useDraft(t, meta); load(t) }
            .setNegativeButton("버리고 열기") { _, _ -> drafts.delete(meta.id); load(t) }
            .show()
    }

    /** 오답 복습용 문서를 새 탭으로 연다 */
    private fun openReviewTab(s: ReviewSession, file: File) {
        openTab(Uri.fromFile(file), writable = false, newNote = false, review = s)
    }

    /** 원본 PDF에 덮어쓸 수 있는 탭은 저장 안 됨을 디스켓 대신 빨간 점으로 (한글 변환·새 노트는 저장하며 이름을 정하므로 디스켓) */
    private fun unsavedAsDot(t: DocTab) = saver.isOverwritable(t)

    /** 자동으로 덮어쓰기 저장이 켜져 있으면 원본 PDF 탭은 곧 저절로 저장되니 저장 안 됨 표시를 감춘다 */
    private fun hideUnsavedMark(t: DocTab) = unsavedAsDot(t) && autoOverwriteOn()

    private fun updateTabTitle(t: DocTab) {
        val i = docs.indexOf(t)
        if (i < 0) return
        // 저장하지 않은 필기가 있으면 이름 뒤에 디스켓 표시 (원본에 덮어쓸 수 있는 PDF는 아이콘 위 빨간 점, 자동 덮어쓰기가 켜져 있으면 없음)
        docTabs.setTitle(i, t.name)
        val dirty = t.ink?.dirty == true && t.review == null
        docTabs.setUnsaved(i, dirty && !hideUnsavedMark(t), unsavedAsDot(t))
        val color = if (t.type == DocType.UNKNOWN) TAB_ICON_GRAY else DocColors.of(t.type)
        if (t.review != null) docTabs.setIcon(i, R.drawable.ic_scrap_review, REVIEW_TAB_COLOR)
        else docTabs.setIcon(i, R.drawable.ic_doc, color)
    }

    /** 이 탭의 문서를 화면에 띄운다 */
    private fun showTab(t: DocTab) {
        if (current === t) return
        // 분할 보기에서 이미 반대쪽 칸에 떠 있는 문서면 그 칸을 고른다
        paneOf(t)?.let { if (it !== focused) { focusPane(it); return } }
        textEditor.commit()
        overview.hide()
        docView.searchHits = emptyMap()
        val leaving = current
        current?.let {
            rememberPage(it)
            it.viewState = docView.viewState()
        }
        current = t
        focused.tab = t
        // 이 문서를 보던 방식(읽기 모드·페이지 넘김 방향)으로 맞춘다
        // (발표 중에는 발표 모습 그대로)
        if (!presenting) {
            setViewMode(t.viewMode, quiet = true)
            docView.horizontal = t.horizontal
        }
        // 더는 어느 칸에도 없는 문서는 획의 화면용 모양을 버린다 (탭을 여럿 열어도 보는 문서만 쥐고 있게)
        leaving?.let { if (it !== t && panesOf(it).isEmpty()) it.ink?.releaseCaches() }
        val d = t.pdf
        val inkDoc = t.ink
        if (d != null && inkDoc != null) {
            docView.setDocument(d, inkDoc, t.viewState)
            docView.prefetchTextIfWanted()
            syncPagePanel()
            progress.visibility = View.GONE
        } else if (t.quickPdf != null && t.quickInk != null) {
            // 필기를 읽는 중: 문서만 먼저 (쓰기는 막고)
            docView.setDocument(t.quickPdf!!, t.quickInk!!, t.viewState)
            docView.inkLoading = true
            pagePanel.clear()
            progress.visibility = View.VISIBLE
        } else {
            docView.clearDocument()
            pagePanel.clear()
            pageLabel.removeCallbacks(hidePageLabel)
            pageLabel.animate().cancel()
            pageLabel.visibility = View.GONE
            progress.visibility = View.VISIBLE
        }
        updateActions()
    }

    /** 쪽 번호가 사라지게 하는 일 (넘기면 다시 미룬다) */
    private val hidePageLabel = Runnable {
        pageLabel.animate().alpha(0f).setDuration(PAGE_LABEL_FADE_MS).withEndAction {
            // 투명해진 쪽 번호가 누름(쪽 이동)을 받지 않게. 자리는 그대로 두어 아래 줄들이 흔들리지 않게
            if (pageLabel.alpha == 0f) pageLabel.visibility = View.INVISIBLE
        }.start()
    }

    /** 쪽 번호를 보이고, 넘기지 않은 채 몇 초 지나면 흐려지며 사라지게 한다 */
    private fun flashPageLabel() {
        pageLabel.removeCallbacks(hidePageLabel)
        pageLabel.animate().cancel()
        if (presenting) {
            // 발표 중: 옵션을 켰으면 쪽 번호를 내내 보이고, 아니면 청중 화면이 깔끔하도록 아예 숨긴다
            val show = prefs.getBoolean(KEY_PRESENT_PAGE, false) && current?.pdf != null
            pageLabel.visibility = if (show) View.VISIBLE else View.GONE
            pageLabel.alpha = 1f
            return
        }
        pageLabel.visibility = View.VISIBLE
        pageLabel.alpha = 1f
        pageLabel.postDelayed(hidePageLabel, PAGE_LABEL_SHOW_MS)
    }

    private fun closeTab(t: DocTab) {
        // 오답 복습 탭은 저장할 것이 없다: 채점을 반영할지만 묻고 닫는다
        if (t.review != null) {
            review.askClose(t)
            return
        }
        // 치던 글(과 포스트잇 입력)을 먼저 쪽에 넣는다: 그래야 '저장하지 않은 필기'로 잡혀 물어본다
        if (current === t) textEditor.commit()
        if (t.ink?.dirty != true) {
            removeTab(t)
            return
        }
        // 옵션 '자동으로 덮어쓰기 저장'이 켜져 있으면 묻지 않고 원본에 저장하되, 쓰는 일은 뒤에 맡기고 곧바로 닫는다
        // (못 쓰면 필기가 자동 저장본에 남는다. 맡길 수 없는 탭이면 평소처럼 묻는다)
        if (autoOverwriteOn() && saver.canAutoOverwrite(t) && saver.overwriteAndLetGo(t)) {
            removeTab(t)
            return
        }
        askSaveBeforeClose(t)
    }

    private fun askSaveBeforeClose(t: DocTab) {
        docTabs.select(docs.indexOf(t), notify = true)
        MaterialAlertDialogBuilder(this)
            .setTitle("'${t.name}'에 저장하지 않은 필기가 있습니다")
            .setMessage("저장할까요?")
            .setPositiveButton("저장") { _, _ ->
                saver.closeAfterSave = t
                saver.save(t, asNew = false)
            }
            .setNegativeButton("저장 안 함") { _, _ -> removeTab(t) }
            .setNeutralButton("취소", null)
            .show()
    }

    private fun removeTab(t: DocTab) {
        // 이 문서에서 연 복습 탭은 함께 닫는다 (채점을 반영할 곳이 없어지므로)
        docs.filter { it.review?.source === t }.forEach { removeTab(it) }
        val index = docs.indexOf(t)
        if (index < 0) return
        rememberPage(t)
        saveViewSettings(t)
        val wasCurrent = current === t
        val shownPanes = panesOf(t)
        // 같은 문서를 둘로 나눠 본 채 닫으면 다음에 열 때 나눠 보기로 시작한다
        if (t.review == null) Recents.setSplit(this, t.uri.toString(), shownPanes.size > 1)
        val pane = shownPanes.firstOrNull { it === focused } ?: shownPanes.firstOrNull()
        // 같은 문서를 두 칸에 띄운 채 닫으면 둘째 칸이 보던 자리를, 아니면 앞서 나눠 보기를 끌 때 적어 둔 자리를 남긴다
        rememberSplitPosition(t, if (shownPanes.size > 1) shownPanes.last().view.viewState() else t.splitViewState)
        if (wasCurrent) {
            overview.hide()
            current = null
            pagePanel.clear()
        }
        for (p in shownPanes) {
            p.view.clearDocument()
            p.tab = null
        }
        docs.removeAt(index)
        // 저장했거나 '저장 안 함'으로 닫았으니 자동 저장본은 더 필요 없다 (열다 만 복구 탭은 남겨 둔다)
        // (뒤에서 원본에 덮어쓰는 중인 탭은 다 쓴 뒤에 지운다: 실패하면 이 자동 저장본에서 복구해야 하므로)
        if (t.ink != null && t.review == null && !saver.isLetGo(t)) autoSaver.discard(t)
        t.review?.let { review.release(it) }
        t.search?.cancel()
        t.prewarm?.cancel()
        t.handwriting?.onProgress = null
        openTabs = docs.size
        openUris = docs.mapTo(HashSet()) { it.uri.toString() }
        updateAddButton()
        docTabs.removeTab(index)
        t.pdf?.close()
        t.quickPdf?.close()
        t.quickPdf = null
        if (docs.isEmpty()) {
            // 마지막 탭을 닫으면 뷰어를 닫고 탐색기로 (열어 둔 '새 탭'도 함께 끝난다)
            newTabOpen = false
            tabSnapshot = emptyList()
            if (fromBrowser) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            finish()
            return
        }
        // 떠 있던 칸은 옆 탭으로 채우고(보고 있던 칸이면 그 탭을 고른다), 채울 탭이 없으면 분할 보기를 끝낸다. 뒤에 있던 탭을 닫았으면 그대로
        if (pane != null && shownPanes.size > 1) {
            // 같은 문서를 두 칸에 띄웠던 탭이면 칸을 하나로 합치고 옆 탭으로 채운다
            if (split) endSplit(keep = panes[0])
            docs.getOrNull(index.coerceAtMost(docs.lastIndex))?.let { docTabs.select(docs.indexOf(it), notify = true) }
        } else if (pane != null) {
            val hidden = docs.filter { d -> paneOf(d) == null }
            val next = hidden.firstOrNull { docs.indexOf(it) >= index } ?: hidden.lastOrNull()
            when {
                next == null -> if (split) endSplit(keep = panes.first { it !== pane })
                pane === focused -> docTabs.select(docs.indexOf(next), notify = true)
                else -> showIn(pane, next)
            }
        }
    }

    /** ＋ 버튼: 탐색기를 '새 탭에 열 문서 고르기'로 띄운다 */
    private fun pickAnotherDocument() {
        if (docs.size >= MAX_TABS) {
            Toast.makeText(this, "문서는 ${MAX_TABS}개까지 열 수 있습니다. 탭을 하나 닫아 주세요.", Toast.LENGTH_LONG).show()
            return
        }
        fromBrowser = true
        // 탭 줄 맨 뒤에 '새 탭'을 붙이고, 그 아래 화면으로 탐색기를 띄운다 (탐색기도 같은 탭 줄을 위에 그린다)
        newTabOpen = true
        syncNewTab()
        docTabs.select(docs.size)
        publishTabs()
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra(MainActivity.EXTRA_PICK, true),
            noAnimation(this)
        )
    }

    /** 뒤로 가기(← 버튼·시스템 뒤로): 지금 보고 있는 탭을 닫는다. 마지막 탭이면 탐색기로 */
    private fun goBack() {
        // 쪽 선택·글자 찾기·쪽 한눈에 보기부터 하나씩 끝낸다
        if (overview.back() || pagePanel.back()) return
        if (fullscreen) {
            setFullscreen(false)
            return
        }
        val t = current
        if (t == null) finish() else closeTab(t)
    }

    /** 탭이 가득 차면 ＋를 회색으로 */
    private fun updateAddButton() {
        val canAdd = docs.size < MAX_TABS
        docTabs.setAddEnabled(canAdd, if (canAdd) "다른 문서 열기" else "문서는 ${MAX_TABS}개까지 열 수 있습니다")
    }

    /** 뷰어가 앱의 첫 화면으로 열린 경우(다른 앱에서 새 창으로 열기 등), 닫을 때 파일 탐색기로 돌아간다 */
    override fun finish() {
        if (isTaskRoot) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        super.finish()
    }

    // ================= 열기 =================

    private fun load(t: DocTab) {
        val uri = t.uri
        lifecycleScope.launch {
            val perf = Perf("열기")
            try {
                // 방금 닫은 같은 문서를 뒤에서 아직 저장하고 있으면 끝나기를 기다린다 (옛 내용을 열지 않게)
                DocSaver.awaitPending(uri)
                perf.step("저장끝기다림")
                val draftFile = t.draftFile
                val name = if (draftFile != null || t.review != null) t.name
                else withContext(Dispatchers.IO) { FileUtil.displayName(this@ViewerActivity, uri) }
                t.name = name
                updateTabTitle(t)
                perf.step("이름")
                // 지난번에 보던 쪽 (최근 목록은 파일에서 읽으니 화면 스레드 밖에서)
                val recentPage = withContext(Dispatchers.IO) { Recents.get(this@ViewerActivity, uri.toString())?.lastPage ?: 0 }
                // 내 기기 안의 PDF이고 보관본이 지금 파일과 맞으면 원본을 캐시로 복사하지 않고 보관본으로 곧바로 연다
                val early = if (draftFile == null && t.review == null) withContext(Dispatchers.IO) { earlyHit(t, name) } else null
                if (early != null) {
                    perf.step("보관본")
                    t.type = DocType.PDF
                    updateTabTitle(t)
                    openPdf(t, null, recentPage, early, perf = perf)
                    return@launch
                }
                // 보관본이 없는 큰 PDF는 복사하는 동안 원본을 먼저 보여 준다 (복사·필기 확인에 1초 안팎 걸린다)
                val quickShown = draftFile == null && t.review == null && withContext(Dispatchers.IO) { quickCandidate(t, name) }?.let {
                    showQuick(t, it, recentPage, "문서를 준비하는 중입니다. 잠시 뒤에 필기할 수 있습니다.")
                } == true
                perf.step("먼저보기 $quickShown")
                val sniffer = InkSniffer()
                val file = withContext(Dispatchers.IO) {
                    // 다른 탭이 쓰고 있을 수 있으므로 오래된 캐시 정리는 첫 탭에서만
                    if (docs.size == 1) FileUtil.cleanOld(this@ViewerActivity)
                    if (draftFile != null) FileUtil.tempFile(this@ViewerActivity, "draft", "pdf").also { (t.draftBase ?: draftFile).copyTo(it, overwrite = true) }
                    else FileUtil.copyToCache(this@ViewerActivity, uri, name, sniffer)
                }
                perf.step("복사 ${file.length() shr 10}KB")
                if (t !in docs) return@launch
                if (draftFile != null) {  // 자동 저장본은 이미 PDF
                    openPdf(t, file, recentPage, null, quickShown, perf = perf)
                    return@launch
                }
                t.type = withContext(Dispatchers.IO) { FileUtil.detect(name, contentResolver.getType(uri), file) }
                updateTabTitle(t)  // 탭 아이콘 색 (PDF 빨강, 한글 파랑 …)
                perf.step("형식")
                when (t.type) {
                    // 복사하면서 필기가 든 PDF인지 이미 알아냈다
                    DocType.PDF -> openPdf(t, file, recentPage, null, quickShown, sniffer.found, perf)
                    DocType.UNKNOWN -> fail(t, "지원하지 않는 파일 형식입니다.\n(PDF, 한글, 워드, 파워포인트, 글(txt), 그림 파일을 열 수 있습니다)")
                    else -> {
                        val pdf = convert(file, t.type, name)
                        perf.step("변환")
                        openPdf(t, pdf, recentPage, null, perf = perf)
                    }
                }
            } catch (e: SecurityException) {
                fail(t, "파일을 열 권한이 없거나, 암호가 걸린 PDF입니다.")
            } catch (e: Exception) {
                fail(t, "파일을 열지 못했습니다.\n${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** 복사하기 전에 원본 그대로 먼저 보여 줄 만한 문서인가: 내 기기 안의 큰 PDF (아니면 null) */
    private fun quickCandidate(t: DocTab, name: String): File? {
        if (t.uri.scheme != "file" || DocType.ofName(name) != DocType.PDF) return null
        return t.uri.path?.let(::File)?.takeIf { it.isFile && it.length() >= DEFER_INK_BYTES }
    }

    /** 문서 파일(내 기기 안의 PDF)을 이 앱이 보관해 둔 필기·화면용 PDF가 지금 파일과 맞으면 그것 (아니면 null) */
    private fun earlyHit(t: DocTab, name: String): InkCache.Hit? {
        if (t.uri.scheme != "file" || DocType.ofName(name) != DocType.PDF) return null
        val origin = t.uri.path?.let(::File)?.takeIf { it.isFile } ?: return null
        return InkCache.load(this, origin)
    }

    /** 한글·워드·파워포인트·글·그림 → PDF (기기 안에서 변환) */
    private suspend fun convert(file: File, type: DocType, name: String): File = withContext(Dispatchers.Default) {
        DocConvert.toPdf(this@ViewerActivity, file, type, name)
    }

    /**
     * [file]을 PDF 문서로 연다. [early]는 [load]가 미리 꺼낸 보관본으로, 있으면 원본 파일([file]은 null)을 읽지 않고 보관본으로 연다
     */
    private suspend fun openPdf(
        t: DocTab, file: File?, recentPage: Int, early: InkCache.Hit? = null, quickShown: Boolean = false,
        /** 복사하면서 [file]에 필기가 들어 있는지 이미 알아냈으면 그 답 (모르면 null: 파일을 훑어 알아낸다) */
        knownInk: Boolean? = null, perf: Perf = Perf("열기"),
    ) {
        if (file != null) t.sourcePdf = file
        // 이 앱으로 저장한 필기가 있으면 꺼내서 편집 가능한 상태로 만든다
        val marks = HashSet<Int>()
        val wrongs = HashMap<Int, String>()
        val inkDraft = if (t.draftBase != null) t.draftFile else null  // 가벼운 자동 저장본: 필기는 이 파일에서, 문서는 file에서
        // 문서 파일(내 기기 안의 PDF)이 지난번에 보관해 둔 그대로면 PDF를 PDFBox로 다시 읽지 않고 보관본을 쓴다 (큰 PDF는 수 초 걸린다)
        val (origin, hit, defer) = withContext(Dispatchers.IO) {
            val origin = if (inkDraft == null && t.draftBase == null && t.type == DocType.PDF && t.review == null && t.uri.scheme == "file")
                t.uri.path?.let(::File)?.takeIf { it.isFile } else null
            val hit = early ?: origin?.let { InkCache.load(this@ViewerActivity, it) }
            // 보관본이 없는 큰 PDF에 필기가 들어 있으면 필기를 읽는 데 오래 걸리니 문서부터 보여 준다
            val defer = hit == null && file != null && inkDraft == null && t.draftBase == null && t.review == null && t.type == DocType.PDF &&
                file.length() >= DEFER_INK_BYTES && (knownInk ?: PdfInk.containsInk(file))
            Triple(origin, hit, defer)
        }
        perf.step("보관본확인 ${if (hit != null) "맞음" else "없음"}")
        val quick = quickShown || (defer && file != null && showQuick(t, file, recentPage, "필기를 불러오는 중입니다. 다 읽을 때까지는 보기만 됩니다."))
        if (t !in docs) return
        val (renderFile, strokes) = withContext(Dispatchers.IO) {
            val clean: File
            val found: List<List<Stroke>>?
            if (hit != null) {
                // 보관본의 화면용 PDF는 고치지도 지우지도 않는 파일이라 복사하지 않고 그대로 쓴다
                clean = hit.clean
                marks.addAll(hit.marks)
                wrongs.putAll(hit.wrongs)
                found = hit.strokes
            } else if (file != null && (knownInk ?: PdfInk.containsInk(file))) {
                clean = FileUtil.tempFile(this@ViewerActivity, "clean", "pdf")
                found = PdfInk.extract(file, clean, if (inkDraft == null) marks else null, if (inkDraft == null) wrongs else null)
                // 다음에는 빨리 열리도록 보관해 둔다
                if (origin != null) InkCache.store(this@ViewerActivity, origin, clean, found, marks, wrongs)
            } else {
                clean = file!!
                found = null
            }
            if (inkDraft == null) return@withContext clean to found
            // 문서 사본에 예전에 저장한 필기가 있어도 자동 저장한 필기가 그 뒤의 것이니 그것만 쓴다
            val scratch = FileUtil.tempFile(this@ViewerActivity, "ink", "pdf")
            try {
                clean to PdfInk.extract(inkDraft, scratch, marks, wrongs)
            } finally {
                scratch.delete()
            }
        }
        perf.step("필기읽기")
        t.renderPdf = renderFile
        // 보관본으로 열면 원본 파일은 읽지 않았으니 화면용 PDF를 원본 자리에도 쓴다 (고치지 않는 파일이라 하나를 같이 써도 된다)
        if (hit != null) t.sourcePdf = renderFile
        // 보던 쪽 근처만 읽고 먼저 연다 (큰 PDF는 모든 쪽의 크기를 읽는 데만 오래 걸린다. 나머지는 뒤에서)
        // 먼저 보여 준 문서가 있으면 지금 보는 쪽 근처부터, 그 문서에서 이미 읽은 쪽 크기는 다시 읽지 않는다
        val focus = if (quick) paneOf(t)?.view?.currentPage()?.coerceAtLeast(0) ?: 0 else openFocusPage(t, recentPage)
        val d = PdfDoc.open(renderFile, t.quickPdf?.knownSizes(), focus)
        perf.step("PdfDoc열기")
        if (t !in docs) {
            // 읽는 사이 탭이 닫힘
            d.close()
            return
        }
        val inkDoc = InkDocument(d.pageCount)
        strokes?.let { inkDoc.load(it, marks) }
        inkDoc.loadWrongs(wrongs)
        // 복습한 적 있는 오답은 머리줄에 복습 상태가 보이도록 다시 그린다 (복습 기능 전에 만든 머리줄에는 없다). 저장할 변경으로는 치지 않는다
        for ((_, e) in inkDoc.allWrongs()) if (e.stage > 0) inkDoc.rebuildWrongStrokes(e, notify = false)
        // 탐색기의 '오늘 복습 N개'가 이 문서의 일정을 알도록 색인에 요약해 둔다
        if (t.review == null) ReviewIndexStore.updateLater(this, t.uri.toString(), t.name, inkDoc.allWrongs().map { it.second })
        // 복습용 문서: 쪽마다 문제 그림을 넣는다 (저장하지 않은 필기로 치지 않는다)
        t.review?.populate(inkDoc)
        // 자동 저장본에서 열었으면 아직 저장하지 않은 필기로 (탭에 디스켓 표시, 닫을 때 저장 여부를 묻는다)
        if (t.draftFile != null) {
            t.draftFile = null
            t.draftBase = null
            inkDoc.restoreDirty()
        }
        t.handwriting = HandwritingIndex(
            lifecycleScope, MlKitInkRecognizer, inkDoc,
            File(HandwritingIndex.dir(this), drafts.idOf(t.uri.toString()) + ".txt"),
        ).also { hw -> hw.onNeedsData = { askHandwritingData(hw, auto = true) } }
        inkDoc.onChanged = {
            for (p in panesOf(t)) {
                p.view.refreshMargin()
                // 같은 문서를 띄운 다른 칸이 잡고 있던 선택은 이 변경으로 낡았을 수 있어 거둔다
                if (p !== focused) p.view.clearSelection()
                p.view.invalidate()
            }
            if (current === t) {
                updateActions()
                pagePanel.inkChanged()
                overview.inkChanged()
            }
            updateTabTitle(t)
            autoSaver.onInkChanged(t)
            t.handwriting?.inkChanged()
        }
        inkDoc.swapPages = { files, apply -> restorePageFiles(t, files as PageFiles, apply) }
        inkDoc.jumpTo = { spot -> paneOf(t)?.view?.let { v -> (spot as Spot).let { v.scrollToPageY(it.page, it.y) } } }
        t.pdf = d
        t.ink = inkDoc
        updateTabTitle(t)  // 복구한 필기면 디스켓 표시
        // 먼저 보여 준 문서에서 넘어올 때는 보던 자리 그대로, 새 쪽 그림이 나올 때까지 먼저 보여 준 그림을 둔다 (하얗게 번쩍이지 않게)
        // 자리는 스크롤 위치가 아니라 쪽으로 넘긴다 (쪽 크기 어림이 두 문서에서 다르면 같은 스크롤 위치가 다른 쪽이 된다)
        for (p in panesOf(t)) {
            p.view.setDocument(
                d, inkDoc, (if (quick) p.view.viewState() else null) ?: sharedState(p, t), keepPicture = quick,
                spot = if (quick) p.view.topSpot() else null,
            )
        }
        if (quick) {
            t.quickPdf?.close()
            t.quickPdf = null
            t.quickInk = null
        } else resumeLastPage(t, d.pageCount)
        if (current === t) {
            syncPagePanel()
            progress.visibility = View.GONE
            updateActions()
        }
        if (t.startReviewOnLoad) {
            t.startReviewOnLoad = false
            if (current === t) docView.post { wrong.reviewDue() }
        }
        // 탐색기 옵션 '발표 모드로 열기': 다 열리면 바로 발표 (그사이 다른 탭으로 갔으면 하지 않는다)
        if (t.presentOnLoad) {
            t.presentOnLoad = false
            if (current === t) docView.post { if (current === t && t.ink != null) startPresentation() }
        }
        // 지난번에 둘로 나눠 본 채 닫은 문서: 첫 칸은 보던 쪽, 둘째 칸은 둘째 칸이 보던 자리로 다시 나눠 본다
        if (t.splitOnLoad) {
            t.splitOnLoad = false
            if (current === t && !split) docView.post { if (current === t && !split && !presenting && t.ink != null) beginSplit(t) }
        }
        perf.step("화면에올림")
        perf.done("쪽=${d.pageCount} 획=${inkDoc.pages.sumOf { it.size }}")
        // 한가할 때 저장 준비를 해 두어 처음 저장도 빠르게
        saver.prewarm(t)
    }

    /** 처음 열 때 보여 줄 쪽 (탭에 보던 자리가 있거나 복습 문서면 첫 쪽 근처, 아니면 지난번에 보던 쪽 [recent]) */
    private fun openFocusPage(t: DocTab, recent: Int): Int =
        if (t.viewState != null || t.review != null) 0 else recent

    /**
     * 필기가 든 큰 PDF를 처음 열 때, 필기를 읽는 동안 [file] 그대로를 먼저 보여 준다 (쓰기는 막고 보기만).
     * 못 열면 false: 예전처럼 필기를 다 읽은 뒤에 연다
     */
    private suspend fun showQuick(t: DocTab, file: File, recentPage: Int, notice: String): Boolean {
        val d = try {
            PdfDoc.open(file, focusPage = openFocusPage(t, recentPage))
        } catch (e: Exception) {
            return false
        }
        if (t !in docs) {
            d.close()
            return true
        }
        val blank = InkDocument(d.pageCount)
        t.quickPdf = d
        t.quickInk = blank
        for (p in panesOf(t)) {
            p.view.setDocument(d, blank, sharedState(p, t))
            p.view.inkLoading = true
        }
        resumeLastPage(t, d.pageCount)
        if (current === t) Toast.makeText(this, notice, Toast.LENGTH_LONG).show()
        return true
    }

    /**
     * 보던 자리를 최근 목록에 적어 둔다 (다음에 열면 거기서 이어 본다). 복습 문서·아직 안 열린 문서·떠 있지 않은 탭은 건너뛴다.
     * 다시 열 때 화면 맨 위에 놓으므로 적는 것도 화면 맨 위에 걸친 쪽이다 (가운데 쪽을 적으면 쪽이 작게 보이는 문서는 열 때마다 밀린다)
     */
    private fun rememberPage(t: DocTab) {
        if (t.review != null || t.pdf == null) return
        val (page, y) = paneOf(t)?.view?.topSpot() ?: return
        if (page >= 0) Recents.setLastPage(this, t.uri.toString(), page, y)
    }

    /** 지난번에 보던 쪽에서 이어 본다 (이 탭을 이미 보던 자리가 있으면 그대로). 알림의 '처음부터'로 첫 쪽으로 돌아갈 수 있다 */
    private fun resumeLastPage(t: DocTab, pageCount: Int) {
        if (t.viewState != null || t.review != null) return
        val item = Recents.get(this, t.uri.toString()) ?: return
        val page = item.lastPage
        if (page <= 0 || page >= pageCount) return
        for (p in panesOf(t)) p.view.doOnLayout { p.view.scrollToPageY(page, item.lastY) }
        if (current === t) Notice.show(this, "${page + 1}쪽에서 이어서 봅니다.", "처음부터") { paneOf(t)?.view?.scrollToPage(0) }
    }

    private fun fail(t: DocTab, msg: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(t.name)
            .setMessage(msg)
            .setPositiveButton("확인", null)
            .setOnDismissListener { removeTab(t) }
            .show()
    }

    // ================= 메뉴 =================

    // 탭 줄 오른쪽의 실행 취소 · 다시 실행 · 저장 · ⋮ 버튼

    private fun setupActions() {
        // 보기 메뉴가 생기기 전에 고른 상단 툴바 설정은 보기 단추들을 메뉴로 옮긴다 (처음 값은 hiddenActions()가 알려 준다)
        if (!prefs.getBoolean("viewMenu", false)) {
            val edit = prefs.edit().putBoolean("viewMenu", true)
            if (prefs.contains("hiddenActions")) edit.putString("hiddenActions", (hiddenActions() + VIEW_ACTION_KEYS).joinToString(","))
            edit.apply()
        }
        viewMenuButton = findViewById(R.id.actionView)
        viewMenuButton.setOnClickListener { showViewMenu(it) }
        // 쪽을 넣고 빼는 중에는 기다린다 (PDF를 다 만든 뒤에야 기록이 생기므로)
        undoButton.setOnClickListener { if (current?.pagesBusy == false) { textEditor.commit(); docView.clearSelection(); ink?.undo() } }
        toolUndoButton.setOnClickListener { undoButton.performClick() }
        redoButton.setOnClickListener { if (current?.pagesBusy == false) { textEditor.commit(); docView.clearSelection(); ink?.redo() } }
        // 저장 단추: 바로 덮어쓰기 저장 (다른 이름으로 저장·이미지로 저장은 ⋮ 메뉴의 '저장' 안)
        saveButton.setOnClickListener { current?.let { saver.save(it, asNew = false) } }
        overview = PagePanel(findViewById(R.id.overviewPanel), lifecycleScope, overview = true, host = pageHost(true))
        overviewButton.setOnClickListener { toggleOverview() }
        insertButton.setOnClickListener { showInsertMenu(it) }
        wrongButton.setOnClickListener { showWrongMenu(it) }
        findViewById<View>(R.id.actionMore).setOnClickListener { showMoreMenu(it) }

        pagePanel = PagePanel(findViewById(R.id.pagePanel), lifecycleScope, overview = false, host = pageHost(false))
        pagesButton = findViewById(R.id.actionPages)
        pagesButton.setOnClickListener {
            val open = !pagePanel.isShowing
            if (open) overview.hide()
            prefs.edit().putBoolean("pagePanel", open).apply()
            syncPagePanel()
        }
        splitButton = findViewById(R.id.actionSplit)
        splitButton.setOnClickListener { onSplitClicked() }
        twoPageButton = findViewById(R.id.actionTwoPage)
        for (p in panes) p.view.twoPage = prefs.getBoolean("twoPage", false)
        for (p in panes) p.view.horizontal = prefs.getBoolean("horizontalFlow", false)
        twoPageButton.setOnClickListener {
            val on = !docView.twoPage
            prefs.edit().putBoolean("twoPage", on).apply()
            textEditor.commit()
            for (p in panes) p.view.twoPage = on
            updateActions()
            if (on && docView.width <= docView.height) toast("가로 화면에서 두 쪽씩 나란히 보입니다.")
        }
        readModeButton = findViewById(R.id.actionReadMode)
        readModeButton.setOnClickListener { setViewMode(viewMode.next) }
        fullscreenButton = findViewById(R.id.actionFullscreen)
        fullscreenButton.setOnClickListener { setFullscreen(true) }
        exitFullscreenButton = findViewById(R.id.exitFullscreen)
        exitFullscreenButton.setOnClickListener { setFullscreen(false) }
        presentToolsButton = findViewById(R.id.presentTools)
        presentToolsButton.setOnClickListener { togglePresentTools() }
        updateActions()
    }

    /**
     * 플로팅 툴바: 상단·하단 툴바까지 손이 닿지 않을 때 문서 위에 띄우는 작은 툴바 (보기 메뉴에서 켜고 끈다).
     * 단추마다 원래 단추를 그대로 쓴다: 아이콘·켜짐은 원래 단추를 비추고, 메뉴·펼침 창은 플로팅 툴바 단추 옆에 연다
     */
    private fun setupFloatingToolbar() {
        val tool = FloatingToolbar.Group.TOOL
        val top = FloatingToolbar.Group.TOP
        fun item(key: String, label: String, group: FloatingToolbar.Group, source: () -> View?, click: (View) -> Unit) =
            FloatingToolbar.Item(key, label, group, source, click)
        val toolItems = tools.toolNames.map { (t, name) ->
            item(t.name, name, tool, { tools.toolButtons[t] }) { a -> tools.clickTool(t, a) }
        } + item("RULER", "자", tool, { tools.rulerView }) { a -> tools.clickRuler(a) }
        val topItems = listOf(
            item(FloatBarMath.UNDO, "실행 취소", top, { undoButton }) { undoButton.performClick() },
            item("redo", "다시 실행", top, { redoButton }) { redoButton.performClick() },
            item("save", "저장", top, { saveButton }) { saveButton.performClick() },
            item("insert", "삽입", top, { insertButton }) { a -> if (insertButton.isEnabled) showInsertMenu(a) },
            item("wrong", "스크랩", top, { wrongButton }) { a -> if (wrongButton.isEnabled) showWrongMenu(a) },
            item("view", "보기", top, { viewMenuButton }) { a -> showViewMenu(a) },
            item("twoPage", "양쪽 보기", top, { twoPageButton }) { twoPageButton.performClick() },
            item("split", "분할 보기", top, { splitButton }) { a -> onSplitClicked(a) },
            item("pages", "페이지 관리", top, { pagesButton }) { pagesButton.performClick() },
            item("overview", "쪽 한눈에 보기", top, { overviewButton }) { if (overviewButton.isEnabled) overviewButton.performClick() },
            item("readMode", "읽기 모드", top, { readModeButton }) { readModeButton.performClick() },
            item("fullscreen", "전체 화면", top, { fullscreenButton }) { fullscreenButton.performClick() },
            item("more", "더 보기", top, { findViewById(R.id.actionMore) }) { a -> showMoreMenu(a) },
        )
        floating = FloatingToolbar(
            this, prefs, findViewById(R.id.docFrame), { splitHost }, toolItems + topItems,
            iconScale = { tools.toolIconScale() }, currentToolKey = { docView.tool.name },
        )
        tools.onToolSelected = { floating.onToolSelected(it.name) }
        tools.onIconsChanged = { floating.invalidateIcons() }
        tools.onIconScaleChanged = { floating.rebuild() }
        for (p in panes) p.view.onDrawn = floating::onDocDrawn
        floating.setup()
    }

    /** 지금 탭의 상태에 맞춰 버튼을 켜고 끈다 (예전 invalidateOptionsMenu 자리) */
    private fun updateActions() {
        applyActionVisibility()
        applyTopIconSize()
        val inkDoc = ink
        undoButton.setEnabledAlpha(inkDoc?.canUndo == true)
        toolUndoButton.setEnabledAlpha(inkDoc?.canUndo == true)
        redoButton.setEnabledAlpha(inkDoc?.canRedo == true)
        saveButton.setEnabledAlpha(inkDoc != null && current?.review == null)
        overviewButton.setEnabledAlpha(inkDoc != null)
        overviewButton.setActive(overview.isShowing)
        insertButton.setEnabledAlpha(inkDoc != null)
        wrongButton.setEnabledAlpha(inkDoc != null)
        pagesButton.setActive(pagePanel.isShowing)
        twoPageButton.setActive(docView.twoPage)
        splitButton.setActive(split)
        readModeButton.setActive(readMode)
        // 보기 메뉴 단추는 분할·한눈에 보기·읽기 모드처럼 잠깐 켜 두는 보기가 켜져 있을 때만 바탕에 동그라미
        viewMenuButton.setActive(split || overview.isShowing || readMode)
        // 쓸 수 있으면 책에 펜, 읽기면 책에 눈, 필기를 숨긴 읽기면 책에 줄 그은 눈
        readModeButton.setImageResource(
            when (viewMode) {
                ViewMode.WRITE -> R.drawable.ic_write_mode
                ViewMode.READ -> R.drawable.ic_read_mode
                ViewMode.READ_HIDDEN -> R.drawable.ic_read_hidden
            }
        )
        readModeButton.contentDescription = readModeLabel
        readModeButton.tooltipText = readModeLabel
        review.sync()
    }

    /** 읽기 모드 단추가 다음에 하는 일 (누를 때마다 쓰기 → 읽기 → 필기 숨김 → 쓰기) */
    private val readModeLabel: String
        get() = when (viewMode) {
            ViewMode.WRITE -> "읽기 모드 (필기 보임)"
            ViewMode.READ -> "필기 숨기기"
            ViewMode.READ_HIDDEN -> "읽기 모드 끝내기"
        }

    /**
     * 보기 ▾: 화면을 어떻게 보여 줄지 고르는 메뉴.
     * 켜져 있는 줄은 연한 파란 바탕 + 왼쪽 굵은 파란 막대 + 파란 굵은 글자·아이콘 (탭 줄 단추의 켜짐 표시와 같은 active_stroke)
     */
    private fun showViewMenu(anchor: View) {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val accent = androidx.core.content.ContextCompat.getColor(this, R.color.active_stroke)
        val textColor = com.google.android.material.color.MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorOnSurface)
        val iconColor = com.google.android.material.color.MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorOnSurfaceVariant)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14 * d
                setColor(com.google.android.material.color.MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorSurfaceContainerHigh))
            }
            clipToOutline = true
        }
        val popup = android.widget.PopupWindow(box, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, true)
        popup.elevation = 8 * d
        fun add(label: String, icon: Int, on: Boolean = false, enabled: Boolean = true, act: () -> Unit) {
            val row = FrameLayout(this).apply {
                minimumWidth = dp(220)
                if (on) setBackgroundColor(Color.argb(0x24, Color.red(accent), Color.green(accent), Color.blue(accent)))
                foreground = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { a ->
                    a.getDrawable(0).also { a.recycle() }
                }
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.4f
                isSelected = on
                contentDescription = if (on) "$label, 켜짐" else label
            }
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(18), 0, dp(18), 0)
            }
            content.addView(
                android.widget.ImageView(this).apply {
                    setImageResource(icon)
                    setColorFilter(if (on) accent else iconColor)
                },
                LinearLayout.LayoutParams(dp(22), dp(22)),
            )
            content.addView(
                TextView(this).apply {
                    text = label
                    textSize = 15f
                    setTextColor(if (on) accent else textColor)
                    if (on) typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(14) },
            )
            row.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(48)))
            // 막대 높이는 줄 높이로 못박는다: MATCH_PARENT면 빈 View가 남은 높이를 다 차지해 켜진 줄이 화면 끝까지 늘어난다
            if (on) row.addView(View(this).apply { setBackgroundColor(accent) }, FrameLayout.LayoutParams(dp(4), dp(48)))
            if (enabled) row.setOnClickListener {
                popup.dismiss()
                act()
            }
            box.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        add("양쪽 보기", R.drawable.ic_two_page, docView.twoPage) { twoPageButton.performClick() }
        add("분할 보기", R.drawable.ic_split_view, split) { onSplitClicked(anchor) }
        add("페이지 관리", R.drawable.ic_page_panel, pagePanel.isShowing) { pagesButton.performClick() }
        add("쪽 한눈에 보기", R.drawable.ic_grid_view, overview.isShowing, ink != null) { toggleOverview() }
        add(
            readModeLabel,
            when (viewMode) {
                ViewMode.WRITE -> R.drawable.ic_write_mode
                ViewMode.READ -> R.drawable.ic_read_mode
                ViewMode.READ_HIDDEN -> R.drawable.ic_read_hidden
            },
            readMode,
        ) { setViewMode(viewMode.next) }
        add("전체 화면", R.drawable.ic_fullscreen) { setFullscreen(true) }
        add("발표 시작", R.drawable.ic_present, enabled = ink != null) { startPresentation() }
        add("플로팅 툴바", R.drawable.ic_floating_toolbar, floating.isShown) { floating.setShown(!floating.isShown) }
        popup.showAsDropDown(anchor, 0, 0, android.view.Gravity.END)
    }

    /** 켜진 보기 단추는 둥근 하늘색 바탕과 파란 아이콘으로 표시한다 (drawable/bg_action · color/icon_tint) */
    private fun ImageButton.setActive(on: Boolean) {
        isSelected = on
    }

    // ================= 페이지 관리 · 읽기 모드 · 전체 화면 =================

    /** 페이지 관리 창·쪽 한눈에 보기가 하는 일 */
    private fun pageHost(isOverview: Boolean) = object : PagePanel.Host {
        override fun pick(page: Int, hit: RectF?, query: String?) {
            if (hit != null) docView.scrollToPoint(page, hit.centerX(), hit.top) else docView.scrollToPage(page)
            if (!isOverview) return
            overview.hide()
            // 쪽 한눈에 보기에서 찾던 말은 페이지 관리 창에서 이어서 (다른 찾은 쪽으로 바로 갈 수 있게)
            if (query != null && !fullscreen) {
                prefs.edit().putBoolean("pagePanel", true).apply()
                syncPagePanel()
                pagePanel.openSearch(query)
            }
        }
        override fun menu(page: Int, anchor: View) = showPageMenu(page, anchor, isOverview)
        override fun reorder(order: List<Int>) = reorderPages(order)
        override fun deletePages(pages: List<Int>, onDone: () -> Unit) {
            current?.let { deletePageList(it, pages, onDone) }
        }
        override fun rotatePages(pages: List<Int>) {
            current?.let { rotatePages(it, pages) }
        }
        override fun flipPages(pages: List<Int>, horizontal: Boolean) {
            current?.let { flipPages(it, pages, horizontal) }
        }
        override fun savePages(pages: List<Int>, asPdf: Boolean) {
            val t = current ?: return
            if (asPdf) savePageFile(t, pages) else saver.exportImages(t, pages)
        }
        override fun search() = currentSearch()
        override fun downloadHandwriting() {
            current?.handwriting?.let { askHandwritingData(it, auto = false) }
        }
        override fun showHits(hits: Map<Int, List<RectF>>) {
            docView.searchHits = hits
        }
        // 쪽 한눈에 보기는 제목을 고르면 닫고 그 제목으로 간다
        override fun showOutline() = showOutline(onJump = { if (isOverview) overview.hide() })
        override fun closed() = updateActions()
    }

    /** 필기 검색에 쓸 한국어 필기 데이터를 받을지 묻는다. [auto]면 (찾기를 열었을 때 저절로) 한 번만 */
    private fun askHandwritingData(hw: HandwritingIndex, auto: Boolean) {
        if (auto) {
            if (handwritingAsked) return
            handwritingAsked = true
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("필기 검색")
            .setMessage(
                "손으로 쓴 글을 찾으려면 한국어·영어 필기 인식 데이터(약 50MB)를 한 번 내려받아야 합니다 (Wi-Fi 권장).\n" +
                    "받은 뒤에는 인터넷 없이 기기 안에서만 필기를 읽습니다."
            )
            .setPositiveButton("받기") { _, _ ->
                toast("필기 데이터를 받는 중입니다…")
                lifecycleScope.launch {
                    if (hw.downloadData()) toast("받았습니다. 필기를 읽는 중입니다.")
                    else toast("받지 못했습니다. 인터넷 연결을 확인해 주세요.")
                }
            }
            .setNegativeButton("나중에", null)
            .show()
    }

    /** 지금 탭의 글자 찾기. 화면용 PDF가 바뀌었으면(쪽 넣기·지우기 등) 새로 */
    private fun currentSearch(): DocSearch? = searchOf(current)

    private fun searchOf(t: DocTab?): DocSearch? {
        if (t == null) return null
        val f = t.renderPdf ?: return null
        t.search?.let { if (it.file == f) return it else it.cancel() }
        return DocSearch(f, lifecycleScope).also {
            it.handwriting = t.handwriting
            t.search = it
        }
    }

    /**
     * 글자 기반 주석이 쓰는 [pane] 문서의 [page]쪽 글자. 아직 못 읽었으면 읽기를 시작하고 null,
     * 글자를 꺼낼 수 없는 PDF면 글자 없는 쪽(보통 형광펜으로 그린다)
     */
    private fun pageTextOf(pane: ViewerPane, page: Int): PageText? {
        val s = searchOf(pane.tab) ?: return null
        s.pageText(page)?.let { return it }
        if (s.failed) return PageText("", FloatArray(0))
        s.startText(pane.view.pageTotal, page)
        return null
    }

    /** 글자 기반 주석을 고른 때부터 [pane] 문서의 글자를 [page]쪽부터 미리 읽어 둔다 (처음 끌 때 기다리지 않게) */
    private fun prefetchText(pane: ViewerPane, page: Int) {
        if (pane.view.pageTotal == 0) return
        val s = searchOf(pane.tab) ?: return
        if (!s.failed) s.startText(pane.view.pageTotal, page.coerceAtLeast(0))
    }

    /** 지금 탭의 PDF 링크. 화면용 PDF가 바뀌었으면(쪽 넣기·지우기 등) 새로 */
    private fun currentLinks(): DocLinks? {
        val t = current ?: return null
        val f = t.renderPdf ?: return null
        t.links?.let { if (it.file == f) return it }
        return DocLinks(f, lifecycleScope).also { t.links = it }
    }

    /**
     * 읽기 모드에서 누른 자리의 링크: 다른 쪽이면 바로 가고(실행 취소하면 돌아온다),
     * 웹 주소면 물어보고 브라우저로. 링크 삽입으로 단 글이 PDF 링크보다 먼저
     */
    private fun followLinkAt(page: Int, x: Float, y: Float, fromReadMode: Boolean = true) {
        docView.inkLinkAt(page, x, y)?.let { openWebLink(it); return }
        current?.ink?.wrongLinkAt(page, x, y)?.let { (p, yy) -> wrong.goToSpot(p, yy); return }
        val links = currentLinks() ?: return
        links.whenReady { l ->
            val t = current
            if (t?.links !== l || readMode != fromReadMode) return@whenReady
            val link = l.at(page, x, y) ?: return@whenReady
            val uri = link.uri
            if (uri != null) {
                openWebLink(uri)
                return@whenReady
            }
            val before = docView.topSpot()
            val to = Spot(link.page, link.y ?: 0f)
            docView.scrollToPageY(to.page, to.y)
            if (before != null) t.ink?.jumped(Spot(before.first, before.second), to)
        }
    }

    /** 'www.…'처럼 앞이 빠진 주소는 웹 주소로. 웹·메일 주소가 아니면 null */
    private fun webUri(text: String): Uri? {
        val s = text.trim()
        if (s.isEmpty()) return null
        val full = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(s)) s else "http://$s"
        val u = Uri.parse(full)
        return u.takeIf { it.scheme?.lowercase() in setOf("http", "https", "mailto") }
    }

    /** "이 주소로 이동할까요?"를 묻고 브라우저로 */
    private fun openWebLink(uri: String) {
        val parsed = webUri(uri)
        if (parsed == null) {
            toast("열 수 없는 링크입니다: $uri")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("이 주소로 이동할까요?")
            .setMessage(parsed.toString())
            .setPositiveButton("이동") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, parsed).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (e: android.content.ActivityNotFoundException) {
                    toast("이 주소를 열 수 있는 앱이 없습니다.")
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** ⋮ ▸ 뽑기: 수업 중 쓰는 뽑기 사이트를 바로 브라우저로 연다 (정해진 주소라 따로 묻지 않는다) */
    private fun openDrawLots() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DRAW_LOTS_URL)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (e: android.content.ActivityNotFoundException) {
            toast("웹 브라우저를 열 수 없습니다.")
        }
    }

    /** 페이지 관리 창을 저장된 설정대로 열거나 닫는다 (전체 화면에서는 늘 닫음) */
    private fun syncPagePanel() {
        val t = current
        val d = t?.pdf
        val inkDoc = t?.ink
        val want = prefs.getBoolean("pagePanel", false) && !fullscreen
        if (want && d != null && inkDoc != null) {
            if (pagePanel.isShowing) pagePanel.setDocument(d, inkDoc)
            else pagePanel.show(d, inkDoc, docView.currentPage().coerceAtLeast(0))
        } else if (!want) pagePanel.hide()
        updateActions()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 가로는 두 줄, 세로는 한 줄
        if (::pagePanel.isInitialized) pagePanel.fitWidth()
    }

    /** 페이지 관리 창 미리보기의 ⋮: 북마크 · 앞/뒤에 빈 쪽 넣기 · 이미지로 저장 · 쪽 지우기 */
    private fun showPageMenu(page: Int, anchor: View, inOverview: Boolean = false) {
        val t = current ?: return
        val d = t.pdf ?: return
        val inkDoc = t.ink ?: return
        if (page !in 0 until d.pageCount) return
        val popup = PopupMenu(this, anchor)
        val marked = inkDoc.isBookmarked(page)
        popup.menu.add(0, 1, 0, if (marked) "북마크 풀기" else "북마크")
            .setIcon(if (marked) R.drawable.ic_bookmark_border else R.drawable.ic_bookmark)
        val papers = Paper.entries.map { it to it.label }
        val before = popup.menu.addSubMenu(0, 2, 1, "앞에 빈 쪽 넣기")
        before.item.setIcon(R.drawable.ic_add)
        papers.forEachIndexed { i, (_, label) -> before.add(0, 20 + i, i, label) }
        val after = popup.menu.addSubMenu(0, 3, 2, "뒤에 빈 쪽 넣기")
        after.item.setIcon(R.drawable.ic_add)
        papers.forEachIndexed { i, (_, label) -> after.add(0, 30 + i, i, label) }
        popup.menu.add(0, 6, 3, "복사").setIcon(R.drawable.ic_copy)
        popup.menu.add(0, 7, 4, "잘라내기").setIcon(R.drawable.ic_cut).isEnabled = d.pageCount > 1
        // 붙여넣기는 복사·잘라낸 쪽이 있을 때만 (다른 문서 탭에서 복사한 쪽도 된다)
        val paste = popup.menu.addSubMenu(0, 8, 5, "붙여넣기")
        paste.item.setIcon(R.drawable.ic_paste)
        paste.item.isEnabled = pageClip != null
        paste.add(0, 81, 0, "앞에 붙여넣기")
        paste.add(0, 82, 1, "뒤에 붙여넣기")
        val save = popup.menu.addSubMenu(0, 4, 6, "저장")
        save.item.setIcon(R.drawable.ic_save)
        save.add(0, 41, 0, "이미지로 저장")
        save.add(0, 42, 1, "파일(PDF)로 저장")
        val share = popup.menu.addSubMenu(0, 9, 7, "공유")
        share.item.setIcon(R.drawable.ic_share)
        share.add(0, 91, 0, "이미지로 공유")
        share.add(0, 92, 1, "파일(PDF)로 공유")
        popup.menu.add(0, 5, 8, "쪽 지우기").setIcon(R.drawable.ic_delete).isEnabled = d.pageCount > 1
        // 쪽 한눈에 보기에서만: 이 쪽 뒤·앞의 쪽을 한꺼번에 (이 쪽은 남긴다)
        if (inOverview) {
            val last = d.pageCount
            popup.menu.add(0, 10, 9, if (page + 1 < last) "이 쪽 뒤 모두 지우기 (${page + 2}~${last}쪽)" else "이 쪽 뒤 모두 지우기")
                .setIcon(R.drawable.ic_delete).isEnabled = page + 1 < last
            popup.menu.add(0, 11, 10, if (page > 0) "이 쪽 앞 모두 지우기 (1~${page}쪽)" else "이 쪽 앞 모두 지우기")
                .setIcon(R.drawable.ic_delete).isEnabled = page > 0
        }
        popup.setForceShowIcon(true)
        popup.setOnMenuItemClickListener { item ->
            when (val id = item.itemId) {
                1 -> inkDoc.setBookmark(page, !marked)
                in 20 until 20 + papers.size -> insertBlankPage(papers[id - 20].first, at = page)
                in 30 until 30 + papers.size -> insertBlankPage(papers[id - 30].first, at = page + 1)
                6 -> copyPage(t, page, cut = false)
                7 -> copyPage(t, page, cut = true)
                81 -> pastePage(t, page)
                82 -> pastePage(t, page + 1)
                41 -> saver.exportImages(t, listOf(page))
                42 -> savePageFile(t, listOf(page))
                91 -> sharePage(t, page, asPdf = false)
                92 -> sharePage(t, page, asPdf = true)
                5 -> deletePages(t, page, page)
                10 -> deletePageList(t, (page + 1 until d.pageCount).toList()) {}
                11 -> deletePageList(t, (0 until page).toList()) {}
            }
            true
        }
        popup.show()
    }

    // ----- 쪽 복사 · 잘라내기 · 붙여넣기 · 옮기기 · 저장 · 공유 -----

    /** 복사하거나 잘라낸 쪽: 필기를 뺀 한 쪽짜리 PDF + 그 쪽 필기(사본) + 북마크 */
    private class PageClip(val pdf: File, val strokes: List<Stroke>, val bookmarked: Boolean)
    private var pageClip: PageClip? = null

    /** [pages] 쪽만 그 차례로 담은 PDF (이 앱 필기 주석은 뺀 것). IO 스레드에서 */
    private fun cleanPagePdf(src: File, pages: List<Int>, prefix: String): File {
        val raw = FileUtil.tempFile(this, "${prefix}_raw", "pdf")
        PdfPages.reorder(src, raw, pages)
        if (!PdfInk.containsInk(raw)) return raw
        val clean = FileUtil.tempFile(this, prefix, "pdf")
        PdfInk.extract(raw, clean)
        raw.delete()
        return clean
    }

    private fun copyPage(t: DocTab, page: Int, cut: Boolean) {
        val src = t.sourcePdf ?: return
        val inkDoc = t.ink ?: return
        if (t.pagesBusy) return
        val strokes = inkDoc.pages.getOrNull(page)?.map { it.copy() } ?: return
        val marked = inkDoc.isBookmarked(page)
        lifecycleScope.launch {
            try {
                val pdf = withContext(Dispatchers.IO) { cleanPagePdf(src, listOf(page), "clip") }
                pageClip = PageClip(pdf, strokes, marked)
                if (cut && t in docs) deletePages(t, page, page, cut = true)
                else toast("${page + 1}쪽을 복사했습니다. ⋮ → 붙여넣기로 원하는 자리에 넣을 수 있습니다.")
            } catch (e: Exception) {
                toast("쪽을 복사하지 못했습니다.")
            }
        }
    }

    /** 복사·잘라낸 쪽을 [at]번째 자리(0부터)에 넣는다 (실행 취소 가능) */
    private fun pastePage(t: DocTab, at: Int) {
        val clip = pageClip ?: return
        val inkDoc = t.ink ?: return
        val done = { undoNotice("${at + 1}쪽에 붙여넣었습니다.") }
        editPages(t, { src, out -> PdfPages.insertPdf(src, out, at, clip.pdf) }, done) { pages ->
            // 여러 번 붙여도 서로 따로 고칠 수 있게 붙일 때마다 사본
            val list = clip.strokes.mapTo(ArrayList()) { it.copy() }
            if (clip.bookmarked) inkDoc.markList(list)
            pages.add(at, list)
            at
        }
    }

    /** 쪽 순서를 [order]로 바꾼다 (새 k번째 = 원래 order[k]번째). 보던 쪽은 그대로 본다 (실행 취소 가능) */
    private fun reorderPages(order: List<Int>): Boolean {
        val t = current ?: return false
        if (t.pagesBusy || t.ink == null || t.sourcePdf == null) return false
        val viewing = docView.currentPage()
        val done = { undoNotice("쪽 순서를 바꿨습니다.") }
        editPages(t, { src, out -> PdfPages.reorder(src, out, order) }, done) { pages ->
            val old = pages.toList()
            pages.clear()
            order.mapTo(pages) { old[it] }
            order.indexOf(viewing).coerceAtLeast(0)
        }
        return true
    }

    /** 고른 쪽들을 지운다 (여러 쪽이면 묻고). 다 지울 수는 없다. 실행 취소 가능 */
    private fun deletePageList(t: DocTab, list: List<Int>, onDone: () -> Unit) {
        val d = t.pdf ?: return
        if (list.isEmpty()) return
        if (list.size >= d.pageCount) {
            toast("모든 쪽을 지울 수는 없습니다.")
            return
        }
        val go = {
            val gone = list.toSet()
            val keep = (0 until d.pageCount).filter { it !in gone }
            val done = { undoNotice("${list.size}쪽을 지웠습니다.") }
            editPages(t, { src, out -> PdfPages.reorder(src, out, keep) }, done) { pages ->
                val old = pages.toList()
                pages.clear()
                keep.mapTo(pages) { old[it] }
                list.min().coerceAtMost(pages.size - 1)
            }
            onDone()
        }
        if (list.size == 1) go()
        else MaterialAlertDialogBuilder(this)
            .setMessage("고른 ${list.size}쪽을 지울까요?\n(실행 취소로 되돌릴 수 있습니다)")
            .setPositiveButton("지우기") { _, _ -> go() }
            .setNegativeButton("취소", null)
            .show()
    }

    /**
     * 고른 쪽들을 시계 방향으로 90° 돌린다. PDF 쪽을 돌리고, 그 쪽 필기도 같이 돌린다
     * (돌린 사본으로 바꿔 넣으므로 실행 취소하면 원래 획으로 돌아간다)
     */
    private fun rotatePages(t: DocTab, list: List<Int>) {
        val d = t.pdf ?: return
        val inkDoc = t.ink ?: return
        if (list.isEmpty()) return
        val sizes = d.sizes
        val viewing = docView.currentPage()
        editPages(t, { src, out -> PdfPages.rotate(src, out, list, 90) }) { pages ->
            for (i in list) {
                // 쪽 (x, y) → 돌린 쪽 (높이 - y, x)
                val h = sizes[i].height
                val turned = pages[i].mapTo(ArrayList()) { it.copy().apply { rotate(90f, 0f, 0f); translate(h, 0f) } }
                if (inkDoc.isBookmarked(i)) inkDoc.markList(turned)
                // 고른 쪽이었으면 돌린 쪽도 골라진 채로
                pagePanel.pageReplaced(pages[i], turned)
                overview.pageReplaced(pages[i], turned)
                pages[i] = turned
            }
            viewing.coerceAtLeast(0)
        }
    }

    /**
     * 고른 쪽들을 좌우([horizontal]) 또는 상하로 뒤집는다. 필기도 같이 거울에 비추되 글·그림은 읽히게 둔다
     * (뒤집은 사본으로 바꿔 넣으므로 실행 취소하면 원래 획으로 돌아간다)
     */
    private fun flipPages(t: DocTab, list: List<Int>, horizontal: Boolean) {
        val d = t.pdf ?: return
        val inkDoc = t.ink ?: return
        if (list.isEmpty()) return
        val sizes = d.sizes
        val viewing = docView.currentPage()
        editPages(t, { src, out -> PdfPages.flip(src, out, list, horizontal) }) { pages ->
            for (i in list) {
                val extent = if (horizontal) sizes[i].width else sizes[i].height
                val flipped = pages[i].mapTo(ArrayList()) { it.copy().apply { mirror(horizontal, extent) } }
                if (inkDoc.isBookmarked(i)) inkDoc.markList(flipped)
                pagePanel.pageReplaced(pages[i], flipped)
                overview.pageReplaced(pages[i], flipped)
                pages[i] = flipped
            }
            viewing.coerceAtLeast(0)
        }
    }

    /** 고른 쪽들을 필기와 함께 한 PDF로 만든다 ([out]에). 필기는 부르는 순간의 것 */
    private suspend fun buildPagePdf(t: DocTab, list: List<Int>, out: File) {
        val src = t.sourcePdf ?: error("문서가 없습니다.")
        val inkDoc = t.ink ?: error("문서가 없습니다.")
        val strokes = list.map { inkDoc.pages.getOrNull(it)?.toList() ?: error("쪽이 없습니다.") }
        val marks = list.indices.filterTo(HashSet()) { inkDoc.isBookmarked(list[it]) }
        withContext(Dispatchers.IO) {
            val part = cleanPagePdf(src, list, "page")
            try {
                PdfInk.save(part, out, strokes, marks)
            } finally {
                part.delete()
            }
        }
    }

    /** '문서_3쪽.pdf', 여러 쪽이면 '문서_3쪽 외 2쪽.pdf' */
    private fun pageFileName(t: DocTab, list: List<Int>, ext: String): String {
        val base = FileNames.safe(FileUtil.baseName(t.name))
        val pages = if (list.size == 1) "${list[0] + 1}쪽" else "${list[0] + 1}쪽 외 ${list.size - 1}쪽"
        return "${base}_$pages.$ext"
    }

    /** '파일로 저장': 만들어 둔 한 쪽 PDF를 사용자가 고른 곳에 쓴다 */
    private var pageFileToSave: File? = null
    private val createPagePdf = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val f = pageFileToSave
        pageFileToSave = null
        if (uri == null || f == null) return@registerForActivityResult
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val out = contentResolver.openOutputStream(uri, "wt") ?: error("저장 위치를 열 수 없습니다.")
                    out.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 16) } }
                    f.delete()
                }
                if (uri.scheme == "file") uri.path?.let { MediaScannerConnection.scanFile(this@ViewerActivity, arrayOf(it), null, null) }
                toast("'${FileUtil.displayName(this@ViewerActivity, uri)}' 저장했습니다.")
            } catch (e: Exception) {
                toast("저장하지 못했습니다. ${e.message ?: ""}")
            }
        }
    }

    private fun savePageFile(t: DocTab, list: List<Int>) {
        if (list.isEmpty()) return
        lifecycleScope.launch {
            progress.visibility = View.VISIBLE
            try {
                val f = FileUtil.tempFile(this@ViewerActivity, "page_save", "pdf")
                buildPagePdf(t, list, f)
                pageFileToSave = f
                createPagePdf.launch(pageFileName(t, list, "pdf"))
            } catch (e: Exception) {
                toast("쪽을 파일로 만들지 못했습니다.")
            } finally {
                progress.visibility = View.GONE
            }
        }
    }

    /** 쪽 공유: 그림(PNG)이나 한 쪽 PDF를 앱 캐시(share/)에 만들어 다른 앱으로 보낸다 */
    private fun sharePage(t: DocTab, page: Int, asPdf: Boolean) {
        val d = t.pdf ?: return
        val inkDoc = t.ink ?: return
        lifecycleScope.launch {
            progress.visibility = View.VISIBLE
            try {
                val dir = File(cacheDir, "share").apply { deleteRecursively(); mkdirs() }
                val file = File(dir, pageFileName(t, listOf(page), if (asPdf) "pdf" else "png"))
                if (asPdf) buildPagePdf(t, listOf(page), file)
                else {
                    val bmp = saver.pageBitmap(d, inkDoc, page)
                    withContext(Dispatchers.IO) { file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    bmp.recycle()
                }
                val uri = androidx.core.content.FileProvider.getUriForFile(this@ViewerActivity, "$packageName.files", file)
                val send = Intent(Intent.ACTION_SEND)
                    .setType(if (asPdf) "application/pdf" else "image/png")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, "${page + 1}쪽 공유"))
            } catch (e: Exception) {
                toast("쪽을 공유하지 못했습니다.")
            } finally {
                progress.visibility = View.GONE
            }
        }
    }

    /**
     * 읽기 모드: 툴바와 도구 줄을 숨기고, 펜으로도 넘기기·확대만 한다.
     * [ViewMode.READ_HIDDEN]이면 필기도 가려서 원래 문서만 보인다 (읽기 단추를 누를 때마다 쓰기 → 읽기 → 필기 숨김 → 쓰기)
     */
    private fun setViewMode(mode: ViewMode, quiet: Boolean = false) {
        // 보던 문서에 적어 둔다 (탭을 바꾸거나 닫았다 다시 열 때 이 방식으로)
        current?.let {
            if (it.viewMode != mode) {
                it.viewMode = mode
                saveViewSettings(it)
            }
        }
        if (mode == viewMode) return
        val on = mode.readOnly
        if (on) {
            docView.clearLaser()
            textEditor.commit()
            tools.hideOptionBar()
            tools.closeFlyout()
            docView.clearSelection()
        }
        viewMode = mode
        for (p in panes) {
            p.view.readOnly = on
            p.view.inkHidden = mode.inkHidden
        }
        // 링크를 미리 꺼내 둔다 (처음 누를 때 기다리지 않게)
        if (on) currentLinks()
        findViewById<View>(R.id.toolbar).visibility = if (on) View.GONE else View.VISIBLE
        tools.updateShapeBarForReadMode(on)
        updateActions()
        if (!quiet) toast(
            when (mode) {
                ViewMode.READ -> "읽기 모드: 필기하지 않고 넘겨 보기만 합니다."
                ViewMode.READ_HIDDEN -> "읽기 모드 (필기 숨김): 원래 문서만 보입니다."
                ViewMode.WRITE -> "읽기 모드를 끝냈습니다."
            }
        )
    }

    /**
     * 전체 화면: 탭 줄·상태 표시줄·페이지 관리 창을 숨겨 필기할 자리를 넓힌다. 오른쪽 위 단추나 뒤로 가기로 끝낸다.
     * 상태 표시줄의 시계 대신 왼쪽 위에 지금 시각을 띄운다
     */
    private fun setFullscreen(on: Boolean) {
        if (fullscreen == on) return
        fullscreen = on
        // 전체 화면을 끝내면 발표도 끝난다 (오른쪽 위 단추·뒤로 가기 모두)
        if (!on) endPresentation()
        // 오른쪽 위 '전체 화면 끝내기' 단추와 타이머 칩이 겹치지 않게
        timer.setEndInset(if (on) EXIT_BUTTON_INSET_DP else 0)
        overview.hide()
        findViewById<View>(R.id.tabRow).visibility = if (on) View.GONE else View.VISIBLE
        exitFullscreenButton.visibility = if (on) View.VISIBLE else View.GONE
        findViewById<View>(R.id.fullscreenClock).visibility = if (on) View.VISIBLE else View.GONE
        val ctl = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            // 가장자리에서 밀면 잠깐 나타났다 사라진다
            ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ctl.show(WindowInsetsCompat.Type.systemBars())
            applyNavBarHidden()
        }
        syncPagePanel()
    }

    /**
     * '아래 탐색 바 숨기기'가 켜져 있으면 전체 화면이 아니어도 아래 탐색 바(◁ ○ □·제스처 줄)를 숨긴다.
     * 필기하던 손바닥이 탐색 바를 건드리지 않게. 아래 가장자리에서 밀어 올리면 잠깐 나타났다 사라진다
     */
    private fun applyNavBarHidden() {
        if (fullscreen) return
        val ctl = WindowCompat.getInsetsController(window, window.decorView)
        if (prefs.getBoolean(KEY_HIDE_NAV_BAR, false)) {
            ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(WindowInsetsCompat.Type.navigationBars())
        } else ctl.show(WindowInsetsCompat.Type.navigationBars())
    }

    // ================= 발표 =================

    /**
     * 발표 시작: 가로 넘김(한 쪽씩 화면에 꼭 맞게) + 전체 화면 + 레이저 포인터, 툴바는 숨긴다.
     * 손가락으로 왼쪽·오른쪽 끝을 톡 치면 쪽이 넘어가고 (키보드·페달도 그대로), 펜으로 쓴 필기는 문서에 남는다.
     * 발표 타이머·쪽 번호는 옵션에서 고른 대로. 전체 화면을 끝내면 발표도 끝나며 모두 원래대로 돌아간다
     */
    private fun startPresentation() {
        if (presenting || ink == null) return
        if (readMode) setViewMode(ViewMode.WRITE)
        textEditor.commit()
        tools.hideOptionBar()
        tools.closeFlyout()
        docView.clearSelection()
        // 발표 중에는 펜만 쓰고 손가락은 쪽 넘기기(가장자리 톡)·이동·확대에 쓴다
        val timerStarted = prefs.getBoolean(KEY_PRESENT_TIMER, false) && timer.startForPresentation()
        presentSaved = PresentSaved(docView.tool, docView.fingerDrawing, timerStarted)
        for (p in panes) {
            p.view.refitSoon()
            p.view.horizontal = true
            p.view.presenting = true
        }
        docView.fingerDrawing = false
        tools.selectTool(Tool.LASER)
        findViewById<View>(R.id.toolbar).visibility = View.GONE
        presentToolsButton.visibility = View.VISIBLE
        setFullscreen(true)
        timer.setEndInset(PRESENT_BUTTONS_INSET_DP)
        presenting = true
        flashPageLabel()
        toast("발표 시작: 화면 왼쪽·오른쪽 끝을 톡 치면 쪽이 넘어갑니다. 펜 모양 단추로 도구를 꺼낼 수 있어요.")
    }

    /** 발표를 끝내고 시작 전 모습으로 되돌린다 (이미 끝났으면 아무것도 안 함) */
    private fun endPresentation() {
        if (!presenting) return
        presenting = false
        val saved = presentSaved
        presentSaved = null
        for (p in panes) {
            p.view.refitSoon()
            p.view.presenting = false
            p.view.horizontal = p.tab?.horizontal ?: prefs.getBoolean("horizontalFlow", false)
        }
        presentToolsButton.visibility = View.GONE
        findViewById<View>(R.id.toolbar).visibility = View.VISIBLE
        if (saved != null) {
            docView.fingerDrawing = saved.fingerDrawing
            tools.selectTool(saved.tool)
            if (saved.timerStarted) timer.finishPresentation()
        }
        flashPageLabel()
    }

    /** 발표 중 도구 줄 보이기·숨기기 (숨기면 열려 있던 옵션 줄도 접는다) */
    private fun togglePresentTools() {
        val bar = findViewById<View>(R.id.toolbar)
        val show = bar.visibility != View.VISIBLE
        if (!show) {
            tools.hideOptionBar()
            tools.closeFlyout()
        }
        for (p in panes) p.view.refitSoon()
        bar.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun View.setEnabledAlpha(enabled: Boolean) {
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.35f
    }

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.viewer, popup.menu)
        popup.setForceShowIcon(true)
        popup.menu.findItem(R.id.action_save_menu).isEnabled = ink != null
        popup.menu.findItem(R.id.action_insert_page).isEnabled = ink != null
        popup.menu.findItem(R.id.action_go_page).isEnabled = (current?.pdf?.pageCount ?: 0) > 1
        popup.menu.findItem(R.id.action_delete_page).isEnabled = (current?.pdf?.pageCount ?: 0) > 1
        popup.menu.findItem(R.id.action_finger).isChecked = docView.fingerDrawing
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_go_page -> showGoToPage()
                R.id.action_outline -> showOutline()
                R.id.action_insert_plain -> insertBlankPage(Paper.PLAIN)
                R.id.action_insert_grid -> insertBlankPage(Paper.GRID)
                R.id.action_insert_lined -> insertBlankPage(Paper.LINED)
                R.id.action_delete_page -> askDeletePages()
                R.id.action_save_now -> current?.let { if (it.ink != null) saver.save(it, asNew = false) }
                R.id.action_save_as -> current?.let { if (it.ink != null) saver.save(it, asNew = true) }
                R.id.action_save_image -> current?.let { if (it.ink != null) saver.askExportImages(it) }
                R.id.action_calc -> calc.toggle()
                R.id.action_timer -> timer.open()
                R.id.action_draw_lots -> openDrawLots()
                R.id.action_options -> showOptionsDialog(OPTIONS_CONVENIENCE)
                R.id.action_about -> updater.show()
                R.id.action_finger -> {
                    docView.fingerDrawing = !docView.fingerDrawing
                    prefs.edit().putBoolean("finger", docView.fingerDrawing).apply()
                    Toast.makeText(
                        this,
                        if (docView.fingerDrawing) "손가락 한 개로 필기, 두 손가락으로 이동/확대" else "펜으로만 필기합니다",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            true
        }
        popup.show()
    }

    // ================= 삽입 =================

    /** 삽입 ▾: 그림 / PDF */
    private fun showInsertMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "그림을 현재 쪽에 넣기").setIcon(R.drawable.ic_image)
        popup.menu.add(0, 3, 1, "그림을 새 쪽으로").setIcon(R.drawable.ic_image)
        popup.menu.add(0, 4, 1, "다른 앱 화면 가져오기").setIcon(R.drawable.ic_screen_capture)
        // PDF ▸ 넣을 자리
        val page = docView.currentPage().coerceAtLeast(0) + 1
        val pdf = popup.menu.addSubMenu(0, 2, 1, "PDF")
        pdf.item.setIcon(R.drawable.ic_pdf)
        pdf.add(0, 21, 0, "맨 앞에 넣기")
        pdf.add(0, 22, 1, "지금 보는 ${page}쪽 다음에 넣기")
        pdf.add(0, 23, 2, "맨 뒤에 넣기")
        popup.menu.add(0, 6, 1, "빈 쪽").setIcon(R.drawable.ic_paper_plain)
            .isEnabled = ink != null && !docView.readOnly
        popup.menu.add(0, 7, 1, "포스트잇 메모").setIcon(R.drawable.ic_sticky_note)
            .isEnabled = ink != null && !docView.readOnly
        popup.menu.add(0, 8, 1, "표").setIcon(R.drawable.ic_table)
            .isEnabled = ink != null && !docView.readOnly
        popup.menu.add(0, 5, 2, "링크").setIcon(R.drawable.ic_link)
        popup.setForceShowIcon(true)
        popup.setOnMenuItemClickListener { item ->
            val at = when (item.itemId) {
                21 -> PdfInsertAt.FIRST
                22 -> PdfInsertAt.AFTER_CURRENT
                23 -> PdfInsertAt.LAST
                else -> null
            }
            when {
                item.itemId == 4 -> startScreenCapture()
                item.itemId == 5 -> showInsertLink()
                item.itemId == 6 -> showInsertBlankPage()
                item.itemId == 7 -> startNotePlacement()
                item.itemId == 8 -> showInsertTable()
                item.itemId == 1 || item.itemId == 3 -> {
                    imageImportMode = if (item.itemId == 3) ImageImportMode.NEW_PAGE else ImageImportMode.IN_PAGE
                    pickImage.launch("image/*")
                }
                at != null -> {
                    pdfInsertAt = at
                    pickPdf.launch(arrayOf("application/pdf"))
                }
            }
            true
        }
        popup.show()
    }

    /** 삽입 ▸ 표: 표 만들기 창에서 줄·칸·제목 줄·크기를 고르면 지금 보는 쪽 가운데에 넣고 고른다 (바로 옮기고 고칠 수 있게) */
    private fun showInsertTable() {
        val size = docView.currentPageSize() ?: return
        TableInsertDialog.show(this, size.first, size.second, prefs) { table ->
            if (readMode) setViewMode(ViewMode.WRITE)
            tools.selectTool(Tool.LASSO)
            if (!docView.insertTable(table)) toast("표를 넣지 못했습니다.")
        }
    }

    /** 스크랩 메뉴: 스크랩하기 · 목록 · 복습 · 문제지 · 통계 (예전 이름은 오답) */
    private fun showWrongMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        val noReview = ink != null && current?.review == null
        popup.menu.add(0, 1, 0, "스크랩하기 (영역 선택)").setIcon(R.drawable.ic_scrap_add)
            .isEnabled = ink != null && !docView.readOnly
        popup.menu.add(0, 2, 1, "스크랩 목록 · 분류").setIcon(R.drawable.ic_scrap_list)
            .isEnabled = ink != null
        popup.menu.add(0, 3, 2, "스크랩 복습 시작").setIcon(R.drawable.ic_scrap_review).isEnabled = noReview
        popup.menu.add(0, 4, 3, "스크랩 문제지 PDF 만들기").setIcon(R.drawable.ic_scrap_sheet).isEnabled = noReview
        popup.menu.add(0, 5, 4, "스크랩 통계").setIcon(R.drawable.ic_scrap_stats).isEnabled = noReview
        popup.setForceShowIcon(true)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> wrong.startPick()
                2 -> wrong.showList()
                3 -> wrong.askReview()
                4 -> wrong.askExport()
                5 -> wrong.showStats()
            }
            true
        }
        popup.show()
    }

    private enum class PdfInsertAt { FIRST, AFTER_CURRENT, LAST }

    /** '포스트잇을 붙일 곳을 탭해 주세요' 안내 (붙이거나 취소하면 닫는다) */
    private var placeHint: Snackbar? = null

    /** 삽입 ▸ 포스트잇 메모: 안내를 띄우고, 다음에 탭한 자리에 메모를 붙인다 */
    private fun startNotePlacement() {
        textEditor.commit()
        if (!docView.startNotePlacement()) return
        placeHint?.dismiss()
        placeHint = SnackHost.make(this, "포스트잇을 붙일 곳을 탭해 주세요.", Snackbar.LENGTH_INDEFINITE)
            .setAction("취소") { docView.cancelNotePlacement() }
            .addCallback(object : Snackbar.Callback() {
                // 밀어서 닫아도 붙이기를 그만둔다
                override fun onDismissed(bar: Snackbar?, event: Int) {
                    if (placeHint === bar) placeHint = null
                    docView.cancelNotePlacement()
                }
            })
            .also { it.show() }
    }

    // ================= 오답노트 =================

    private val review: ReviewController by lazy {
        ReviewController(
            this, { docView }, findViewById(R.id.docFrame), findViewById(R.id.reviewBar), findViewById(R.id.reviewRow),
            findViewById(R.id.bottomOverlay), progress, { current }, saver, ::toast, ::openReviewTab, ::removeTab,
            { autoSaver.saveNow(it) }, { openTab(Uri.fromFile(it), writable = true, newNote = false) },
        )
    }

    /** 시험·풀이 타이머 (⋮ 메뉴 ▸ 타이머). 칩은 문서 칸 위에 뜬다 */
    private val timer: TimerController by lazy {
        TimerController(this, findViewById(R.id.docFrame), prefs, ::toast)
    }

    /** 공학용 계산기 (⋮ 메뉴 ▸ 계산기). 창·플로팅 단추가 문서 칸 위에 뜬다 */
    private val calc: CalcController by lazy {
        CalcController(this, findViewById(R.id.docFrame), prefs, ::toast)
    }

    /** ⋮ ▸ 앱 정보 · 업데이트 */
    private val updater by lazy { Updater(this) }

    /** 표를 골랐을 때 뜨는 표 편집 막대 */
    private val tableBar by lazy { TableBar(this, findViewById(R.id.docFrame)) { docView } }

    private val shot: ShotController by lazy {
        // 복사해 두면 '붙여넣기' 단추가 보이게 올가미 도구로 (툴바를 다시 짠다)
        ShotController(this, { docView }, textEditor, progress, { current }, ::toast, saver) {
            tools.selectTool(Tool.LASSO)
            pasteNotice("영역을 복사했습니다. 공부할 문서에서 '붙여넣기'를 누르세요.")
        }
    }

    /**
     * 복사해 둔 그림을 바로 붙이는 '붙여넣기' 단추가 달린 알림. 폭이 좁은 화면에서는 툴바 끝의 단추가 가려지므로,
     * 문서 화면 아래에 눈에 띄게 띄운다 (붙일 문서로 옮겨 갈 시간을 주려고 오래 둔다)
     */
    private fun pasteNotice(msg: String) = Notice.show(this, msg, "붙여넣기", 15000) {
        docView.pasteClipboard()
    }

    private val wrong: WrongController by lazy {
        WrongController(this, prefs, { docView }, textEditor, progress, { current }, ::toast, ::editPages, { t, list -> review.start(t, list) }, { t, list -> review.exportSheet(t, list) })
    }

    /**
     * 삽입 ▸ 빈 쪽: 넣을 자리(맨 앞 · 지금 쪽 다음 · 맨 뒤)와 서식을 골라 빈 쪽을 넣는다.
     * 서식은 '기존대로'(옆 쪽과 같은 바탕·크기) 또는 '직접 정하기'(바탕·방향을 그림 단추로). 고른 것은 다음에도 그대로
     */
    private fun showInsertBlankPage() {
        val t = current ?: return
        val d = t.pdf ?: return
        if (t.ink == null || docView.readOnly) return
        val page = docView.currentPage().coerceIn(0, d.pageCount - 1)
        val view = layoutInflater.inflate(R.layout.dialog_insert_page, null)
        val posGroup = view.findViewById<MaterialButtonToggleGroup>(R.id.posGroup)
        val formatGroup = view.findViewById<MaterialButtonToggleGroup>(R.id.formatGroup)
        val hint = view.findViewById<TextView>(R.id.formatHint)
        val custom = view.findViewById<View>(R.id.customFormat)
        val orientGroup = custom.findViewById<MaterialButtonToggleGroup>(R.id.orientGroup)
        view.findViewById<TextView>(R.id.posAfter).text = "${page + 1}쪽 다음"

        val posIds = mapOf(PdfInsertAt.FIRST to R.id.posFirst, PdfInsertAt.AFTER_CURRENT to R.id.posAfter, PdfInsertAt.LAST to R.id.posLast)
        val lastPos = prefs.getString("blankPos", null)?.let { n -> PdfInsertAt.entries.firstOrNull { it.name == n } } ?: PdfInsertAt.AFTER_CURRENT
        val lastPaper = prefs.getString("blankPaper", null)?.let { n -> Paper.entries.firstOrNull { it.name == n } } ?: Paper.GRID
        // 직접 정하기의 방향은 처음엔 지금 쪽 방향으로
        val curSize = d.sizes[page]
        val portrait0 = prefs.getString("blankOrient", null)?.let { it == "portrait" } ?: (curSize.height >= curSize.width)
        posGroup.check(posIds.getValue(lastPos))
        formatGroup.check(if (prefs.getBoolean("blankCustom", false)) R.id.formatCustom else R.id.formatSame)
        val picker = PaperPicker(this, lastPaper)
        custom.findViewById<android.widget.FrameLayout>(R.id.paperPickerHost).addView(picker.view)
        orientGroup.check(if (portrait0) R.id.orientPortrait else R.id.orientLandscape)

        fun indexOf(pos: PdfInsertAt) = when (pos) {
            PdfInsertAt.FIRST -> 0
            PdfInsertAt.AFTER_CURRENT -> page + 1
            PdfInsertAt.LAST -> d.pageCount
        }
        fun pos() = posIds.entries.first { it.value == posGroup.checkedButtonId }.key
        fun refresh() {
            val isCustom = formatGroup.checkedButtonId == R.id.formatCustom
            custom.visibility = if (isCustom) View.VISIBLE else View.GONE
            hint.visibility = if (isCustom) View.GONE else View.VISIBLE
            val ref = blankPageRef(d, indexOf(pos()))
            hint.text = "${ref + 1}쪽과 같은 바탕·크기·방향으로 넣습니다."
        }
        posGroup.addOnButtonCheckedListener { _, _, checked -> if (checked) refresh() }
        formatGroup.addOnButtonCheckedListener { _, _, checked -> if (checked) refresh() }
        refresh()

        MaterialAlertDialogBuilder(this)
            .setTitle("빈 쪽 넣기")
            .setView(view)
            .setPositiveButton("넣기") { _, _ ->
                val p = pos()
                val isCustom = formatGroup.checkedButtonId == R.id.formatCustom
                val paper = picker.selected
                val portrait = orientGroup.checkedButtonId == R.id.orientPortrait
                val e = prefs.edit().putString("blankPos", p.name).putBoolean("blankCustom", isCustom)
                if (isCustom) e.putString("blankPaper", paper.name).putString("blankOrient", if (portrait) "portrait" else "landscape")
                e.apply()
                if (isCustom) insertBlankPage(paper, indexOf(p), portrait) else insertBlankPage(null, indexOf(p))
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 링크 넣기: 웹 주소와 보일 글자를 받아 파란 밑줄 글로 넣는다. 읽기 모드에서 누르면 열린다 */
    private fun showInsertLink() {
        if (current?.ink == null) return
        val d = resources.displayMetrics.density
        val url = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            hint = "웹 주소 (예: www.example.com)"
        }
        val label = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_DONE
            isSingleLine = true
            hint = "보일 글자 (비우면 주소 그대로)"
        }
        // 주소 칸 옆: 클립보드의 글을 주소 칸에 붙여 넣는다
        val paste = ImageButton(this).apply {
            setImageResource(R.drawable.ic_paste)
            contentDescription = "붙여넣기"
            tooltipText = "클립보드에서 붙여넣기"
            android.util.TypedValue().let { tv ->
                theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                setBackgroundResource(tv.resourceId)
            }
            setOnClickListener {
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@ViewerActivity)
                    ?.toString()?.trim()
                if (clip.isNullOrEmpty()) {
                    toast("클립보드에 붙여 넣을 글이 없습니다.")
                    return@setOnClickListener
                }
                url.setText(clip)
                url.setSelection(url.text.length)
                url.error = null
            }
        }
        val urlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(url, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(paste, LinearLayout.LayoutParams((48 * d).toInt(), (48 * d).toInt()))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (4 * d).toInt(), (24 * d).toInt(), 0)
            addView(urlRow)
            addView(label)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("링크 넣기")
            .setView(box)
            .setPositiveButton("넣기", null)
            .setNegativeButton("취소", null)
            .create()
        fun insert() {
            val u = webUri(url.text.toString())
            if (u == null) {
                url.error = "웹 주소를 입력해 주세요"
                return
            }
            val shown = label.text.toString().trim().ifEmpty { url.text.toString().trim() }
            val text = InkText(RichDoc(shown, listOf(RichDoc.Run(0, shown.length, 'u')), emptyList()), defaultTextSize)
            dialog.dismiss()
            if (readMode) setViewMode(ViewMode.WRITE)
            // 넣은 링크를 바로 옮길 수 있게 선택 도구로
            tools.selectTool(Tool.LASSO)
            if (!docView.insertLink(text, LINK_COLOR, u.toString())) toast("링크를 넣지 못했습니다.")
            else toast("읽기 모드에서 누르면 열립니다.")
        }
        label.setOnEditorActionListener { _, _, _ -> insert(); true }
        dialog.setOnShowListener { dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { insert() } }
        dialog.show()
        url.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    /** 다른 PDF의 쪽을 넣는다. 그 PDF에 이 앱으로 쓴 필기가 있으면 필기도 함께 (계속 고칠 수 있게) */
    private fun insertPdfFrom(uri: Uri, at: PdfInsertAt) {
        val t = current ?: return
        val d = t.pdf ?: return
        if (t.pagesBusy) return
        val index = when (at) {
            PdfInsertAt.FIRST -> 0
            PdfInsertAt.AFTER_CURRENT -> docView.currentPage().coerceIn(0, d.pageCount - 1) + 1
            PdfInsertAt.LAST -> d.pageCount
        }
        lifecycleScope.launch {
            progress.visibility = View.VISIBLE
            val marks = HashSet<Int>()
            val (file, strokes) = try {
                withContext(Dispatchers.IO) {
                    val name = FileUtil.displayName(this@ViewerActivity, uri)
                    val f = FileUtil.copyToCache(this@ViewerActivity, uri, name)
                    if (FileUtil.detect(name, contentResolver.getType(uri), f) != DocType.PDF) error("PDF 파일이 아닙니다.")
                    if (PdfInk.containsInk(f)) {
                        val clean = FileUtil.tempFile(this@ViewerActivity, "ins_clean", "pdf")
                        clean to PdfInk.extract(f, clean, marks)
                    } else f to List(PdfPages.pageCount(f)) { emptyList<Stroke>() }
                }
            } catch (e: Exception) {
                progress.visibility = View.GONE
                val msg = if (e is SecurityException || e.javaClass.simpleName.contains("Password")) "암호가 걸린 PDF는 넣을 수 없습니다."
                else "PDF를 넣지 못했습니다.\n${e.message ?: e.javaClass.simpleName}"
                MaterialAlertDialogBuilder(this@ViewerActivity).setMessage(msg).setPositiveButton("확인", null).show()
                return@launch
            }
            if (current !== t) {
                progress.visibility = View.GONE
                return@launch
            }
            val done = { undoNotice("${strokes.size}쪽을 ${index + 1}쪽부터 넣었습니다.") }
            val inkDoc = t.ink ?: return@launch
            editPages(t, { src, out -> PdfPages.insertPdf(src, out, index, file) }, done) { pages ->
                val lists = strokes.map { it.toMutableList() }
                // 넣은 PDF의 북마크도 함께
                for (i in marks) lists.getOrNull(i)?.let(inkDoc::markList)
                pages.addAll(index, lists)
                index
            }
        }
    }

    private fun insertImageFrom(uri: Uri) {
        val t = current ?: return
        lifecycleScope.launch {
            val img = try {
                withContext(Dispatchers.IO) { loadImage(uri) }
            } catch (e: Exception) {
                Toast.makeText(this@ViewerActivity, "그림을 읽지 못했습니다.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (current !== t) return@launch
            // 넣은 그림을 바로 옮기거나 크기를 바꿀 수 있게 선택 도구로
            tools.selectTool(Tool.LASSO)
            if (!docView.insertImage(img)) Toast.makeText(this@ViewerActivity, "그림을 넣지 못했습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    /** 고른 그림을 한 쪽짜리 PDF로 만들어 현재 쪽 뒤에 넣는다. */
    private fun insertImagePageFrom(uri: Uri) {
        val t = current ?: return
        val d = t.pdf ?: return
        val index = docView.currentPage().coerceIn(0, d.pageCount - 1) + 1
        insertImagePage(t, index, "그림") {
            val name = FileUtil.displayName(this@ViewerActivity, uri)
            val source = FileUtil.copyToCache(this@ViewerActivity, uri, name)
            val mime = contentResolver.getType(uri).orEmpty()
            Pair(source, Pair(mime == "image/jpeg", mime != "image/png"))
        }
    }

    // ================= 다른 앱 화면 가져오기 =================

    /** 화면 전송 허락을 받고 떠 있는 캡처 단추(화면 전체 · 일부분)를 띄운다. 처음엔 '다른 앱 위에 표시' 권한부터 */
    private fun startScreenCapture() {
        val t = current ?: return
        val d = t.pdf ?: return
        if (t.pagesBusy) return
        captureTab = t
        CaptureService.viewerBounds = ::viewerWindowBounds
        captureIndex = docView.currentPage().coerceIn(0, d.pageCount - 1) + 1
        if (android.provider.Settings.canDrawOverlays(this)) { requestProjection(); return }
        MaterialAlertDialogBuilder(this)
            .setTitle("다른 앱 화면 가져오기")
            .setMessage("다른 앱 위에 캡처 단추를 띄우려면 'DSnote'의 '다른 앱 위에 표시'를 허용해 주세요.\n허용한 뒤 뒤로 가기를 누르면 이어서 진행합니다.")
            .setPositiveButton("설정 열기") { _, _ ->
                val pkg = Uri.parse("package:$packageName")
                runCatching { overlayPermission.launch(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
                    .recoverCatching { overlayPermission.launch(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
                    .onFailure { toast("이 기기에서는 권한 설정 화면을 열 수 없습니다.") }
            }
            .setNegativeButton("취소") { _, _ -> captureTab = null }
            .show()
    }

    private fun requestProjection() {
        if (CaptureService.running) { leaveForCapture(); return }
        val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        // 안드로이드 14부터는 '앱 하나만'도 고를 수 있는데, 앱을 오가며 찍어야 하므로 화면 전체로 받는다
        val consent = if (android.os.Build.VERSION.SDK_INT >= 34)
            mpm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
        else mpm.createScreenCaptureIntent()
        runCatching { projectionConsent.launch(consent) }.onFailure { toast("이 기기에서는 화면을 가져올 수 없습니다.") }
    }

    /**
     * 일부분 가져오기: 찍어 온 화면을 크게 보여 주고 끌어서 네모로 고르면 그 부분을 복사해 둔다.
     * 넣을 쪽에서 선택 도구의 '붙여넣기'로 기존 쪽에 넣는다 (새 쪽으로 만들지 않는다).
     * [고른 부분 가져오기]·[전체]·[취소]
     */
    private fun pickCaptureRegion(png: File) {
        val bmp = android.graphics.BitmapFactory.decodeFile(png.path)
        if (bmp == null) {
            png.delete(); captureTab = null
            toast("찍은 화면을 열지 못했습니다.")
            return
        }
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val picker = RegionPickView(this, bmp)
        val hint = TextView(this).apply {
            text = "가져올 부분을 끌어서 네모로 고르세요. 모서리·변을 끌면 크기, 안쪽을 끌면 옮겨집니다."
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setBackgroundColor(0xAA000000.toInt())
        }
        fun button(text: String) = com.google.android.material.button.MaterialButton(this).apply {
            this.text = text
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = dp(4); marginEnd = dp(4) }
        }
        val cancel = button("취소")
        val whole = button("전체")
        val ok = button("고른 부분 가져오기").apply { isEnabled = false }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(0xAA000000.toInt())
            addView(cancel); addView(whole); addView(ok)
        }
        val root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(picker, android.widget.FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(40); bottomMargin = dp(64) })
            addView(hint, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.TOP))
            addView(bar, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        }
        // 전체 화면 창이라 아래 내비게이션 줄·작업 표시줄 밑으로 단추가 깔린다: 시스템 줄만큼 안쪽으로
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        picker.onSelectionChanged = { ok.isEnabled = it }
        fun finish(file: File?) {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
            bmp.recycle()
            if (file == null) { png.delete(); captureTab = null } else copyCapturedImage(file)
        }
        cancel.setOnClickListener { finish(null) }
        whole.setOnClickListener { finish(png) }
        ok.setOnClickListener {
            val r = picker.selection() ?: return@setOnClickListener
            val out = runCatching {
                val crop = Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height())
                val f = FileUtil.tempFile(this, "capture", "png")
                f.outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
                crop.recycle()
                png.delete()
                f
            }.getOrNull()
            if (out == null) toast("고른 부분을 만들지 못했습니다.")
            else finish(out)
        }
        dialog.setContentView(root)
        dialog.setOnCancelListener { finish(null) }
        dialog.show()
    }

    /**
     * 고른 화면 그림을 복사해 두고 선택 도구로 바꾼다. 넣을 쪽에서 '붙여넣기'를 누르면 그 쪽에 들어간다.
     * 붙여넣을 때 쪽보다 크면 쪽에 들어오게 줄인다
     */
    private fun copyCapturedImage(png: File) {
        val t = captureTab?.takeIf { it in docs } ?: current
        captureTab = null
        val bmp = android.graphics.BitmapFactory.decodeFile(png.path)
        png.delete()
        if (t == null || bmp == null) {
            toast("그림을 복사하지 못했습니다.")
            return
        }
        if (t !== current) docTabs.select(docs.indexOf(t), notify = true)
        // 화면 픽셀을 쪽 크기(pt)로: 192dpi 정도 (전체 화면은 쪽 너비에 맞게 줄어 붙는다)
        val k = 72f / 192f
        // 무손실로 담는다 (글자가 또렷하게)
        docView.copyImage(InkImage(bmp, null), bmp.width * k, bmp.height * k)
        tools.selectTool(Tool.LASSO)
        pasteNotice("그림을 복사했습니다. 넣을 쪽에서 '붙여넣기'를 누르세요.")
    }

    /** 떠 있는 단추로 찍어 온 화면을 시작할 때 보던 쪽 다음에 넣는다 */
    private fun insertCapturedPage(png: File) {
        val t = captureTab?.takeIf { it in docs } ?: current ?: return
        captureTab = null
        val d = t.pdf ?: return
        if (t !== current) docTabs.select(docs.indexOf(t), notify = true)
        val index = captureIndex.coerceIn(0, d.pageCount)
        insertImagePage(t, index, "화면") { Pair(png, Pair(false, false)) }
    }

    /**
     * 그림 한 장을 한 쪽짜리 PDF로 만들어 [index] 자리에 넣는다.
     * [prepare]는 IO 스레드에서 (그림 파일, (JPEG인가, 사진인가))를 돌려준다.
     */
    private fun insertImagePage(t: DocTab, index: Int, what: String, prepare: () -> Pair<File, Pair<Boolean, Boolean>>) {
        if (t.pagesBusy) return
        lifecycleScope.launch {
            progress.visibility = View.VISIBLE
            try {
                val imagePdf = withContext(Dispatchers.IO) {
                    val (source, kind) = prepare()
                    val output = FileUtil.tempFile(this@ViewerActivity, "image_page", "pdf")
                    ImagePdf.make(source, output, isJpeg = kind.first, photo = kind.second)
                    output
                }
                if (current !== t) return@launch
                editPages(t, { src, out -> PdfPages.insertPdf(src, out, index, imagePdf) },
                    onDone = { undoNotice("${what}을 ${index + 1}쪽으로 넣었습니다. 바로 필기할 수 있어요.") }) { pages ->
                    pages.add(index, mutableListOf())
                    index
                }
            } catch (e: Exception) {
                MaterialAlertDialogBuilder(this@ViewerActivity)
                    .setMessage("${what}을 새 쪽으로 넣지 못했습니다.\n${e.message ?: e.javaClass.simpleName}")
                    .setPositiveButton("확인", null)
                    .show()
            } finally {
                if (current === t && !t.pagesBusy) progress.visibility = View.GONE
            }
        }
    }

    /**
     * 그림 읽기: 사진 방향(EXIF)을 바로잡고, 긴 변이 2048px을 넘으면 줄인다.
     * 투명한 부분이 있거나 PNG면 무손실로, 아니면 JPEG로 담아 둔다 (PDF 크기를 줄이려고)
     */
    private fun loadImage(uri: Uri): InkImage {
        val src = ImageDecoder.createSource(contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longSide = max(info.size.width, info.size.height)
            if (longSide > MAX_IMAGE_PX) {
                val k = MAX_IMAGE_PX.toFloat() / longSide
                d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
            }
        }
        val lossless = bmp.hasAlpha() || contentResolver.getType(uri) == "image/png"
        val bytes = if (lossless) null else java.io.ByteArrayOutputStream().use {
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)
            it.toByteArray()
        }
        return InkImage(bmp, bytes)
    }

    // ================= 쪽 한눈에 보기 =================

    private fun toggleOverview() {
        textEditor.commit()
        if (overview.isShowing) {
            overview.hide()
            return
        }
        val t = current ?: return
        val d = t.pdf ?: return
        val inkDoc = t.ink ?: return
        tools.hideOptionBar()
        docView.clearSelection()
        // 쪽 한눈에 보기가 페이지 관리 창의 일을 모두 하므로 페이지 관리 창은 닫는다
        if (pagePanel.isShowing) {
            prefs.edit().putBoolean("pagePanel", false).apply()
            syncPagePanel()
        }
        overview.show(d, inkDoc, docView.currentPage().coerceAtLeast(0))
        updateActions()
    }

    // ================= 쪽 이동 =================

    /** 쪽 번호를 입력해 그 쪽으로 간다 (쪽 번호 표시나 ⋮ 메뉴에서) */
    /** 목차(제목들)를 보여 주고, 고르면 그 제목으로 간다. 워드 문서의 제목 스타일이나 PDF 책갈피가 목차가 된다 */
    private fun showOutline(onJump: () -> Unit = {}) {
        val t = current ?: return
        val f = t.renderPdf ?: return
        t.outline?.let { if (it.first == f) { showOutlineList(t, it.second, onJump); return } }
        lifecycleScope.launch {
            val items = try {
                withContext(Dispatchers.IO) { PdfOutline.extract(f) }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                emptyList()
            }
            t.outline = f to items
            if (current === t) showOutlineList(t, items, onJump)
        }
    }

    private fun showOutlineList(t: DocTab, items: List<PdfOutlineItem>, onJump: () -> Unit) {
        if (items.isEmpty()) {
            toast("이 문서에는 목차가 없습니다. (워드의 제목 스타일이나 PDF 책갈피가 있으면 여기에 나옵니다)")
            return
        }
        val labels = items.map { "    ".repeat(it.level) + it.title }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("목차")
            .setItems(labels) { _, i ->
                val item = items[i]
                val before = docView.topSpot()
                val to = Spot(item.page, item.y ?: 0f)
                docView.scrollToPageY(to.page, to.y)
                if (before != null) t.ink?.jumped(Spot(before.first, before.second), to)
                onJump()
            }
            .setNegativeButton("닫기", null)
            .show()
    }

    private fun showGoToPage() {
        val count = current?.pdf?.pageCount ?: return
        val d = resources.displayMetrics.density
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_ACTION_GO
            isSingleLine = true
            hint = "1 ~ $count"
            setText("${docView.currentPage() + 1}")
            selectAll()
        }
        val box = FrameLayout(this).apply {
            setPadding((24 * d).toInt(), (4 * d).toInt(), (24 * d).toInt(), 0)
            addView(input)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("쪽 이동")
            .setMessage("몇 쪽으로 갈까요? (전체 ${count}쪽)")
            .setView(box)
            .setPositiveButton("이동", null)
            .setNegativeButton("취소", null)
            .create()
        fun go() {
            val n = input.text.toString().toIntOrNull()
            if (n == null || n !in 1..count) {
                input.error = "1부터 ${count} 사이로 입력해 주세요"
                return
            }
            docView.scrollToPage(n - 1)
            dialog.dismiss()
        }
        // 화면 키보드의 '이동' 또는 실물 키보드의 Enter
        input.setOnEditorActionListener { _, id, ev ->
            val enter = ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN
            if (id == EditorInfo.IME_ACTION_GO || enter) { go(); true } else false
        }
        dialog.setOnShowListener {
            // 이동 버튼은 잘못된 번호면 창을 닫지 않는다
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { go() }
            // 바로 숫자를 칠 수 있게 키보드를 띄운다
            input.requestFocus()
            dialog.window?.let { WindowCompat.getInsetsController(it, input).show(WindowInsetsCompat.Type.ime()) }
        }
        dialog.show()
    }

    // ================= 쪽 넣기 · 지우기 =================

    /** [at]번째 자리에 넣을 빈 쪽이 크기·바탕을 따를 쪽: 바로 앞 쪽 (맨 앞에 넣으면 첫 쪽) */
    private fun blankPageRef(d: PdfDoc, at: Int) = (at - 1).coerceIn(0, d.pageCount - 1)

    /**
     * [at]번째 자리(0부터, 기본은 보고 있는 쪽 뒤)에 빈 쪽을 넣고 그 쪽으로 간다.
     * 크기는 앞 쪽(맨 앞이면 첫 쪽)과 같고, [portrait]를 주면 그 방향으로 긴 변·짧은 변을 맞춘다.
     * [paper]가 null이면 바탕도 앞 쪽(흰 바탕·모눈·줄)을 따른다
     */
    private fun insertBlankPage(paper: Paper?, at: Int = docView.currentPage() + 1, portrait: Boolean? = null) {
        val t = current ?: return
        val d = t.pdf ?: return
        val ref = blankPageRef(d, at)
        val size = d.sizes[ref]
        val long = max(size.width, size.height)
        val short = min(size.width, size.height)
        val (w, h) = when (portrait) {
            null -> size.width to size.height
            true -> short to long
            false -> long to short
        }
        val sourceFile = t.sourcePdf
        // 원본에서 한 번 알아낸 바탕을 화면용 PDF에도 똑같이 (원본·화면용을 동시에 고치므로 한 번만 알아내게 잠가 둔다)
        val found by lazy { paper ?: runCatching { PdfPages.paperOf(sourceFile ?: return@runCatching Paper.PLAIN, ref) }.getOrDefault(Paper.PLAIN) }
        editPages(t, { src, out ->
            PdfPages.insert(src, out, at, found, w, h)
        }, sizesAfter = { old -> old.toMutableList<SizeF?>().also { it.add(at.coerceAtMost(it.size), null) } }) { pages ->
            pages.add(at, mutableListOf())
            at
        }
    }

    /**
     * 마지막 쪽 아래로 더 끌어 올렸을 때: 마지막 쪽과 같은 크기·바탕(흰 바탕·모눈·줄)의 빈 쪽을 맨 뒤에 붙인다
     */
    private fun appendBlankPage() {
        val t = current ?: return
        val d = t.pdf ?: return
        if (t.pagesBusy || docView.readOnly) return
        insertBlankPage(null, d.pageCount)
    }

    /** 쪽 지우기: 지금 쪽만 / n쪽부터 m쪽까지 (실행 취소로 되돌릴 수 있다) */
    private fun askDeletePages() {
        val t = current ?: return
        val d = t.pdf ?: return
        if (d.pageCount <= 1) return
        val page = docView.currentPage().coerceIn(0, d.pageCount - 1)
        val choices = arrayOf("지금 보는 ${page + 1}쪽만", "쪽 범위 지정 (n쪽부터 m쪽까지)")
        MaterialAlertDialogBuilder(this)
            .setTitle("쪽 지우기")
            .setItems(choices) { _, which ->
                if (which == 0) deletePages(t, page, page)
                else askPageRange(
                    this, d.pageCount, page, page, "지울 쪽", "지우기",
                    check = { n, m -> if (m - n + 1 >= d.pageCount) "모든 쪽을 지울 수는 없습니다" else null },
                ) { n, m -> deletePages(t, n - 1, m - 1) }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** [from]~[to]번째 쪽(0부터)을 필기와 함께 지운다 */
    private fun deletePages(t: DocTab, from: Int, to: Int, cut: Boolean = false) {
        val done = {
            val what = if (from == to) "${from + 1}쪽을" else "${from + 1}~${to + 1}쪽을"
            undoNotice(
                if (cut) "$what 잘라냈습니다. 페이지 관리 창의 ⋮ → 붙여넣기로 원하는 자리에 넣을 수 있습니다."
                else "$what 지웠습니다."
            )
        }
        editPages(
            t, { src, out -> PdfPages.remove(src, out, from, to) }, done,
            sizesAfter = { old -> old.filterIndexed { i, _ -> i !in from..to } },
        ) { pages ->
            repeat(to - from + 1) { pages.removeAt(from) }
            from.coerceAtMost(pages.size - 1)
        }
    }

    /**
     * 탭의 PDF 쪽 구성을 바꾼다. [pdfOp]로 원본·화면용 PDF를 새로 만들고,
     * 다 되면 [applyInk]로 필기 쪽 목록을 같이 맞춘 뒤 돌려준 쪽으로 옮긴다.
     * 바꾸기 전 파일은 지우지 않고 실행 취소 기록에 남겨 둔다.
     */
    private fun editPages(
        t: DocTab, pdfOp: (File, File) -> Unit, onDone: (() -> Unit)? = null,
        sizesAfter: ((List<SizeF>) -> List<SizeF?>)? = null,
        applyInk: (MutableList<MutableList<Stroke>>) -> Int,
    ) {
        val src = t.sourcePdf ?: return
        val render = t.renderPdf ?: return
        val inkDoc = t.ink ?: return
        if (t.pagesBusy) return
        t.pagesBusy = true
        textEditor.commit()
        docView.clearSelection()
        val before = PageFiles(src, render, (paneOf(t)?.view ?: docView).currentPage().coerceAtLeast(0))
        // 바뀌지 않은 쪽의 크기는 다시 읽지 않는다 (쪽 수가 많을수록 오래 걸린다)
        val hint = sizesAfter?.invoke(t.pdf?.sizes.orEmpty())
        lifecycleScope.launch {
            progress.visibility = View.VISIBLE
            try {
                val (newSrc, newRender) = withContext(Dispatchers.IO) {
                    val ns = FileUtil.tempFile(this@ViewerActivity, "pages_src", "pdf")
                    if (render == src) {
                        pdfOp(src, ns)
                        return@withContext ns to ns
                    }
                    val nr = FileUtil.tempFile(this@ViewerActivity, "pages_view", "pdf")
                    // 원본과 화면용 사본을 동시에 고친다. 둘을 한꺼번에 메모리에 올리므로 큰 문서는 차례로
                    if (src.length() + render.length() <= PARALLEL_EDIT_MAX_BYTES) {
                        coroutineScope {
                            val a = async { pdfOp(src, ns) }
                            val b = async { pdfOp(render, nr) }
                            a.await()
                            b.await()
                        }
                    } else {
                        pdfOp(src, ns)
                        pdfOp(render, nr)
                    }
                    ns to nr
                }
                val nd = PdfDoc.open(newRender, hint)
                if (t !in docs) {
                    nd.close()
                    return@launch
                }
                val old = t.pdf
                t.pdf = nd
                t.splitViewState = null
                t.sourcePdf = newSrc
                t.renderPdf = newRender
                val after = PageFiles(newSrc, newRender, 0)
                inkDoc.changePages(before, after) { pages -> after.page = applyInk(pages) }
                val target = after.page
                val shown = panesOf(t)
                if (shown.isNotEmpty()) {
                    for (p in shown) {
                        val v = p.view
                        v.setDocument(nd, inkDoc, v.viewState())
                        v.post { v.scrollToPage(target) }
                    }
                    if (current === t) {
                        pagePanel.setDocument(nd, inkDoc)
                        overview.setDocument(nd, inkDoc)
                    }
                } else t.viewState = null
                old?.close()
                updateTabTitle(t)
                onDone?.invoke()
            } catch (e: Exception) {
                MaterialAlertDialogBuilder(this@ViewerActivity)
                    .setMessage("쪽을 바꾸지 못했습니다.\n${e.message ?: e.javaClass.simpleName}")
                    .setPositiveButton("확인", null)
                    .show()
            } finally {
                t.pagesBusy = false
                syncProgress()
            }
        }
    }

    /** 쪽 넣기·지우기를 실행 취소·다시 실행하면, 그때의 PDF를 연 뒤 [apply]로 필기 쪽 목록도 맞춘다 */
    private fun restorePageFiles(t: DocTab, f: PageFiles, apply: () -> Boolean) {
        val inkDoc = t.ink ?: return
        if (t.pagesBusy) return
        t.pagesBusy = true
        lifecycleScope.launch {
            progress.visibility = View.VISIBLE
            try {
                val nd = PdfDoc.open(f.render)
                // 탭이 닫혔거나, 여는 사이 새 필기로 기록이 바뀌었으면 그만둔다
                if (t !in docs || !apply()) {
                    nd.close()
                    return@launch
                }
                val old = t.pdf
                t.pdf = nd
                t.splitViewState = null
                t.sourcePdf = f.source
                t.renderPdf = f.render
                val shown = panesOf(t)
                if (shown.isNotEmpty()) {
                    for (p in shown) {
                        val v = p.view
                        v.setDocument(nd, inkDoc, v.viewState())
                        v.post { v.scrollToPage(f.page.coerceIn(0, nd.pageCount - 1)) }
                    }
                    if (current === t) {
                        pagePanel.setDocument(nd, inkDoc)
                        overview.setDocument(nd, inkDoc)
                    }
                } else t.viewState = null
                old?.close()
                updateTabTitle(t)
            } catch (e: Exception) {
                MaterialAlertDialogBuilder(this@ViewerActivity)
                    .setMessage("쪽을 되돌리지 못했습니다.\n${e.message ?: e.javaClass.simpleName}")
                    .setPositiveButton("확인", null)
                    .show()
            } finally {
                t.pagesBusy = false
                syncProgress()
            }
        }
    }

    // ================= 분할 보기 (두 문서 나란히) =================
    // 가로 화면은 좌우, 세로 화면은 위아래 두 칸. 툴바·필기는 늘 '고른 칸'(문서를 마지막으로 누른 칸, 위에 파란 줄)에 닿고,
    // 탭 줄에서 탭을 누르면 고른 칸의 문서가 그 탭으로 바뀐다. 가운데 구분선을 끌어 두 칸의 비율을 바꾼다 (SplitLayout)

    private fun setupSplit() {
        splitHost.ratio = prefs.getFloat("splitRatio", SplitMath.DEFAULT_RATIO)
        splitHost.onRatioChanged = { r, done -> if (done) prefs.edit().putFloat("splitRatio", r).apply() }
        // 구분선 가운데 단추로 고른 방향("side" 좌우 / "stack" 위아래). 안 골랐으면 화면 모양대로
        splitHost.forcedSide = when (prefs.getString("splitDir", null)) { "side" -> true; "stack" -> false; else -> null }
        splitHost.onDirectionChanged = { side ->
            prefs.edit().apply { if (side == null) remove("splitDir") else putString("splitDir", if (side) "side" else "stack") }.apply()
        }
        for (p in panes) {
            p.frame.onTouched = { if (split) focusPane(p) }
            // 칸의 크기나 자리가 바뀌면 겹쳐 뜬 줄이 칸마다 가리는 만큼을 다시 잰다
            p.frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> tools.refreshOverlayInsets() }
        }
    }

    /** 지금 [t]를 보여 주는 칸들 (같은 문서를 두 칸에 띄웠으면 둘, 없으면 빈 목록) */
    private fun panesOf(t: DocTab) = panes.filter { it.shown && it.tab === t }

    /** 지금 [t]를 보여 주는 칸 하나 (두 칸이면 고른 칸, 없으면 null) */
    private fun paneOf(t: DocTab): ViewerPane? {
        val l = panesOf(t)
        return l.firstOrNull { it === focused } ?: l.firstOrNull()
    }

    /**
     * [pane]에 [t]를 처음 띄울 때의 스크롤·확대. 같은 문서를 이미 띄운 다른 칸이 있으면 그 칸이 보던 자리에서 시작하고,
     * 아니면 탭이 기억해 둔 자리
     */
    private fun sharedState(pane: ViewerPane, t: DocTab): DocumentView.ViewState? =
        panes.firstOrNull { it !== pane && it.shown && it.tab === t }
            ?.let { t.splitViewState ?: SplitPositions.get(this, t.uri.toString()) ?: it.view.viewState() }
            ?: t.viewState

    /** 같은 문서의 둘째 칸이 보던 자리를 문서별로 적어 둔다 (문서를 닫았다 다시 열어도 다시 나눠 볼 때 거기서 시작) */
    private fun rememberSplitPosition(t: DocTab, state: DocumentView.ViewState?) {
        if (state != null && t.review == null) SplitPositions.put(this, t.uri.toString(), state)
    }

    /** [t]를 [pane]에 띄운다 (아직 다 안 열렸으면 빈 화면). 고른 칸이나 탭 줄·쪽 관리 창은 건드리지 않는다 */
    private fun showIn(pane: ViewerPane, t: DocTab) {
        pane.view.searchHits = emptyMap()
        val state = sharedState(pane, t)
        t.splitViewState = null
        pane.tab = t
        if (!presenting) pane.view.horizontal = t.horizontal
        val d = t.pdf
        val inkDoc = t.ink
        val quick = t.quickPdf
        val quickInk = t.quickInk
        if (d != null && inkDoc != null) pane.view.setDocument(d, inkDoc, state)
        else if (quick != null && quickInk != null) {
            pane.view.setDocument(quick, quickInk, state)
            pane.view.inkLoading = true
        } else pane.view.clearDocument()
    }

    /** 고른 칸에만 위쪽에 파란 줄 (분할 보기가 아니면 없음) */
    private fun updateFocusBars() {
        for (p in panes) p.focusBar.visibility = if (split && p === focused) View.VISIBLE else View.GONE
    }

    /** 고른 탭이 아직 열리는 중이거나 쪽을 바꾸는 중이면 돌아가는 표시 */
    private fun syncProgress() {
        val t = current
        progress.visibility = if (t != null && (t.ink == null || t.pagesBusy)) View.VISIBLE else View.GONE
    }

    /** 문서를 누른 칸 [p]로 툴바·필기·탭 줄의 기준을 옮긴다. 치던 글은 먼저 지금 칸에 넣는다 */
    private fun focusPane(p: ViewerPane) {
        if (p === focused || !p.shown) return
        textEditor.commit()
        val old = focused
        // 지금 칸에 남은 선택·레이저·진행 중인 고르기를 거둔다 (선택 막대는 아직 지금 칸이 고른 칸일 때 숨긴다)
        old.view.clearSelection()
        old.view.clearLaser()
        old.view.cancelNotePlacement()
        old.view.cancelWrongPick()
        old.view.searchHits = emptyMap()
        overview.hide()
        focused = p
        p.view.copyToolsFrom(old.view)
        tools.updateRulerButton()
        textEditor.rebind(p.host, p.view)
        noteEditor.rebind(p.host, p.view)
        current = p.tab
        if (!presenting) p.tab?.let { setViewMode(it.viewMode, quiet = true) }
        updateFocusBars()
        p.tab?.let { docTabs.select(docs.indexOf(it), notify = false) }
        syncPagePanel()
        syncProgress()
        tools.refreshOverlayInsets()
        updateActions()
    }

    /** 분할 보기 단추: 켜져 있으면 끝내고(고른 칸의 문서만 남긴다), 아니면 둘째 칸에 띄울 문서를 고른다 */
    private fun onSplitClicked(anchor: View = splitButton) {
        if (split) {
            endSplit(keep = focused)
            return
        }
        val t = current ?: return
        val others = docs.filter { it !== t }
        // 지금 문서를 그대로 한 번 더(같은 필기를 두 군데에서 보고 쓴다), 이미 열려 있는 다른 문서, 새로 열 문서
        val popup = PopupMenu(this, anchor)
        if (t.pdf != null && t.ink != null) popup.menu.add(0, SPLIT_SAME, 0, "지금 문서를 둘로 나눠 보기")
        others.forEachIndexed { i, d -> popup.menu.add(0, i, i + 1, d.name) }
        if (docs.size < MAX_TABS) popup.menu.add(0, SPLIT_OTHER, others.size + 1, "다른 문서 나눠 보기…")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                SPLIT_SAME -> beginSplit(t)
                SPLIT_OTHER -> askSplitDocument()
                else -> others.getOrNull(item.itemId)?.let { beginSplit(it) }
            }
            true
        }
        popup.show()
    }

    /** 열려 있는 문서가 하나뿐이면 탐색기에서 둘째 칸에 띄울 문서를 고른다 (골라 열면 [openTab]이 분할 보기를 켠다) */
    private fun askSplitDocument() {
        if (docs.size >= MAX_TABS) {
            toast("문서는 ${MAX_TABS}개까지 열 수 있습니다. 탭을 하나 닫아 주세요.")
            return
        }
        toast("둘째 칸에 띄울 문서를 골라 주세요.")
        pendingSplit = true
        pickAnotherDocument()
    }

    /** 분할 보기를 켠다: 지금 문서는 첫 칸에 두고 [second]를 둘째 칸에 띄운다 (고른 칸은 그대로) */
    private fun beginSplit(second: DocTab) {
        if (split) return
        textEditor.commit()
        split = true
        val a = panes[0]
        val b = panes[1]
        b.view.copyToolsFrom(a.view)
        b.view.twoPage = a.view.twoPage
        b.view.readOnly = readMode
        b.view.inkHidden = viewMode.inkHidden
        splitHost.split = true
        showIn(b, second)
        updateFocusBars()
        tools.refreshOverlayInsets()
        updateActions()
    }

    /** 분할 보기를 끝낸다: [keep] 칸의 문서만 남기고 (첫 칸으로 옮기고) 다른 칸 문서는 탭으로만 남는다 */
    private fun endSplit(keep: ViewerPane) {
        if (!split) return
        textEditor.commit()
        val a = panes[0]
        val b = panes[1]
        val drop = if (keep === a) b else a
        if (focused !== keep) keep.view.copyToolsFrom(focused.view)
        drop.view.clearSelection()
        drop.view.clearLaser()
        // 같은 문서를 두 칸에 띄웠었다면 닫는 칸이 보던 자리를 기억해 두었다가, 다시 나눌 때 둘째 칸이 거기서 열게 한다
        // (남는 칸이 첫 칸으로 옮겨 오면서 showIn이 이 기억을 지우므로 아래에서 다시 넣는다)
        val sameDoc = drop.tab === keep.tab
        val dropState = drop.view.viewState()
        if (!sameDoc) drop.tab?.viewState = dropState
        else keep.tab?.let { it.splitViewState = dropState; rememberSplitPosition(it, dropState) }
        drop.view.clearDocument()
        drop.tab = null
        split = false
        splitHost.split = false
        if (keep === b) {
            // 문서 화면은 첫 칸이 맡으니 남은 문서를 첫 칸으로 옮긴다
            val t = b.tab
            t?.viewState = b.view.viewState()
            a.view.copyToolsFrom(b.view)
            b.view.clearDocument()
            b.tab = null
            a.tab = t
            if (t != null) showIn(a, t)
        }
        if (sameDoc) a.tab?.let { it.splitViewState = dropState; rememberSplitPosition(it, dropState) }
        focused = a
        textEditor.rebind(a.host, a.view)
        noteEditor.rebind(a.host, a.view)
        current = a.tab
        updateFocusBars()
        a.tab?.let { docTabs.select(docs.indexOf(it), notify = false) }
        syncPagePanel()
        syncProgress()
        tools.refreshOverlayInsets()
        updateActions()
    }

    // ================= 저장 =================

    /** '직선으로', '지수로', '원으로' (받침이 없거나 ㄹ받침이면 '로') */
    private fun withRo(word: String): String {
        val last = word.lastOrNull() ?: return word
        if (last !in '가'..'힣') return word + "로"
        val jong = (last - '가') % 28
        return word + if (jong == 0 || jong == 8) "로" else "으로"
    }

    // ================= 글 넣기 =================
    // 글 도구로 쪽을 누르면 그 자리에 글 상자가 생기고 바로 친다 (InlineTextEditor).
    // 글자 크기는 글 상자를 치는 동안 뜨는 서식 줄의 크기 칸으로 고른다.

    /** 새 글 상자의 기본 글 크기 (pt) */
    private val defaultTextSize = 20f

    private fun onTextTap(page: Int, x: Float, y: Float, existing: Stroke?) {
        // 글 상자를 치는 중이면 상자 밖을 누른 것: 그 글만 넣고 끝낸다
        if (textEditor.isEditing) {
            textEditor.commit()
            return
        }
        textEditor.start(page, x, y, existing, defaultTextSize, docView.penColor)
    }

    // ================= 옵션 (⋮ ▸ 옵션, 툴바 손잡이 톡) =================
    // 상단 툴바(탭 줄 오른쪽) 아이콘, 하단 툴바(도구) 아이콘 보이기·숨기기와 편의 옵션 켜고 끄기

    /** 상단 툴바 단추: prefs에 남기는 이름, 옵션 창에 보일 이름, 단추, 아이콘 */
    private class TopAction(val key: String, val label: String, val button: () -> View, val icon: Int)

    private val topActions by lazy {
        listOf(
            TopAction("undo", "실행 취소", { undoButton }, R.drawable.ic_undo),
            TopAction("redo", "다시 실행", { redoButton }, R.drawable.ic_redo),
            TopAction("save", "저장", { saveButton }, R.drawable.ic_save),
            TopAction("insert", "삽입", { insertButton }, R.drawable.ic_insert),
            TopAction("wrong", "스크랩", { wrongButton }, R.drawable.ic_scrap),
            TopAction("view", "보기 (메뉴)", { viewMenuButton }, R.drawable.ic_view_menu),
            TopAction("twoPage", "양쪽 보기", { twoPageButton }, R.drawable.ic_two_page),
            TopAction("split", "분할 보기", { splitButton }, R.drawable.ic_split_view),
            TopAction("pages", "페이지 관리", { pagesButton }, R.drawable.ic_page_panel),
            TopAction("overview", "쪽 한눈에 보기", { overviewButton }, R.drawable.ic_grid_view),
            TopAction("readMode", "읽기 모드", { readModeButton }, R.drawable.ic_write_mode),
            TopAction("fullscreen", "전체 화면", { fullscreenButton }, R.drawable.ic_fullscreen),
        )
    }

    /** 옵션에서 끌어 바꾼 차례(prefs topOrder)대로 늘어놓은 상단 단추들 */
    private fun orderedTopActions(): List<TopAction> {
        val saved = prefs.getString("topOrder", null)?.split(',')?.mapNotNull { k -> topActions.firstOrNull { it.key == k } }?.distinct().orEmpty()
        return saved + topActions.filter { a -> saved.none { it.key == a.key } }
    }

    /** 상단 단추들을 저장한 차례로 다시 늘어놓는다 (⋮ 단추는 늘 맨 끝) */
    private fun applyActionOrder() {
        val buttons = orderedTopActions().map { it.button() }
        val box = buttons.firstOrNull()?.parent as? LinearLayout ?: return
        if (buttons.indices.all { box.getChildAt(it) === buttons[it] }) return
        for (b in buttons) box.removeView(b)
        buttons.forEachIndexed { i, b -> box.addView(b, i) }
        box.requestLayout()
    }

    /** 숨긴 상단 단추들. 처음엔 보기 단추들이 보기 ▾ 메뉴 안으로 들어가 있다 */
    private fun hiddenActions(): Set<String> =
        prefs.getString("hiddenActions", null)?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: VIEW_ACTION_KEYS

    /** 숨긴 상단 단추를 감춘다. 읽기 모드 중에는 끝낼 길이 필요해서 읽기 모드 단추는 늘 보인다 */
    private fun applyActionVisibility() {
        applyActionOrder()
        val hidden = hiddenActions()
        for (a in topActions) a.button().visibility = if (a.key in hidden && !(a.key == "readMode" && readMode)) View.GONE else View.VISIBLE
    }

    /** 상단 툴바 아이콘 크기 ([IconSize]): 단추 크기·안쪽 여백·탭 줄 높이를 배율에 맞춘다 */
    private fun applyTopIconSize() {
        val s = IconSize.scale(prefs.getInt("topIconSize", IconSize.DEFAULT))
        val d = resources.displayMetrics.density
        fun px(v: Float) = Math.round(v * d)
        val buttons = topActions.map { it.button() } + findViewById<View>(R.id.actionMore)
        for (b in buttons) {
            val lp = b.layoutParams
            lp.width = px(36f * s)
            if (lp is android.widget.LinearLayout.LayoutParams) {
                lp.marginStart = if (b.id == R.id.actionSave || b.id == R.id.actionMore) px(8f * s) else 0
            }
            lp.height = px(44f * s)
            b.layoutParams = lp
            b.setPadding(px(9f * s), px(13f * s), px(9f * s), px(13f * s))
        }
        findViewById<TabActionRow>(R.id.tabRow).rowHeightPx = px(maxOf(48f, 44f * s + 4f))
    }

    /** 툴바 아이콘 크기를 소·중·대로 고르는 항목. [key]에 번호를 남기고 [apply]로 바로 적용한다 */
    private fun iconSizeChoice(key: String, apply: () -> Unit) = OptionChoice(
        "아이콘 크기", IconSize.LABELS, IconSize.HINTS,
        { prefs.getInt(key, IconSize.DEFAULT) },
        { i ->
            prefs.edit().putInt(key, i).apply()
            apply()
        },
    )

    /**
     * 옵션 창: 편의 옵션 · 상단 툴바 · 하단 툴바 차례. [start]는 처음 펼칠 범주 ([OPTIONS_CONVENIENCE] 등)
     */
    private fun showOptionsDialog(start: Int = OPTIONS_CONVENIENCE) {
        fun icon(res: Int) = { getDrawable(res)?.mutate() }
        // 하단 툴바 단추에 지금 보이는 도구 아이콘 그대로 (단추가 없으면 [fallback])
        fun toolIcon(t: Tool, fallback: Int) = {
            tools.toolButtons[t]?.drawable?.constantState?.newDrawable()?.mutate() ?: getDrawable(fallback)?.mutate()
        }
        val top = OptionCategory(
            "상단 툴바", "탭 줄 오른쪽의 아이콘을 표시하거나 숨깁니다. 왼쪽 손잡이를 위아래로 끌어 순서를 바꿀 수 있습니다. ⋮(더 보기)는 늘 보입니다.",
            {
                orderedTopActions().map { a ->
                    OptionItem(icon(a.icon), a.label, { a.key !in hiddenActions() }, { on ->
                        val hidden = hiddenActions().toMutableSet()
                        if (on) hidden.remove(a.key) else hidden.add(a.key)
                        prefs.edit().putString("hiddenActions", hidden.joinToString(",")).apply()
                        applyActionVisibility()
                        true
                    })
                }
            },
            listOf(iconSizeChoice("topIconSize", ::applyTopIconSize)),
            onReorder = { from, to ->
                val keys = orderedTopActions().map { it.key }.toMutableList()
                keys.add(to, keys.removeAt(from))
                prefs.edit().putString("topOrder", keys.joinToString(",")).apply()
                applyActionOrder()
            },
        )
        // 하단 툴바 맨 앞의 실행 취소 (도구가 아니라 차례 바꾸기에 끼지 않는다: 목록의 첫 줄)
        val bottomUndo = OptionItem(icon(R.drawable.ic_undo), "실행 취소", { tools.undoShown() }, { on ->
            prefs.edit().putBoolean("showToolUndo", on).apply()
            tools.applyUndoVisibility()
            true
        }, "툴바 맨 앞의 실행 취소 단추입니다. 위 툴바까지 손을 뻗지 않고 바로 되돌립니다.")
        val bottom = OptionCategory(
            "필기 툴바", "펜·지우개 같은 도구 아이콘을 표시하거나 숨깁니다. 왼쪽 손잡이를 위아래로 끌어 순서를 바꿀 수 있습니다. 도구는 하나는 남겨 두어야 합니다.",
            { listOf(bottomUndo) + tools.toolNames.map { (t, name) ->
                // 보정 펜 아이콘은 직접 그리는 Drawable이라 복사할 수 없어서 새로 만든다
                OptionItem({
                    if (t == Tool.SHAPE) ShapePenDrawable(this).also { it.markColor = docView.penColor }
                    else tools.toolButtons[t]?.drawable?.constantState?.newDrawable()?.mutate()
                }, name, { t !in tools.hiddenTools() }, { on ->
                    val hidden = tools.hiddenTools().toMutableSet()
                    if (!on && tools.toolNames.count { it.first !in hidden } <= 1) {
                        toast("도구를 하나는 남겨 두어야 합니다.")
                        return@OptionItem false
                    }
                    if (on) hidden.remove(t) else hidden.add(t)
                    prefs.edit().putString("hiddenTools", hidden.joinToString(",") { it.name }).apply()
                    tools.applyToolVisibility()
                    true
                })
            } + OptionItem(icon(R.drawable.ic_ruler), "자", { tools.rulerShown() }, { on ->
                prefs.edit().putBoolean("showRuler", on).apply()
                tools.applyRulerVisibility()
                true
            }, "직선자·눈금자·각도기를 고르는 단추입니다. 끄면 툴바에서 사라집니다.") },
            listOf(iconSizeChoice("toolIconSize", tools::applyToolIconSize)),
            onReorder = { from, to ->
                val order = tools.toolNames.map { it.first }.toMutableList()
                // 맨 앞의 '실행 취소' 줄과 맨 끝의 '자' 줄은 차례를 바꾸지 않는다 (도구 줄은 1번부터)
                val f = from - 1
                val t = to - 1
                if (f !in order.indices || t !in order.indices) return@OptionCategory
                order.add(t, order.removeAt(f))
                tools.setToolOrder(order)
            },
        )
        val convenience = OptionCategory(
            "편의 옵션", "필기할 때 쓰는 편의 기능을 켜고 끕니다.",
            listOf(
                OptionItem(icon(R.drawable.ic_save), "자동으로 덮어쓰기 저장", { autoOverwriteOn() }, { on ->
                    prefs.edit().putBoolean(KEY_AUTO_OVERWRITE, on).apply()
                    docs.forEach { updateTabTitle(it) }
                    true
                }, "켜면 7분마다 그리고 앱을 나가거나 탭을 닫을 때, 저장하지 않은 필기를 물어보지 않고 원본 파일에 덮어씁니다. (새 노트·한글 문서는 해당 없음. 끄면 지금처럼 ‘저장’을 눌러야 합니다)"),
                OptionItem(icon(R.drawable.ic_scribble_erase), "긁어서 지우기", { docView.scribbleErase }, { on ->
                    docView.scribbleErase = on
                    prefs.edit().putBoolean("scribbleErase", on).apply()
                    true
                }, "펜으로 좌우나 위아래로 마구 긁으면 긁은 자리가 지워집니다."),
                OptionItem(icon(R.drawable.ic_hold_shape), "꾹 눌러 도형 보정", { docView.holdShape }, { on ->
                    for (p in panes) p.view.holdShape = on
                    prefs.edit().putBoolean("holdShape", on).apply()
                    true
                }, "펜으로 직선·원·삼각형·사각형·별을 그린 뒤 손을 떼지 말고 잠깐 멈추면 반듯한 도형으로 고쳐 줍니다. (그대로 떼면 확정, 다시 움직이면 원래 획으로)"),
                OptionItem(icon(R.drawable.ic_palm_erase), "손바닥 지우기", { docView.palmErase }, { on ->
                    docView.palmErase = on
                    prefs.edit().putBoolean("palmErase", on).apply()
                    true
                }, "손가락으로 쓰는 중 손바닥으로 문지르면 지워집니다."),
                OptionItem(icon(R.drawable.ic_pen_pencil_body), "펜 기울기 반영", { docView.penTilt }, { on ->
                    for (p in panes) p.view.penTilt = on
                    prefs.edit().putBoolean("penTilt", on).apply()
                    true
                }, "연필과 붓펜을 눕혀 쥐면 그만큼 넓게 칠해집니다. (기울기를 알려 주는 펜에서만)"),
                OptionItem(icon(R.drawable.ic_page_panel), "키보드·페달로 쪽 넘기기", { prefs.getBoolean("pageKeys", true) }, { on ->
                    prefs.edit().putBoolean("pageKeys", on).apply()
                    true
                }, "블루투스 키보드나 페이지 터너 페달의 ←/→, PageUp/PageDown, Space 키로 다음·이전 쪽으로 넘깁니다. (Shift+Space는 이전 쪽, 글을 치는 중에는 쓰지 않습니다)"),
                OptionItem(icon(R.drawable.ic_fullscreen), "아래 탐색 바 숨기기", { prefs.getBoolean(KEY_HIDE_NAV_BAR, false) }, { on ->
                    prefs.edit().putBoolean(KEY_HIDE_NAV_BAR, on).apply()
                    applyNavBarHidden()
                    true
                }, "켜면 문서를 보는 동안 화면 아래의 탐색 바(뒤로·홈·최근 앱)를 숨겨, 태블릿에서 필기하던 손바닥이 탐색 바를 잘못 누르지 않게 합니다. 아래 가장자리에서 밀어 올리면 잠깐 나타납니다."),
                OptionItem(icon(R.drawable.ic_timer_play), "발표 타이머", { prefs.getBoolean(KEY_PRESENT_TIMER, false) }, { on ->
                    prefs.edit().putBoolean(KEY_PRESENT_TIMER, on).apply()
                    true
                }, "켜면 ‘보기 ▾ ▸ 발표 시작’을 누를 때 경과 시간을 재는 타이머가 함께 시작되고, 발표를 끝내면 걸린 시간을 알려 줍니다. (이미 타이머가 돌고 있으면 그대로 둡니다)"),
                OptionItem(icon(R.drawable.ic_page_panel), "발표 중 쪽 번호 표시", { prefs.getBoolean(KEY_PRESENT_PAGE, false) }, { on ->
                    prefs.edit().putBoolean(KEY_PRESENT_PAGE, on).apply()
                    if (presenting) flashPageLabel()
                    true
                }, "켜면 발표 중 화면 아래에 ‘3 / 20’ 같은 쪽 번호를 계속 보여 줍니다. 끄면 발표 중에는 쪽 번호를 띄우지 않습니다."),
                OptionItem(icon(R.drawable.ic_text_underline), "글자 기반 주석", { tools.textMarkupOn() }, { on ->
                    prefs.edit().putBoolean("textMarkup", on).apply()
                    tools.onTextMarkupChanged()
                    if (!on) for (p in panes) p.view.textMark = TextMark.NONE
                    true
                }, "켜면 형광펜 단추의 펼침 창에 글자 형광펜·밑줄·취소선·복사가 생깁니다. PDF 본문 글자를 끌면 글줄에 맞게 붙습니다. (스캔한 PDF는 글자가 없어 안 됩니다)"),
            ),
            listOf(
                OptionChoice(
                    "페이지 넘김 방향",
                    listOf("세로 스크롤", "가로 넘김"),
                    listOf(
                        "쪽을 위아래로 이어 붙여 손가락으로 쓸어 내려 봅니다.",
                        "한 쪽(양쪽 보기면 두 쪽)이 화면에 꼭 맞게 보이고, 옆으로 쓸면 한 쪽씩 넘어갑니다. 확대하면 쪽 안을 자유롭게 움직입니다.",
                    ),
                    { if (docView.horizontal) 1 else 0 },
                    { i -> setHorizontalFlow(i == 1) },
                    icon = icon(R.drawable.ic_page_flow),
                    icons = listOf(icon(R.drawable.ic_flow_vertical), icon(R.drawable.ic_flow_horizontal)),
                ),
                OptionChoice(
                    "펜 옆 버튼을 누른 채 쓸 때",
                    PenInputRules.ButtonAction.entries.map { it.label },
                    PenInputRules.ButtonAction.entries.map { it.hint },
                    { docView.penButtonAction.ordinal },
                    { i ->
                        val action = PenInputRules.ButtonAction.entries[i]
                        for (p in panes) p.view.penButtonAction = action
                        prefs.edit().putString("penButton", action.name).apply()
                    },
                    icon = toolIcon(Tool.PEN, R.drawable.ic_pen),
                    // 지우개·선택·레이저는 하단 툴바에 있는 그 도구 아이콘 그대로
                    icons = PenInputRules.ButtonAction.entries.map { a ->
                        when (a) {
                            PenInputRules.ButtonAction.ERASER -> toolIcon(Tool.ERASER, R.drawable.ic_eraser_stroke)
                            PenInputRules.ButtonAction.LASSO -> toolIcon(Tool.LASSO, R.drawable.ic_lasso)
                            PenInputRules.ButtonAction.LASER -> toolIcon(Tool.LASER, R.drawable.ic_laser)
                            PenInputRules.ButtonAction.SWAP -> icon(R.drawable.ic_tool_swap)
                        }
                    },
                ),
            ),
        )
        OptionsDialog(this, listOf(convenience, top, bottom)) {
            prefs.edit().remove("topOrder").remove("hiddenActions").remove("hiddenTools").remove("showRuler").remove("showToolUndo").remove("topIconSize").remove("toolIconSize").putBoolean("scribbleErase", true).putBoolean("palmErase", true).apply()
            docView.scribbleErase = true
            docView.palmErase = true
            for (p in panes) {
                p.view.penButtonAction = PenInputRules.ButtonAction.ERASER
                p.view.penTilt = true
                p.view.holdShape = true
            }
            prefs.edit().remove("holdShape").remove("penButton").remove("penTilt").remove("textMarkup").remove("textMark").remove("pageKeys").remove(KEY_AUTO_OVERWRITE).remove(KEY_PRESENT_TIMER).remove(KEY_PRESENT_PAGE).apply()
            setHorizontalFlow(false)
            tools.onTextMarkupChanged()
            for (p in panes) p.view.textMark = TextMark.NONE
            tools.setToolOrder(emptyList())
            applyActionVisibility()
            tools.applyToolVisibility()
            tools.applyRulerVisibility()
            tools.applyUndoVisibility()
            applyTopIconSize()
            tools.applyToolIconSize()
        }.show(start)
    }

    /**
     * 옵션 ▸ 페이지 넘김 방향: 세로 스크롤(기본) ↔ 가로 넘김. 보던 쪽은 그대로 두고 쪽 배치만 바꾼다.
     * 다른 탭에 적어 둔 스크롤 위치는 방향이 달라 뜻이 없어지므로 버린다 (그 탭은 첫 쪽부터 열린다)
     */
    private fun setHorizontalFlow(on: Boolean) {
        // 처음 여는 문서는 마지막에 고른 방향으로
        prefs.edit().putBoolean("horizontalFlow", on).apply()
        val t = current ?: return
        if (t.horizontal != on) {
            t.horizontal = on
            saveViewSettings(t)
        }
        if (presenting || docView.horizontal == on) return
        textEditor.commit()
        t.splitViewState = null
        for (p in panesOf(t)) p.view.horizontal = on
        updateActions()
    }

    /** 이 문서를 보던 방식(읽기 모드·페이지 넘김 방향)을 최근 목록에 적는다. 다음에 열면 이대로 시작한다 */
    private fun saveViewSettings(t: DocTab) {
        if (t.review != null) return
        Recents.setViewSettings(this, t.uri.toString(), t.viewMode.name, t.horizontal)
    }

    /** 시스템이 메모리를 아껴 달라고 하면 각 칸의 쪽 그림·획 경로 캐시를 줄인다 */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        for (p in panes) p.view.trimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            for (t in docs) if (panesOf(t).isEmpty()) t.ink?.releaseCaches()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** 되돌릴 수 있는 일을 알리고, 6초 안에는 '실행 취소'로 바로 되돌리게 한다 (위 실행 취소 단추와 같은 일) */
    private fun undoNotice(msg: String) = Notice.show(this, msg) { undoButton.performClick() }

    companion object {
        /** 원본·화면용 PDF를 동시에 고치는 것은 둘을 합친 크기가 이 이하일 때만 (메모리) */
        private const val PARALLEL_EDIT_MAX_BYTES = 40L shl 20
        /** 이 크기 이상의 PDF에 필기가 들어 있고 보관본이 없으면, 필기를 읽는 동안 문서부터 먼저 보여 준다 */
        private const val DEFER_INK_BYTES = 4L shl 20
        /** 넘기지 않은 채 이만큼(ms) 지나면 쪽 번호가 흐려지며 사라진다 */
        private const val PAGE_LABEL_SHOW_MS = 2500L

        /** 옵션 '자동으로 덮어쓰기 저장' (기본은 끔)과 그 간격 */
        private const val KEY_AUTO_OVERWRITE = "autoOverwrite"
        private const val DRAW_LOTS_URL = "https://leejsool.github.io/bbobki/"
        private const val AUTO_OVERWRITE_MS = 7 * 60_000L

        /** 발표 옵션 (둘 다 기본은 끔) */
        private const val KEY_PRESENT_TIMER = "presentTimer"
        private const val KEY_PRESENT_PAGE = "presentPageNumber"
        private const val KEY_HIDE_NAV_BAR = "hideNavBar"

        /** 전체 화면 끝내기 단추(40dp) / 발표 중 도구 단추까지 둘(40dp×2) 옆으로 타이머 칩을 비키는 거리 (dp) */
        private const val EXIT_BUTTON_INSET_DP = 52
        private const val PRESENT_BUTTONS_INSET_DP = 100
        private const val PAGE_LABEL_FADE_MS = 400L
        const val EXTRA_WRITABLE = "writable"
        /** 앱의 파일 탐색기에서 연 문서 */
        const val EXTRA_FROM_BROWSER = "fromBrowser"
        /** 탐색기의 '새 노트'로 만든 빈 문서 (처음 저장할 때 저장 위치를 고른다) */
        const val EXTRA_NEW_NOTE = "newNote"
        /** 탐색기에서 고른 복구할 자동 저장본의 이름표 ([DraftMeta.id]) */
        const val EXTRA_DRAFT = "draft"
        /** 탐색기의 '오늘 복습'에서 연 문서: 열리면 오늘 복습할 오답을 바로 복습한다 */
        const val EXTRA_START_REVIEW = "startReview"
        /** 다른 앱 화면 가져오기로 찍은 PNG 경로 (새 쪽으로 넣는다) */
        const val EXTRA_CAPTURE = "capture"
        /** true면 찍은 화면에서 네모로 부분을 골라 그 부분만 넣는다 */
        const val EXTRA_CAPTURE_REGION = "captureRegion"
        private const val MAX_TABS = 6
        /** 옵션 창 범주의 차례 */
        const val OPTIONS_CONVENIENCE = 0
        const val OPTIONS_TOP_BAR = 1
        const val OPTIONS_BOTTOM_BAR = 2
        /** 보기 ▾ 메뉴로 모은 상단 단추들의 이름표 ([TopAction.key]) */
        private val VIEW_ACTION_KEYS = setOf("twoPage", "split", "pages", "overview", "readMode", "fullscreen")
        /** 분할 보기 단추 메뉴: 지금 문서를 그대로 / 다른 문서 열기 (그 밖의 번호는 열려 있는 다른 문서의 순서) */
        private const val SPLIT_SAME = 1000
        private const val SPLIT_OTHER = 1001
        /** 넣는 그림의 긴 변 최대 픽셀 */
        private const val MAX_IMAGE_PX = 2048
        /** 링크 넣기로 넣은 글의 색 (파란 밑줄) */
        private val LINK_COLOR = Color.parseColor("#1A5FD0")
        private val TAB_ICON_GRAY = Color.parseColor("#9E9E9E")
        /** 오답 복습 탭 아이콘 색 */
        private val REVIEW_TAB_COLOR = Color.parseColor("#E8710A")
        /** 열려 있는 탭 수 (탐색기의 '열린 문서' 버튼용) */
        var openTabs = 0
            private set
        /** 열려 있는 탭의 문서 주소 (탐색기가 '복구할 필기'에서 이미 열린 것을 빼려고) */
        var openUris: Set<String> = emptySet()
            private set
        /** 탐색기에서 고른 열린 탭 번호: 그 탭으로 돌아간다 ('새 탭'은 그대로 둔 채) */
        const val EXTRA_SELECT_TAB = "selectTab"
        /** 탭 줄 맨 뒤 '새 탭'의 이름 */
        const val NEW_TAB_TITLE = "새 탭"
        /** 탐색기의 '새 탭' 화면 위에 그대로 그리는 열린 문서 탭들 (＋를 누를 때·뷰어가 뒤로 갈 때 새로 적는다) */
        var tabSnapshot: List<OpenTabInfo> = emptyList()
            private set
        /** ＋로 연 '새 탭'이 아직 문서를 고르지 않은 채 열려 있다 (뷰어와 탐색기가 함께 본다) */
        var newTabOpen = false

        /** 화면을 바꿀 때 움직임 없이 (뷰어 탭 줄과 탐색기의 '새 탭'이 한 화면처럼 보이게) */
        fun noAnimation(ctx: android.content.Context) = android.app.ActivityOptions.makeCustomAnimation(ctx, 0, 0).toBundle()
    }

    /** 탐색기가 그리는 열린 탭 하나 */
    class OpenTabInfo(val name: String, val icon: Int, val tint: Int, val unsaved: Boolean, val dot: Boolean = false)
}
