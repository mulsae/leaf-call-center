// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Rect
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
import android.view.ViewGroup
import android.view.WindowInsets
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.EditText
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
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
    private lateinit var thumbnails: AvatarThumbnails
    private lateinit var shortcuts: BotShortcuts
    private lateinit var transfer: SettingsTransfer
    private var pickingAvatarFor: String? = null
    private var avatarImporting = false
    private var recentTitle: TextView? = null
    private var statusView: TextView? = null
    private var elapsedView: TextView? = null
    private var hangUpView: View? = null
    private var displayedCall: String? = null
    private val timer = Handler(Looper.getMainLooper())
    private val accessibilityObserver = object : ContentObserver(timer) {
        override fun onChange(selfChange: Boolean) {
            if (resumed) render()
        }
    }
    private val refreshStatus = Runnable(::updateStatus)
    private val refreshThumbnails = Runnable(::updateThumbnails)
    private val avatarBounds = Rect()
    private var recentAvatar: Pair<View, AvatarThumbnails.Target>? = null
    private val grayscale = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    private lateinit var page: FrameLayout
    private lateinit var recentHost: LinearLayout
    private var dashboard: FrameLayout? = null
    private var scroll: ListView? = null
    private var dashboardCards: DashboardCards? = null
    private var dashboardRecent: DashboardRecent? = null
    private var settingsScroll: ScrollView? = null
    private var showingSettings = false
    private var savedDashboardOffset = 0
    private var savedDashboardRow = 0
    private var savedSettingsOffset = 0
    private var settingsBackCallback: OnBackInvokedCallback? = null
    private var resumed = false
    private var pressedControl: Press? = null

    private class Press(val view: View)

    private data class DashboardCards(
        val contacts: List<Contact>, val installed: Set<String>, val callable: Set<String>, val width: Int,
        val twoColumns: Boolean,
    )

    private data class DashboardRecent(val contact: Contact, val canHangUp: Boolean)

    private data class CardModel(
        val contact: Contact?, val symbol: Int, val name: String, val detail: String, val detailIcon: Int? = null,
    )

    private sealed interface DashboardRow {
        data class Heading(val title: String) : DashboardRow
        data class Cards(val cards: List<CardModel>) : DashboardRow
    }

    @Suppress("DEPRECATION") // The View layout also supports Android 11–14.
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = ContactStore(this)
        links = AppLinks(this)
        avatars = BotAvatars(applicationContext)
        thumbnails = AvatarThumbnails(avatars, dp(64).coerceIn(1, 128))
        shortcuts = BotShortcuts(this, avatars)
        transfer = SettingsTransfer(this, ::render)
        pickingAvatarFor = state?.getString("pickingAvatarFor")
        showingSettings = state?.getBoolean("showingSettings") == true
        savedDashboardOffset = state?.getInt("dashboardOffset") ?: 0
        savedDashboardRow = state?.getInt("dashboardRow") ?: 0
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
        resumed = true
        CallAccessibilityService.cancel()
        CallAccessibilityService.onReadyChanged = ::render
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
            false, accessibilityObserver)
        GrokCallStatus.onChanged = ::updateStatus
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
        resumed = false
        pressedControl?.let(::clearPress)
        contentResolver.unregisterContentObserver(accessibilityObserver)
        CallAccessibilityService.onReadyChanged = null
        GrokCallStatus.onChanged = null
        timer.removeCallbacks(refreshStatus)
        hideThumbnails()
        transfer.pause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pickingAvatarFor", pickingAvatarFor)
        outState.putBoolean("showingSettings", showingSettings)
        rememberDashboardPosition()
        outState.putInt("dashboardOffset", savedDashboardOffset)
        outState.putInt("dashboardRow", savedDashboardRow)
        outState.putInt("settingsOffset", settingsScroll?.scrollY ?: savedSettingsOffset)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Android 10–12 use the framework Back callback")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (showingSettings) closeSettings() else super.onBackPressed()
    }

    override fun onDestroy() {
        thumbnails.close()
        if (Build.VERSION.SDK_INT >= 33) {
            settingsBackCallback?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION") // Android 10 reports memory pressure through ComponentCallbacks2.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) thumbnails.trim()
    }

    private fun render() {
        page.keepScreenOn = store.keepScreenOn
        if (showingSettings) {
            timer.removeCallbacks(refreshStatus)
            hideThumbnails()
            renderSettings()
            return
        }
        val contacts = if (store.showPrimaryGrokBot) store.contacts() else store.contacts().filterNot {
            it.key == ContactStore.PRIMARY_BOT
        }
        val installed = Provider.entries.distinctBy { it.appId }.filter(links::installed).mapTo(mutableSetOf()) { it.appId }
        val ready = CallAccessibilityService.ready
        val startable = if (CallAccessibilityService.connection(this) != CallAccessibilityService.Connection.OFF) {
            Provider.entries.filterTo(mutableSetOf()) { it.appId in installed && startRule(it).isNotBlank() }
        } else emptySet()
        val callable = contacts.filter { it.provider in startable && hasRequiredAnchor(it) }
            .mapTo(mutableSetOf()) { it.key }
        val configuration = resources.configuration
        val width = configuration.screenWidthDp
        val cards = DashboardCards(contacts, installed, callable, width, width >= 342 && configuration.fontScale <= 1.25f)
        val rebuild = cards != dashboardCards
        if (rebuild) {
            buildDashboard(cards)
            dashboardCards = cards
        }

        val recent = store.recent()?.takeIf { it.provider.appId in installed }?.let { contact ->
            DashboardRecent(contact, contact.provider == Provider.BOT && ready && endRule(Provider.BOT).isNotBlank())
        }
        if (rebuild || recent != dashboardRecent) renderRecent(recent)
        val dashboardView = checkNotNull(dashboard)
        if (dashboardView.parent != page) {
            page.removeAllViews()
            page.addView(dashboardView)
            scroll?.let { it.setSelectionFromTop(savedDashboardRow.coerceAtMost(it.count - 1), savedDashboardOffset) }
        }
        updateStatus()
        updateThumbnails()
    }

    private fun buildDashboard(cards: DashboardCards) {
        rememberDashboardPosition()
        hideThumbnails()
        val scroller = ListView(this).apply {
            divider = null
            dividerHeight = 0
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setItemsCanFocus(true)
            setPadding(dp(22), 0, dp(22), dp(24))
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, scrollState: Int) = Unit
                override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) = queueThumbnails()
            })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> queueThumbnails() }
        }
        scroll = scroller
        dashboard = FrameLayout(this).apply {
            addView(scroller, FrameLayout.LayoutParams(
                if (cards.width > 650) dp(650) else MATCH, MATCH, Gravity.TOP or Gravity.CENTER_HORIZONTAL,
            ))
        }
        recentHost = column()
        scroller.addHeaderView(column().apply {
            gap(20)
            addView(header())
            addView(recentHost)
        })

        val favorites = mutableListOf<CardModel>()
        val bots = mutableListOf<CardModel>()
        val assistants = mutableListOf<CardModel>()
        val chats = mutableListOf<CardModel>()
        for (contact in cards.contacts) {
            val card = contactModel(contact, contact.provider.appId in cards.installed, contact.key in cards.callable)
            when (contact.provider) {
                Provider.BOT -> if (contact.favorite) favorites.add(card) else bots.add(card)
                Provider.DOT, Provider.DUET -> assistants.add(card)
                else -> chats.add(card)
            }
        }
        bots.add(CardModel(null, R.drawable.lucide_plus, "봇 추가", "내 Grok Bot 연결"))
        val columns = if (cards.twoColumns) 2 else 1
        val rows = buildList {
            for ((title, section) in listOf("즐겨찾기" to favorites, "Grok Bot" to bots,
                "개인 에이전트" to assistants, "일반 음성 대화" to chats)) {
                if (section.isEmpty()) continue
                add(DashboardRow.Heading(title))
                section.chunked(columns).forEach { add(DashboardRow.Cards(it)) }
            }
        }
        scroller.adapter = DashboardAdapter(rows, columns)
    }

    private fun rememberDashboardPosition() {
        val list = scroll ?: return
        if (dashboard?.parent != page) return
        val first = list.getChildAt(0) ?: return
        savedDashboardRow = list.firstVisiblePosition
        savedDashboardOffset = first.top - list.paddingTop
    }

    private fun renderRecent(recent: DashboardRecent?) {
        dashboardRecent = recent
        recentTitle = null
        statusView = null
        elapsedView = null
        hangUpView = null
        displayedCall = null
        recentAvatar = null
        recentHost.removeAllViews()
        if (recent != null) {
            recentHost.gap(18)
            recentHost.addView(recentPanel(recent.contact, recent.canHangUp))
        }
    }

    private fun header(): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(icon(R.drawable.ic_leafcall), LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
        addView(label(getString(R.string.app_name), 23, bold = true).apply { isAccessibilityHeading = true },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(8) })
        addView(action("설정", R.drawable.lucide_settings, click = ::openSettings))
    }

    private fun recentPanel(contact: Contact, canHangUp: Boolean): View = column().apply {
        background = box(INK, INK, 0, 14)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        val sectionLabel = label("최근에 연 앱", 14, PAPER, bold = true).apply {
            withIcon(R.drawable.lucide_history, PAPER, size = 17)
            isAccessibilityHeading = true
        }
        recentTitle = sectionLabel
        addView(sectionLabel)
        gap(8)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(recentAvatar(contact),
                LinearLayout.LayoutParams(dp(64), dp(64)).apply { marginEnd = dp(12) })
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
                        withIcon(R.drawable.lucide_clock, PAPER, size = 20)
                    }
                    elapsedView = elapsed
                    addView(elapsed)
                }
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })
        gap(10)
        addView(LinearLayout(context).apply {
            addView(action("돌아가기", R.drawable.lucide_external_link, foreground = PAPER, surface = INK) {
                launch(contact, startCall = false)
            })
            if (canHangUp) {
                val hangUp = action("끊기", R.drawable.lucide_phone_off) { endCall(contact) }.apply {
                    visibility = View.GONE
                }
                hangUpView = hangUp
                addView(hangUp,
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
            }
        })
    }

    private fun contactModel(contact: Contact, installed: Boolean, callable: Boolean): CardModel {
        val provider = contact.provider
        val (detail, detailIcon) = when {
            !installed && provider.web.isEmpty() -> "Play 스토어" to R.drawable.lucide_download
            !installed -> "웹에서 열기" to R.drawable.lucide_external_link
            provider == Provider.DUET -> "Duet 열기" to R.drawable.lucide_external_link
            callable -> "통화 시작" to R.drawable.lucide_phone
            provider == Provider.BOT && contact.botId.isEmpty() -> "봇 목록 열기" to R.drawable.lucide_external_link
            provider == Provider.BOT -> "봇 채팅 열기" to R.drawable.lucide_message_circle
            provider == Provider.DOT -> "앱에서 Dot 열기" to R.drawable.lucide_external_link
            else -> "앱에서 음성 모드 열기" to R.drawable.lucide_mic
        }
        return CardModel(contact, providerIcon(provider), contact.name, detail, detailIcon)
    }

    private fun providerIcon(provider: Provider): Int = when (provider) {
        Provider.BOT -> R.drawable.lucide_bot
        Provider.DOT -> R.drawable.lucide_orbit
        Provider.DUET -> R.drawable.lucide_sparkles
        Provider.CHATGPT -> R.drawable.lucide_audio_lines
        Provider.GROK -> R.drawable.lucide_audio_waveform
        Provider.CLAUDE -> R.drawable.lucide_mic
    }

    private fun canStart(contact: Contact): Boolean =
        startRule(contact.provider).isNotBlank() && hasRequiredAnchor(contact)

    private fun hasRequiredAnchor(contact: Contact): Boolean {
        val provider = contact.provider
        val needsAnchor = provider == Provider.BOT || provider == Provider.DOT
        return !needsAnchor || anchor(contact).isNotBlank()
    }

    private fun startRule(provider: Provider) = store.rule(provider, "start", provider.start)
    private fun endRule(provider: Provider) = store.rule(provider, "end", provider.end)

    private fun connectedRule() = store.rule(Provider.BOT, "connected", "Voice chat | Connected | 음성 채팅 | 음성 대화 | 통화 중 | 연결됨")

    private fun grokControls(contact: Contact): GrokCallControls? =
        if (contact.provider == Provider.BOT) {
            GrokCallControls(contact.key, startRule(Provider.BOT), endRule(Provider.BOT), connectedRule(), anchor(contact))
        } else null

    private fun updateStatus() {
        timer.removeCallbacks(refreshStatus)
        if (showingSettings || !resumed) return
        val view = statusView ?: return
        val call = GrokCallStatus.call?.takeIf { it.key == displayedCall }
        val title = if (call == null) "최근에 연 앱" else "통화 상태"
        recentTitle?.let {
            if (it.text.toString() != title) {
                it.text = title
                it.withIcon(if (call == null) R.drawable.lucide_history else R.drawable.lucide_phone, PAPER, size = 17)
            }
        }
        hangUpView?.visibility = if (call?.phase == GrokCallStatus.Phase.CONNECTED) View.VISIBLE else View.GONE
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
                attempt = attempt, waitForConnection = CallAccessibilityService.connection(this) == CallAccessibilityService.Connection.WAITING,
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
        val connection = CallAccessibilityService.connection(this)
        if (connection == CallAccessibilityService.Connection.OFF) {
            attempt.result = "접근성 서비스 연결 필요"
            toast("공식 앱에서 끊기 버튼을 눌러 주세요.")
            return
        }
        val provider = contact.provider
        CallAccessibilityService.request(
            provider.appId, endRule(provider), navigation = "", anchor = "", end = true,
            grok = grokControls(contact), returnToDashboard = returnToDashboard(provider),
            attempt = attempt, waitForConnection = connection == CallAccessibilityService.Connection.WAITING,
        )
    }

    private fun returnToDashboard(provider: Provider) =
        provider == Provider.BOT && store.grokBotReturnEnabled

    private inner class DashboardAdapter(private val rows: List<DashboardRow>, private val columns: Int) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): DashboardRow = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (getItem(position) is DashboardRow.Heading) 0 else 1

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = when (val row = getItem(position)) {
            is DashboardRow.Heading -> (convertView as? SectionHeading ?: SectionHeading()).apply { title.text = row.title }
            is DashboardRow.Cards -> (convertView as? CardRow ?: CardRow(columns)).apply {
                for (index in 0 until childCount) (getChildAt(index) as CardTile).bind(row.cards.getOrNull(index))
            }
        }
    }

    private inner class SectionHeading : LinearLayout(this@MainActivity) {
        val title = label("", 18, bold = true).apply { isAccessibilityHeading = true }

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(22), 0, 0)
            addView(title)
            addView(View(context).apply { setBackgroundColor(DIVIDER) },
                LayoutParams(0, dp(1), 1f).apply { marginStart = dp(11) })
        }
    }

    private inner class CardRow(columns: Int) : LinearLayout(this@MainActivity) {
        init {
            setPadding(0, dp(8), 0, 0)
            repeat(columns) { index ->
                addView(CardTile(), LayoutParams(0, MATCH, 1f).apply { if (index > 0) marginStart = dp(8) })
            }
        }
    }

    private inner class CardTile : LinearLayout(this@MainActivity) {
        private val symbol = icon(R.drawable.lucide_plus)
        private val picture = photoView().apply { visibility = View.GONE }
        val avatar = FrameLayout(context).apply {
            background = box(SURFACE, DIVIDER, 1, 10)
            addView(symbol, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            addView(picture, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        var thumbnail: AvatarThumbnails.Target? = null
            private set
        private val name = label("", 17, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            isDuplicateParentStateEnabled = true
            setTextColor(pressedColors(INK, PAPER))
        }
        private val detail = label("", 13, MUTED).apply {
            isDuplicateParentStateEnabled = true
            setTextColor(pressedColors(MUTED, PAPER))
            compoundDrawableTintList = pressedColors(MUTED, PAPER)
        }
        private var model: CardModel? = null

        init {
            orientation = VERTICAL
            minimumHeight = dp(126)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = selectable(PAPER, SURFACE, INK, 12, confirmed = Color.BLACK)
            addView(avatar, LayoutParams(dp(43), dp(43)))
            gap(7)
            addView(name)
            addView(detail)
            isFocusable = true
            setOnClickListener {
                val clicked = model ?: return@setOnClickListener
                val contact = clicked.contact
                if (contact == null) editBot(null) else showPress(this) { launch(contact, startCall = true) }
            }
            setOnLongClickListener {
                val contact = model?.contact?.takeIf { it.botId.isNotEmpty() } ?: return@setOnLongClickListener false
                manageBot(contact)
                true
            }
            for (index in 0 until childCount) getChildAt(index).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun bind(card: CardModel?) {
            if (model == card) {
                visibility = if (card == null) View.INVISIBLE else View.VISIBLE
                return
            }
            model = card
            isActivated = false
            visibility = if (card == null) View.INVISIBLE else View.VISIBLE
            val key = card?.contact?.takeIf { it.provider == Provider.BOT }?.key
            if (thumbnail?.key != key) {
                picture.setImageDrawable(null)
                picture.visibility = View.GONE
                thumbnail = key?.let { id ->
                    lateinit var target: AvatarThumbnails.Target
                    target = AvatarThumbnails.Target(id) { photo ->
                        if (thumbnail === target) {
                            picture.setImageBitmap(photo)
                            picture.visibility = if (photo == null) View.GONE else View.VISIBLE
                        }
                    }
                    target
                }
            }
            if (card == null) return
            isLongClickable = !card.contact?.botId.isNullOrEmpty()
            val size = dp(if (isLongClickable) 52 else 43)
            avatar.layoutParams = LayoutParams(size, size)
            symbol.setImageResource(card.symbol)
            name.text = card.name
            detail.text = card.detail
            if (card.detailIcon == null) detail.setCompoundDrawablesRelative(null, null, null, null)
            else detail.withIcon(card.detailIcon, MUTED, size = 15)
            contentDescription = "${card.name}, ${card.detail}"
        }
    }

    private fun openSettings() {
        rememberDashboardPosition()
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
            addView(iconButton(R.drawable.lucide_arrow_left, "대시보드로 돌아가기", ::closeSettings),
                LinearLayout.LayoutParams(dp(48), dp(48)))
            val title = label("설정", 25, bold = true).apply { isAccessibilityHeading = true }
            addView(title, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(13) })
        })

        val connection = CallAccessibilityService.connection(this)
        settingsGroup(settings, "통화", listOf(
            settingRow(R.drawable.lucide_accessibility, "접근성 설정",
                enabled = connection == CallAccessibilityService.Connection.READY, stateLabel = connection.label, click = ::accessibilityInfo),
            settingRow(R.drawable.lucide_phone_forwarded, "통화 중 봇다이얼로 복귀",
                enabled = store.grokBotReturnEnabled, click = ::returnSettings),
            settingRow(R.drawable.lucide_sliders_horizontal, "통화 버튼 이름 편집", click = ::chooseProvider),
            settingRow(R.drawable.lucide_clipboard_list, "최근 통화 버튼 진단", click = ::callDiagnostics),
            settingRow(R.drawable.lucide_bell, "백그라운드 통화 종료 감지",
                enabled = GrokCallNotifications.ready, onLabel = "연결됨", click = ::notificationSettings),
        ))
        settingsGroup(settings, "연락처", listOf(
            settingRow(R.drawable.lucide_contact_round, "Grok Bot 연락처 편집", click = ::chooseBot),
            settingRow(R.drawable.lucide_bot, "기본 Grok Bot 카드 표시", enabled = store.showPrimaryGrokBot, switch = true) {
                store.showPrimaryGrokBot = !store.showPrimaryGrokBot
            },
        ))
        settingsGroup(settings, "화면", listOf(
            settingRow(R.drawable.lucide_clock, "화면 켜짐 유지", enabled = store.keepScreenOn, switch = true) {
                store.keepScreenOn = !store.keepScreenOn
                page.keepScreenOn = store.keepScreenOn
            },
            settingRow(R.drawable.lucide_book_open, "전자잉크 설정 안내", click = ::inkSettings),
        ))
        settingsGroup(settings, "데이터", listOf(
            settingRow(R.drawable.lucide_archive, "설정 옮기기", click = transfer::show),
        ))
        settings.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        settings.gap(26)
        settings.addView(View(this).apply { setBackgroundColor(DIVIDER) }, LinearLayout.LayoutParams(MATCH, dp(1)))
        settings.gap(12)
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
                group.addView(View(this).apply { setBackgroundColor(DIVIDER) },
                    LinearLayout.LayoutParams(MATCH, dp(1)).apply { marginStart = dp(59) })
            }
            group.addView(row)
        }
        parent.addView(group)
    }

    private fun settingRow(
        symbol: Int, name: String, enabled: Boolean? = null, onLabel: String = "켜짐",
        switch: Boolean = false, stateLabel: String? = null, click: () -> Unit,
    ): View =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = selectable(Color.TRANSPARENT, SURFACE, Color.TRANSPARENT, 0, weight = 0)
            val tile = icon(symbol).apply {
                background = box(SURFACE, DIVIDER, 1, 8)
                setPadding(dp(7), dp(7), dp(7), dp(7))
            }
            addView(tile, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(11) })
            if (switch) {
                addView(Switch(context).apply {
                    text = name
                    setTextColor(INK)
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    minHeight = dp(44)
                    isChecked = enabled == true
                    setOnCheckedChangeListener { _, _ -> click() }
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                return@apply
            }
            addView(label(name, 16, bold = true), LinearLayout.LayoutParams(0, WRAP, 1f))
            val state = stateLabel ?: enabled?.let { if (it) onLabel else "꺼짐" }
            if (enabled != null && state != null) {
                val badge = label(state, 12, if (enabled) PAPER else INK, bold = true).apply {
                    background = box(if (enabled) INK else PAPER, if (enabled) INK else DIVIDER, 1, 6)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                }
                addView(badge, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(7) })
            }
            addView(icon(R.drawable.lucide_chevron_right, MUTED),
                LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginStart = dp(7) })
            contentDescription = if (state == null) name else "$name, $state"
            for (index in 0 until childCount) getChildAt(index).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isFocusable = true
            setOnClickListener { click() }
        }

    private fun callDiagnostics() {
        AlertDialog.Builder(this).setTitle("최근 통화 버튼 진단").setIcon(R.drawable.lucide_clipboard_list)
            .setMessage(CallAttempt.latest?.details() ?: "통화 시작 또는 끊기를 누르면 여기에 결과가 표시돼요.")
            .setPositiveButton("닫기", null).show()
    }

    private fun notificationSettings() {
        val lowRam = Build.VERSION.SDK_INT <= 29 && getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
        val description = if (lowRam) {
            "이 Android 10 기기는 시스템에서 알림 접근을 지원하지 않아요."
        } else {
            "연결을 확인한 Grok Bot 통화의 진행 중 알림을 앱이 직접 내리면 통화가 끝난 것으로 표시합니다. " +
                "해당 알림을 제공하는 Grok Bot 버전에서 동작해요. Android에서 알림 접근을 허용해야 하며, " +
                "봇다이얼은 알림 본문을 읽거나 저장하지 않습니다."
        }
        val dialog = AlertDialog.Builder(this).setTitle("백그라운드 통화 종료 감지")
            .setIcon(R.drawable.lucide_bell).setMessage(description).setNegativeButton("닫기", null)
        if (!lowRam) dialog.setPositiveButton("알림 접근 열기") { _, _ ->
            openSystemSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        dialog.show()
    }

    private fun openSystemSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            toast("이 기기에서 해당 Android 설정을 열 수 없어요.")
        }
    }

    private fun inkSettings() {
        AlertDialog.Builder(this).setTitle("전자잉크 설정").setIcon(R.drawable.lucide_book_open)
            .setMessage("Grok Bot·ChatGPT를 연 뒤 BOOX 제어 센터의 E Ink Center → 앱 최적화에서 글자 굵기, 배경 밝기, 새로 고침 모드를 앱별로 설정하세요. 봇다이얼은 일반 모드에서 보기 좋게 구성했어요.")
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
        AlertDialog.Builder(this).setTitle("Grok Bot 통화 중 봇다이얼로 복귀").setIcon(R.drawable.lucide_phone_forwarded)
            .setMessage("Grok Bot의 통화 화면을 확인하면 봇다이얼로 돌아옵니다. Grok Bot이 백그라운드에서 통화를 유지할 수 있는 기기에서 사용하세요.")
            .setNegativeButton("취소", null)
            .setPositiveButton(if (store.grokBotReturnEnabled) "끄기" else "켜기") { _, _ ->
                store.grokBotReturnEnabled = !store.grokBotReturnEnabled
                if (showingSettings) renderSettings()
            }.show()
    }

    private fun accessibilityInfo() {
        val connection = CallAccessibilityService.connection(this)
        val status = when (connection) {
            CallAccessibilityService.Connection.READY -> "Android가 봇다이얼의 통화 버튼 서비스에 연결했어요."
            CallAccessibilityService.Connection.WAITING ->
                "Android 설정에서 서비스가 켜져 있고 실제 연결을 기다리고 있어요. 오래 걸리면 봇다이얼 통화 버튼을 껐다 다시 켜 보세요."
            CallAccessibilityService.Connection.OFF -> "Android 접근성 설정에서 봇다이얼 통화 버튼을 켜 주세요."
        }
        AlertDialog.Builder(this).setTitle("통화 버튼 연결").setIcon(R.drawable.lucide_accessibility)
            .setMessage("$status\n\n공식 앱에서 설정한 버튼 이름이 정확히 한 번 일치할 때 대신 누릅니다.")
            .setNegativeButton("닫기", null)
            .setPositiveButton("Android 설정 열기") { _, _ ->
                openSystemSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            }.show()
    }

    private fun chooseProvider() {
        val providers = Provider.entries.filter { it != Provider.DUET }
        val names = providers.map { it.title }.toTypedArray()
        AlertDialog.Builder(this).setTitle("통화 버튼 이름 편집").setIcon(R.drawable.lucide_sliders_horizontal)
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
        val bots = store.bots().sortedByDescending { it.favorite }
        val names = (bots.map { if (it.favorite) "★ ${it.name}" else it.name } + "새 Grok Bot 추가").toTypedArray()
        AlertDialog.Builder(this).setTitle("Grok Bot 연락처").setIcon(R.drawable.lucide_contact_round)
            .setItems(names) { _, index -> bots.getOrNull(index)?.let(::manageBot) ?: editBot(null) }.show()
    }

    private fun manageBot(contact: Contact) {
        val menu = column().apply { setPadding(dp(12), dp(8), dp(12), dp(12)) }
        val dialog = AlertDialog.Builder(this).setTitle(contact.name).setView(wrap(menu)).create()
        menu.addView(settingRow(R.drawable.lucide_star, if (contact.favorite) "즐겨찾기 해제" else "즐겨찾기 추가") {
            dialog.dismiss()
            store.saveBot(contact.copy(favorite = !contact.favorite), contact.key)
            render()
        })
        val group = store.bots().filter { it.favorite == contact.favorite }
        val position = group.indexOfFirst { it.key == contact.key }
        if (position > 0) menu.addView(settingRow(R.drawable.lucide_arrow_up, "순서 위로") {
            dialog.dismiss()
            store.moveBot(contact.key, -1)
            render()
            manageBot(contact)
        })
        if (position in 0 until group.lastIndex) menu.addView(settingRow(R.drawable.lucide_arrow_down, "순서 아래로") {
            dialog.dismiss()
            store.moveBot(contact.key, 1)
            render()
            manageBot(contact)
        })
        menu.addView(settingRow(R.drawable.lucide_pencil, "이름과 링크 편집") {
            dialog.dismiss()
            editBot(contact)
        })
        menu.addView(settingRow(R.drawable.lucide_image, "얼굴 사진") {
            dialog.dismiss()
            avatarSettings(contact)
        })
        menu.addView(settingRow(R.drawable.lucide_house, "홈 화면에 추가") {
            dialog.dismiss()
            if (!shortcuts.pin(contact)) {
                toast("이 홈 앱에서 바로가기 추가를 지원하는지 확인해 주세요.")
            }
        })
        dialog.show()
    }

    private fun avatarSettings(contact: Contact) {
        val photo = avatars.read(contact.key)
        val content = form().apply {
            val preview = if (photo == null) defaultAvatar(providerIcon(contact.provider), iconSize = 52)
                else photoView().apply { setImageBitmap(photo) }
            addView(preview,
                LinearLayout.LayoutParams(dp(108), dp(108)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            gap(12)
            addView(label("기기에 저장된 사진을 봇 카드와 통화 화면에 표시해요.", 15, MUTED))
        }
        val dialog = AlertDialog.Builder(this).setTitle("${contact.name} · 얼굴 사진")
            .setIcon(R.drawable.lucide_image).setView(content)
            .setNegativeButton("닫기", null)
            .setPositiveButton(if (photo == null) "사진 선택" else "사진 변경") { _, _ -> pickAvatar(contact) }
        if (photo != null) {
            dialog.setNeutralButton("기본 아이콘") { _, _ ->
                if (!avatarImporting && avatars.remove(contact.key)) {
                    thumbnails.invalidate(contact.key)
                    shortcuts.update(contact)
                    render()
                }
            }
        }
        dialog.show()
    }

    private fun recentAvatar(contact: Contact): View {
        val tile = defaultAvatar(providerIcon(contact.provider), onDark = true, iconSize = 30)
        if (contact.provider != Provider.BOT) return tile
        val picture = photoView().apply { visibility = View.GONE }
        tile.addView(picture, FrameLayout.LayoutParams(MATCH, MATCH))
        val target = AvatarThumbnails.Target(contact.key) { photo ->
            picture.setImageBitmap(photo)
            picture.visibility = if (photo == null) View.GONE else View.VISIBLE
        }
        recentAvatar = tile to target
        return tile
    }

    private fun queueThumbnails() {
        if (resumed && !showingSettings && !timer.hasCallbacks(refreshThumbnails)) {
            timer.postDelayed(refreshThumbnails, 48L)
        }
    }

    private fun updateThumbnails() {
        timer.removeCallbacks(refreshThumbnails)
        if (!resumed || showingSettings || dashboard?.parent != page) return
        val list = scroll ?: return
        val visible = linkedSetOf<AvatarThumbnails.Target>()
        recentAvatar?.let { (view, target) ->
            if (view.getGlobalVisibleRect(avatarBounds)) visible.add(target)
        }
        for (index in 0 until list.childCount) {
            val row = list.getChildAt(index) as? CardRow ?: continue
            for (column in 0 until row.childCount) {
                val card = row.getChildAt(column) as CardTile
                val target = card.thumbnail ?: continue
                if (card.avatar.getGlobalVisibleRect(avatarBounds)) visible.add(target)
            }
        }
        thumbnails.show(visible)
    }

    private fun hideThumbnails() {
        timer.removeCallbacks(refreshThumbnails)
        thumbnails.show(emptySet())
    }

    private fun defaultAvatar(symbol: Int, onDark: Boolean = false, iconSize: Int = 24): FrameLayout =
        FrameLayout(this).apply {
            background = box(if (onDark) INK else SURFACE, if (onDark) PAPER else DIVIDER, 1, 10)
            addView(icon(symbol, if (onDark) PAPER else INK),
                FrameLayout.LayoutParams(dp(iconSize), dp(iconSize), Gravity.CENTER))
        }

    private fun photoView(): ImageView =
        ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = box(PAPER, INK, 1, 7)
            clipToOutline = true
            colorFilter = grayscale
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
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
        if (transfer.handleActivityResult(requestCode, resultCode, data)) return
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
                        thumbnails.invalidate(key)
                        store.contacts().firstOrNull { it.key == key }?.let(shortcuts::update)
                        render()
                    } else {
                        toast("얼굴 사진을 저장할 수 없어요.")
                    }
                }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        transfer.handlePermissionResult(requestCode, grantResults)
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
                        thumbnails.invalidate(existing.key)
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
                val contact = Contact(key, Provider.BOT, displayName, id, anchor.value(), existing?.favorite == true)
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

    private fun showPress(view: View, click: () -> Unit) {
        if (pressedControl != null) return
        val press = Press(view)
        pressedControl = press
        view.isActivated = true
        view.postOnAnimation {
            timer.postDelayed({
                if (pressedControl === press) {
                    click()
                    timer.postDelayed({ clearPress(press) }, 650L)
                }
            }, 180L)
        }
    }

    private fun clearPress(press: Press) {
        if (pressedControl !== press) return
        pressedControl = null
        press.view.isActivated = false
    }

    private fun action(
        text: String, symbol: Int, foreground: Int = INK, surface: Int = PAPER, click: () -> Unit,
    ): TextView {
        return label(text, 14, foreground, bold = true).apply {
            withIcon(symbol, foreground, size = 18)
            val confirmed = if (surface == INK) PAPER else Color.BLACK
            val ink = pressedColors(foreground, if (surface == INK) INK else PAPER)
            setTextColor(ink)
            compoundDrawableTintList = ink
            setPadding(dp(11), dp(5), dp(11), dp(5))
            minHeight = dp(48)
            gravity = Gravity.CENTER
            background = selectable(surface, if (surface == INK) MUTED else SURFACE, foreground, 8,
                confirmed = confirmed)
            isFocusable = true
            setOnClickListener { showPress(this, click) }
        }
    }

    private fun icon(symbol: Int, color: Int? = null): ImageView = ImageView(this).apply {
        setImageResource(symbol)
        if (color != null) imageTintList = ColorStateList.valueOf(color)
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun iconButton(symbol: Int, description: String, click: () -> Unit): View =
        ImageButton(this).apply {
            setImageResource(symbol)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = selectable(PAPER, SURFACE, INK, 8)
            contentDescription = description
            isFocusable = true
            setOnClickListener { click() }
        }

    private fun TextView.withIcon(symbol: Int, color: Int, size: Int) {
        val icon = requireNotNull(context.getDrawable(symbol)).mutate().apply {
            setTint(color)
            setBounds(0, 0, dp(size), dp(size))
        }
        setCompoundDrawablesRelative(icon, null, null, null)
        compoundDrawablePadding = dp(6)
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

    private fun pressedColors(normal: Int, confirmed: Int) =
        ColorStateList(arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf()), intArrayOf(confirmed, normal))

    private fun selectable(
        normal: Int, active: Int, border: Int, radius: Int, weight: Int = 1, confirmed: Int = normal,
    ): GradientDrawable =
        box(normal, border, weight, radius).apply {
            color = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf(android.R.attr.state_pressed),
                    intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(confirmed, active, active, normal),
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
