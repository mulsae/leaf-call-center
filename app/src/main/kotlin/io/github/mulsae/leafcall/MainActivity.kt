// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.mulsae.leafcall.Contact.Provider
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var store: ContactStore
    private lateinit var links: AppLinks
    private lateinit var avatars: BotAvatars
    private lateinit var shortcuts: BotShortcuts
    private var pickingAvatarFor: String? = null
    private var avatarImporting = false
    private var recentTitle: TextView? = null
    private var statusView: TextView? = null
    private var elapsedView: TextView? = null
    private var hangUpView: View? = null
    private var displayedCall: String? = null
    private val timer = Handler(Looper.getMainLooper())
    private val refreshStatus = Runnable(::updateStatus)
    private lateinit var page: FrameLayout
    private var scroll: ScrollView? = null
    private var settingsScroll: ScrollView? = null
    private var showingSettings = false
    private var savedDashboardOffset = 0
    private var savedSettingsOffset = 0
    private var settingsBackCallback: OnBackInvokedCallback? = null
    private var twoColumns = false

    @Suppress("DEPRECATION") // The View layout also supports Android 11–14.
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = ContactStore(this)
        links = AppLinks(this)
        avatars = BotAvatars(applicationContext)
        shortcuts = BotShortcuts(this, avatars)
        pickingAvatarFor = state?.getString("pickingAvatarFor")
        showingSettings = state?.getBoolean("showingSettings") == true
        savedDashboardOffset = state?.getInt("dashboardOffset") ?: 0
        savedSettingsOffset = state?.getInt("settingsOffset") ?: 0
        page = FrameLayout(this).apply { setBackgroundColor(PAPER) }
        setContentView(page)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            page.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            page.requestApplyInsets()
        }
        syncBackCallback()
    }

    override fun onResume() {
        super.onResume()
        CallAccessibilityService.cancel()
        CallAccessibilityService.onReadyChanged = ::render
        render()
        handleEntry()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun handleEntry() {
        val key = PinnedBotActivity.takePendingKey()
        if (key != null) {
            closeSettings()
            val contact = store.contacts().firstOrNull { it.key == key && it.botId.isNotEmpty() }
            if (contact == null) toast("삭제한 Grok Bot 연락처예요.") else launch(contact, startCall = true)
            return
        }
        val incoming = intent
        if (incoming.action != Intent.ACTION_SEND || incoming.type != "text/plain") return
        setIntent(Intent(Intent.ACTION_MAIN))
        val id = incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let(SharedBotLink::botId)
        if (id == null) {
            toast("공유한 텍스트에서 Grok Bot 링크 하나를 찾을 수 없어요.")
            return
        }
        closeSettings()
        val existing = store.contacts().firstOrNull { it.botId == id }
        editBot(existing, sharedId = id)
    }

    override fun onPause() {
        CallAccessibilityService.onReadyChanged = null
        timer.removeCallbacks(refreshStatus)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pickingAvatarFor", pickingAvatarFor)
        outState.putBoolean("showingSettings", showingSettings)
        outState.putInt("dashboardOffset", scroll?.scrollY ?: savedDashboardOffset)
        outState.putInt("settingsOffset", settingsScroll?.scrollY ?: savedSettingsOffset)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Android 10–12 use the framework Back callback")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (showingSettings) closeSettings() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            settingsBackCallback?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
        }
        super.onDestroy()
    }

    private fun render() {
        timer.removeCallbacks(refreshStatus)
        recentTitle = null
        statusView = null
        elapsedView = null
        hangUpView = null
        displayedCall = null
        if (showingSettings) {
            renderSettings()
            return
        }
        val previousOffset = scroll?.scrollY ?: savedDashboardOffset
        val configuration = resources.configuration
        val width = configuration.screenWidthDp
        twoColumns = width >= 342 && configuration.fontScale <= 1.25f
        page.removeAllViews()
        val scroller = ScrollView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        scroll = scroller
        page.addView(scroller)

        val centered = FrameLayout(this)
        scroller.addView(centered)
        val content = column().apply { setPadding(dp(22), dp(20), dp(22), dp(24)) }
        centered.addView(content, FrameLayout.LayoutParams(
            if (width > 650) dp(650) else MATCH,
            WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ))

        content.addView(header())
        val recent = store.recent()
        if (recent != null && links.installed(recent.provider)) {
            content.gap(18)
            content.addView(recentPanel(recent))
        }

        val bots = mutableListOf<View>()
        val assistants = mutableListOf<View>()
        val chats = mutableListOf<View>()
        for (contact in store.contacts()) {
            when (contact.provider) {
                Provider.BOT -> bots.add(contactCard(contact))
                Provider.DOT, Provider.DUET -> assistants.add(contactCard(contact))
                else -> chats.add(contactCard(contact))
            }
        }
        bots.add(card("+", "봇 추가", "내 Grok Bot 연결") { editBot(null) })
        section(content, "Grok Bot", bots)
        section(content, "개인 에이전트", assistants)
        section(content, "일반 음성 대화", chats)
        scroller.post { scroller.scrollTo(0, previousOffset) }
        updateStatus()
    }

    private fun header(): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val icon = ImageView(context).apply { setImageResource(R.drawable.ic_leafcall) }
        addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(9) })
        addView(label("Leaf Call Center", 23, bold = true).apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(action("설정", click = ::openSettings))
    }

    private fun section(parent: LinearLayout, title: String, items: List<View>) {
        parent.gap(22)
        parent.addView(label(title, 18, bold = true).apply { isAccessibilityHeading = true })
        for (cards in items.chunked(if (twoColumns) 2 else 1)) {
            parent.gap(8)
            parent.addView(LinearLayout(this).apply {
                addView(cards.first(), LinearLayout.LayoutParams(0, MATCH, 1f))
                if (twoColumns) {
                    addView(cards.getOrNull(1) ?: View(context),
                        LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = dp(8) })
                }
            })
        }
    }

    private fun recentPanel(contact: Contact): View = column().apply {
        background = box(INK, INK, 0, 14)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        val sectionLabel = label("최근에 연 앱", 13, PAPER)
        recentTitle = sectionLabel
        addView(sectionLabel)
        gap(8)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(avatar(contact, onDark = true), LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(12) })
            addView(column().apply {
                addView(label(contact.name, 22, PAPER, bold = true))
                if (contact.provider == Provider.BOT) {
                    displayedCall = contact.key
                    val status = label("", 15, PAPER).apply {
                        visibility = View.GONE
                        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    }
                    statusView = status
                    addView(status)
                    val elapsed = label("", 27, PAPER, bold = true).apply {
                        visibility = View.GONE
                        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                    }
                    elapsedView = elapsed
                    addView(elapsed)
                }
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })
        gap(10)
        addView(LinearLayout(context).apply {
            addView(action("돌아가기", dark = true) { launch(contact, startCall = false) })
            if (CallAccessibilityService.ready && endRule(contact.provider).isNotBlank()) {
                val hangUp = action("끊기", dark = true) { endCall(contact) }.apply {
                    setTextColor(INK)
                    minWidth = dp(72)
                    background = selectable(PAPER, DIVIDER, PAPER, 8)
                }
                hangUpView = hangUp
                addView(hangUp,
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
            }
        })
    }

    private fun contactCard(contact: Contact): View {
        val provider = contact.provider
        val detail = when {
            !links.installed(provider) -> if (provider.web.isEmpty()) "Play 스토어" else "웹에서 열기"
            provider == Provider.DUET -> "Duet 열기"
            canStart(contact) && CallAccessibilityService.ready -> "통화 시작"
            provider == Provider.BOT -> if (contact.botId.isEmpty()) "봇 목록 열기" else "봇 채팅 열기"
            provider == Provider.DOT -> "앱에서 Dot 열기"
            else -> "앱에서 음성 모드 열기"
        }
        val edit: (() -> Unit)? = if (contact.botId.isNotEmpty()) ({ manageBot(contact) }) else null
        val face = if (provider == Provider.BOT) avatars.read(contact.key) else null
        return card(provider.mark, contact.name, detail, face, edit) { launch(contact, startCall = true) }
    }

    private fun canStart(contact: Contact): Boolean {
        val provider = contact.provider
        val needsAnchor = provider == Provider.BOT || provider == Provider.DOT
        return startRule(provider).isNotBlank() && (!needsAnchor || anchor(contact).isNotBlank())
    }

    private fun startRule(provider: Provider) = store.rule(provider, "start", provider.start)
    private fun endRule(provider: Provider) = store.rule(provider, "end", provider.end)

    private fun connectedRule() = store.rule(Provider.BOT, "connected", "Voice chat | Connected | 음성 채팅 | 음성 대화 | 통화 중 | 연결됨")

    private fun grokControls(contact: Contact): GrokCallControls? =
        if (contact.provider == Provider.BOT) {
            GrokCallControls(contact.key, startRule(Provider.BOT), endRule(Provider.BOT), connectedRule(), anchor(contact))
        } else null

    private fun updateStatus() {
        val view = statusView ?: return
        val call = GrokCallStatus.call?.takeIf { it.key == displayedCall }
        val title = if (call == null) "최근에 연 앱" else "통화 상태"
        recentTitle?.let { if (it.text.toString() != title) it.text = title }
        hangUpView?.visibility = if (call?.phase == GrokCallStatus.Phase.ENDED) View.GONE else View.VISIBLE
        if (call == null) {
            view.visibility = View.GONE
            elapsedView?.visibility = View.GONE
            return
        }

        val elapsed = call.elapsedSeconds()?.let(::formatElapsed)
        val description = when (call.phase) {
            GrokCallStatus.Phase.CONNECTING -> "연결 확인 중"
            GrokCallStatus.Phase.CONNECTED -> "연결 확인"
            GrokCallStatus.Phase.UNCONFIRMED -> "상태 확인 필요"
            GrokCallStatus.Phase.ENDED -> "통화 종료"
        }
        if (view.text.toString() != description) view.text = description
        view.visibility = View.VISIBLE
        elapsedView?.let { time ->
            val show = elapsed != null && call.phase != GrokCallStatus.Phase.UNCONFIRMED
            time.visibility = if (show) View.VISIBLE else View.GONE
            if (show && time.text.toString() != elapsed) {
                time.text = elapsed
                time.contentDescription = "경과 시간 $elapsed"
            }
        }
        if (call.phase == GrokCallStatus.Phase.CONNECTED) timer.postDelayed(refreshStatus, 5_000L)
    }

    private fun formatElapsed(seconds: Long): String = if (seconds >= 3_600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    }

    private fun anchor(contact: Contact): String =
        if (contact.botId.isEmpty()) store.rule(contact.provider, "anchor", "") else contact.anchor

    private fun launch(contact: Contact, startCall: Boolean) {
        CallAccessibilityService.cancel()
        val provider = contact.provider
        val attempt = if (startCall && provider != Provider.DUET) CallAttempt.begin(contact, end = false) else null
        if (!links.installed(provider)) {
            attempt?.route = "공식 앱 미설치"
            attempt?.result = "웹 또는 Play 스토어 열기"
            if (!links.openWeb(provider) && !links.store(provider)) {
                toast("이 기기에서 브라우저나 Play 스토어를 열 수 없어요.")
            }
            return
        }

        val routeToBot = startCall && contact.botId.isNotEmpty()
        val opened = links.openNative(contact, routeToBot)
        attempt?.route = if (routeToBot) "봇 링크" else "공식 앱"
        if (!opened) {
            if (!routeToBot || !links.openNative(contact, routeToBot = false)) {
                attempt?.result = "공식 앱 실행 실패"
                toast("공식 앱을 열 수 없어요.")
                return
            }
            attempt?.result = "봇 링크 실행 실패 · 앱 목록 열기"
            toast("봇 링크를 열 수 없어요. Grok Bot에서 봇을 선택하세요.")
        }

        store.setRecent(contact)
        if (opened && startCall && canStart(contact)) {
            CallAccessibilityService.request(
                provider.appId, startRule(provider),
                if (routeToBot) "" else store.rule(provider, "nav", ""),
                anchor(contact), end = false,
                grok = grokControls(contact), returnToDashboard = returnToDashboard(provider),
                attempt = attempt,
            )
        } else if (opened && attempt != null) {
            attempt.result = if (startRule(provider).isBlank()) "시작 버튼 이름을 설정해 주세요"
                else "채팅 상단 이름을 설정해 주세요"
        }
    }

    private fun endCall(contact: Contact) {
        CallAccessibilityService.cancel()
        val attempt = CallAttempt.begin(contact, end = true).apply { route = "공식 앱" }
        if (!links.openNative(contact, routeToBot = false)) {
            attempt.result = "공식 앱 실행 실패"
            toast("공식 앱을 열 수 없어요.")
            return
        }
        if (!CallAccessibilityService.ready) {
            attempt.result = "접근성 서비스 연결 필요"
            toast("공식 앱에서 끊기 버튼을 눌러 주세요.")
            return
        }
        val provider = contact.provider
        CallAccessibilityService.request(
            provider.appId, endRule(provider), navigation = "", anchor = "", end = true,
            grok = grokControls(contact), returnToDashboard = returnToDashboard(provider),
            attempt = attempt,
        )
    }

    private fun returnToDashboard(provider: Provider) =
        provider == Provider.BOT && store.grokBotReturnEnabled

    private fun card(
        mark: String, name: String, detail: String, photo: Bitmap? = null,
        edit: (() -> Unit)? = null, click: () -> Unit,
    ): View = FrameLayout(this).apply {
        val body = column().apply {
            minimumHeight = dp(120)
            setPadding(dp(13), dp(10), dp(13), dp(10))
            background = selectable(PAPER, SURFACE, INK, 12)
            val size = if (edit != null) 52 else 38
            addView(avatarMark(mark, photo), LinearLayout.LayoutParams(dp(size), dp(size)))
            gap(6)
            addView(label(name, 17, bold = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(label(detail, 13, MUTED))
            contentDescription = "$name, $detail"
            isFocusable = true
            setOnClickListener { click() }
            if (edit != null) setOnLongClickListener { edit(); true }
            for (index in 0 until childCount) {
                getChildAt(index).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        addView(body, FrameLayout.LayoutParams(MATCH, MATCH))
        if (edit != null) {
            val button = action("편집", click = edit).apply {
                minWidth = dp(48)
                contentDescription = "$name 편집"
            }
            addView(button, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(9)
                marginEnd = dp(12)
            })
        }
    }

    private fun openSettings() {
        savedDashboardOffset = scroll?.scrollY ?: savedDashboardOffset
        scroll = null
        showingSettings = true
        syncBackCallback()
        render()
    }

    private fun closeSettings() {
        if (!showingSettings) return
        settingsScroll = null
        savedSettingsOffset = 0
        showingSettings = false
        syncBackCallback()
        render()
    }

    private fun syncBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return
        val callback = settingsBackCallback
        if (showingSettings && callback == null) {
            val back = OnBackInvokedCallback { closeSettings() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
            settingsBackCallback = back
        } else if (!showingSettings && callback != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
            settingsBackCallback = null
        }
    }

    private fun renderSettings() {
        val previousOffset = settingsScroll?.scrollY ?: savedSettingsOffset
        page.removeAllViews()
        val scroller = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        settingsScroll = scroller
        page.addView(scroller)
        val centered = FrameLayout(this)
        scroller.addView(centered)
        val settings = column().apply { setPadding(dp(22), dp(20), dp(22), dp(22)) }
        val width = if (resources.configuration.screenWidthDp > 650) dp(650) else MATCH
        centered.addView(settings, FrameLayout.LayoutParams(width, MATCH, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        settings.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(action("‹", click = ::closeSettings).apply {
                textSize = 27f
                minWidth = dp(48)
                contentDescription = "콜센터로 돌아가기"
            })
            val title = label("설정", 25, bold = true).apply { isAccessibilityHeading = true }
            addView(title, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(13) })
        })

        val accessibility = if (CallAccessibilityService.ready) "연결됨" else "꺼짐"
        val autoReturn = if (store.grokBotReturnEnabled) "켜짐" else "꺼짐"
        settingsGroup(settings, "통화", listOf(
            settingRow("접근성 설정", accessibility, ::accessibilityInfo),
            settingRow("통화 중 콜센터로 복귀", autoReturn, ::returnSettings),
            settingRow("통화 버튼 이름 편집", click = ::chooseProvider),
            settingRow("최근 통화 버튼 진단", click = ::callDiagnostics),
        ))
        settingsGroup(settings, "연락처", listOf(settingRow("Grok Bot 연락처 편집", click = ::chooseBot)))
        settingsGroup(settings, "화면", listOf(settingRow("전자잉크 설정 안내", click = ::inkSettings)))
        settings.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        settings.gap(26)
        val version = label("${getString(R.string.app_name)} · v${appVersion()}", 14, MUTED)
        version.gravity = Gravity.CENTER
        settings.addView(version)
        scroller.post { scroller.scrollTo(0, previousOffset) }
    }

    private fun settingsGroup(parent: LinearLayout, name: String, rows: List<View>) {
        parent.gap(22)
        parent.addView(label(name, 16, bold = true).apply { isAccessibilityHeading = true })
        parent.gap(7)
        val group = column().apply {
            background = box(PAPER, INK, 1, 10)
            clipToOutline = true
            setPadding(dp(1), dp(1), dp(1), dp(1))
        }
        rows.forEachIndexed { index, row ->
            if (index > 0) {
                group.addView(View(this).apply { setBackgroundColor(DIVIDER) }, LinearLayout.LayoutParams(MATCH, dp(1)))
            }
            group.addView(row)
        }
        parent.addView(group)
    }

    private fun settingRow(name: String, state: String? = null, click: () -> Unit): View =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(58)
            setPadding(dp(14), dp(8), dp(13), dp(8))
            background = selectable(Color.TRANSPARENT, SURFACE, Color.TRANSPARENT, 0, weight = 0)
            addView(label(name, 16, bold = true), LinearLayout.LayoutParams(0, WRAP, 1f))
            if (state != null) {
                addView(label(state, 14, MUTED), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
            }
            addView(label("›", 23, MUTED), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(9) })
            contentDescription = if (state == null) name else "$name, $state"
            for (index in 0 until childCount) getChildAt(index).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = true
            setOnClickListener { click() }
        }

    private fun callDiagnostics() {
        AlertDialog.Builder(this).setTitle("최근 통화 버튼 진단")
            .setMessage(CallAttempt.latest?.details() ?: "통화 시작 또는 끊기를 누르면 여기에 결과가 표시돼요.")
            .setPositiveButton("닫기", null).show()
    }

    private fun inkSettings() {
        AlertDialog.Builder(this).setTitle("전자잉크 설정")
            .setMessage("Grok Bot·ChatGPT를 연 뒤 BOOX 제어 센터의 E Ink Center → 앱 최적화에서 글자 굵기, 배경 밝기, 새로 고침 모드를 앱별로 설정하세요. Leaf Call Center는 일반 모드에서 보기 좋게 구성했어요.")
            .setPositiveButton("닫기", null).show()
    }

    @Suppress("DEPRECATION") // PackageInfoFlags was added in Android 13.
    private fun appVersion(): String {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            packageManager.getPackageInfo(packageName, 0)
        }
        return info.versionName.orEmpty()
    }

    private fun returnSettings() {
        AlertDialog.Builder(this).setTitle("Grok Bot 통화 중 콜센터로 복귀")
            .setMessage("Grok Bot의 통화 화면을 확인하면 콜센터로 돌아옵니다. Grok Bot이 백그라운드에서 통화를 유지할 수 있는 기기에서 사용하세요.")
            .setNegativeButton("취소", null)
            .setPositiveButton(if (store.grokBotReturnEnabled) "끄기" else "켜기") { _, _ ->
                store.grokBotReturnEnabled = !store.grokBotReturnEnabled
                if (showingSettings) renderSettings()
            }.show()
    }

    private fun accessibilityInfo() {
        AlertDialog.Builder(this).setTitle("통화 버튼 연결")
            .setMessage("항목의 통화 시작이나 끊기를 누르면, 해당 공식 앱에서 설정한 버튼 이름이 정확히 한 번 일치할 때 대신 누릅니다. 이 앱은 화면 내용과 음성을 저장하거나 전송하지 않습니다. 이 기능을 끈 상태에서도 앱과 봇 목록을 열 수 있어요.")
            .setNegativeButton("닫기", null)
            .setPositiveButton("Android 설정 열기") { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.show()
    }

    private fun chooseProvider() {
        val providers = Provider.entries.filter { it != Provider.DUET }
        val names = providers.map { it.title }.toTypedArray()
        AlertDialog.Builder(this).setTitle("통화 버튼 이름 편집")
            .setItems(names) { _, index -> editRules(providers[index]) }.show()
    }

    private fun editRules(provider: Provider) {
        val form = form()
        form.addView(label("버튼에 표시되는 글자, 접근성 이름 또는 ID를 입력하세요. 여러 이름은 | 로 나눕니다.", 14, MUTED))
        val start = field(form, "시작 버튼", startRule(provider), 400)
        val end = field(form, "끊기 버튼", endRule(provider), 400)
        val nav = field(form, "먼저 누를 탭 또는 버튼 · 선택", store.rule(provider, "nav", ""), 120)
        val anchorLabel = when (provider) {
            Provider.BOT -> "기본 봇 화면 이름 · 시작 시 필수"
            Provider.DOT -> "Dot 화면 이름 · 시작 시 필수"
            else -> "화면 확인 이름 · 선택"
        }
        val anchor = field(form, anchorLabel, store.rule(provider, "anchor", ""), 120)
        val connected = if (provider == Provider.BOT) {
            field(form, "연결 상태 이름", connectedRule(), 400)
        } else null
        AlertDialog.Builder(this).setTitle("${provider.title} 통화 버튼").setView(wrap(form))
            .setNegativeButton("취소", null)
            .setPositiveButton("저장") { _, _ ->
                store.saveRules(provider, start.value(), end.value(), nav.value(), anchor.value(), connected?.value())
                render()
            }.show()
    }

    private fun chooseBot() {
        val bots = store.contacts().filter { it.botId.isNotEmpty() }
        val names = (bots.map { it.name } + "새 Grok Bot 추가").toTypedArray()
        AlertDialog.Builder(this).setTitle("Grok Bot 연락처")
            .setItems(names) { _, index -> bots.getOrNull(index)?.let(::manageBot) ?: editBot(null) }.show()
    }

    private fun manageBot(contact: Contact) {
        val choices = arrayOf("이름과 링크 편집", "얼굴 사진", "홈 화면에 추가")
        AlertDialog.Builder(this).setTitle(contact.name).setItems(choices) { _, selected ->
            when (selected) {
                0 -> editBot(contact)
                1 -> avatarSettings(contact)
                2 -> if (!shortcuts.pin(contact)) toast("이 홈 앱에서 바로가기 추가를 지원하는지 확인해 주세요.")
            }
        }.show()
    }

    private fun avatarSettings(contact: Contact) {
        val photo = avatars.read(contact.key)
        val content = form().apply {
            addView(avatarMark(contact.provider.mark, photo), LinearLayout.LayoutParams(dp(108), dp(108)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            })
            gap(12)
            addView(label("기기에 저장된 사진을 봇 카드와 통화 화면에 표시해요.", 15, MUTED))
        }
        val dialog = AlertDialog.Builder(this).setTitle("${contact.name} · 얼굴 사진").setView(content)
            .setNegativeButton("닫기", null)
            .setPositiveButton(if (photo == null) "사진 선택" else "사진 변경") { _, _ -> pickAvatar(contact) }
        if (photo != null) {
            dialog.setNeutralButton("기본 아이콘") { _, _ ->
                if (!avatarImporting && avatars.remove(contact.key)) {
                    shortcuts.update(contact)
                    render()
                }
            }
        }
        dialog.show()
    }

    private fun avatar(contact: Contact, onDark: Boolean = false): View =
        avatarMark(contact.provider.mark, avatars.read(contact.key), onDark)

    private fun avatarMark(mark: String, photo: Bitmap?, onDark: Boolean = false): View {
        if (photo == null) {
            return label(mark, 18, if (onDark) PAPER else INK, bold = true).apply {
                gravity = Gravity.CENTER
                background = box(if (onDark) INK else PAPER, if (onDark) PAPER else INK, 1, 8)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        return ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = box(PAPER, INK, 1, 7)
            clipToOutline = true
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageBitmap(photo)
        }
    }

    @Suppress("DEPRECATION") // Framework picker result avoids an extra library on Android 10.
    private fun pickAvatar(contact: Contact) {
        if (avatarImporting) return
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        pickingAvatarFor = contact.key
        try {
            startActivityForResult(picker, PICK_AVATAR)
        } catch (_: ActivityNotFoundException) {
            pickingAvatarFor = null
            toast("사진 선택 앱을 열 수 없어요.")
        }
    }

    @Deprecated("Framework callback used by the Android 10 document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_AVATAR) return
        val key = pickingAvatarFor
        pickingAvatarFor = null
        val uri = data?.data
        if (resultCode != RESULT_OK || key == null || uri == null || uri.scheme != "content") return

        avatarImporting = true
        Thread {
            val saved = avatars.save(key, uri)
            runOnUiThread {
                avatarImporting = false
                if (!isDestroyed) {
                    if (saved) {
                        store.contacts().firstOrNull { it.key == key }?.let(shortcuts::update)
                        render()
                    } else {
                        toast("얼굴 사진을 저장할 수 없어요.")
                    }
                }
            }
        }.start()
    }

    private fun editBot(existing: Contact?, sharedId: String = "") {
        val form = form()
        if (existing == null && sharedId.isEmpty()) {
            form.addView(label("공식 Grok Bot에서 봇 이름을 눌러 공유 → 링크 복사로 가져오세요.", 14, MUTED))
        }
        val name = field(form, "표시 이름", existing?.name.orEmpty(), 45)
        val link = field(form, "봇 ID 또는 공식 봇 링크", existing?.botId ?: sharedId, 512)
        val anchor = field(form, "공식 채팅 상단 이름 · 자동 시작에 사용", existing?.anchor.orEmpty(), 120)
        form.addView(label("화면 이름을 비워 두면 채팅만 엽니다.", 13, MUTED))
        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Grok Bot 추가" else "Grok Bot 편집")
            .setView(wrap(form)).setNegativeButton("취소", null).setPositiveButton("저장", null)
        if (existing != null) {
            builder.setNeutralButton("삭제") { _, _ ->
                AlertDialog.Builder(this).setMessage("${existing.name} 바로가기를 삭제할까요?")
                    .setNegativeButton("취소", null).setPositiveButton("삭제") { _, _ ->
                        if (avatarImporting) return@setPositiveButton
                        store.saveBot(null, existing.key)
                        avatars.remove(existing.key)
                        shortcuts.disable(existing)
                        render()
                    }.show()
            }
        } else {
            builder.setNeutralButton("저장 후 사진 선택", null)
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            fun save(pickPhoto: Boolean) {
                val displayName = name.value()
                if (displayName.isEmpty()) {
                    name.error = "이름을 입력하세요."
                    return
                }
                val id = try {
                    Contact.parseBotId(link.value())
                } catch (_: IllegalArgumentException) {
                    link.error = "봇 ID 또는 공식 봇 링크를 입력하세요."
                    return
                }
                val key = existing?.key ?: UUID.randomUUID().toString()
                val contact = Contact(key, Provider.BOT, displayName, id, anchor.value())
                store.saveBot(contact, key)
                shortcuts.update(contact)
                dialog.dismiss()
                render()
                if (pickPhoto) pickAvatar(contact)
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(pickPhoto = false) }
            if (existing == null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { save(pickPhoto = true) }
            }
        }
        dialog.show()
    }

    private fun field(form: LinearLayout, title: String, value: String, length: Int): EditText {
        form.gap(10)
        val edit = EditText(this).apply {
            id = View.generateViewId()
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            textSize = 16f
            filters = arrayOf(InputFilter.LengthFilter(length))
            setText(value)
            setSelectAllOnFocus(true)
        }
        form.addView(label(title, 14, bold = true).apply { labelFor = edit.id })
        form.addView(edit)
        return edit
    }

    private fun EditText.value() = text.toString().trim()

    private fun form(): LinearLayout = column().apply { setPadding(dp(22), dp(8), dp(22), dp(8)) }

    private fun wrap(form: LinearLayout) = ScrollView(this).apply { addView(form) }

    private fun action(text: String, dark: Boolean = false, click: () -> Unit): TextView {
        val foreground = if (dark) PAPER else INK
        return label(text, 14, foreground, bold = true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5))
            minHeight = dp(48)
            gravity = Gravity.CENTER
            background = selectable(if (dark) INK else PAPER, if (dark) MUTED else SURFACE, foreground, 8)
            isFocusable = true
            setOnClickListener { click() }
        }
    }

    private fun label(text: String, size: Int, color: Int = INK, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = size.toFloat()
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }

    private fun box(fill: Int, stroke: Int, weight: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(weight), stroke)
        }

    private fun selectable(normal: Int, active: Int, border: Int, radius: Int, weight: Int = 1): GradientDrawable =
        box(normal, border, weight, radius).apply {
            color = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(active, active, normal),
            )
        }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun LinearLayout.gap(amount: Int) {
        addView(View(context), LinearLayout.LayoutParams(1, dp(amount)))
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val INK = 0xff141414.toInt()
        private const val MUTED = 0xff484848.toInt()
        private const val SURFACE = 0xfff3f3f3.toInt()
        private const val DIVIDER = 0xffcecece.toInt()
        private const val PAPER = Color.WHITE
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        private const val PICK_AVATAR = 110
    }
}
