package com.nexus.music.rooms

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.nexus.music.rooms.chat.ChatDeliveryState
import com.nexus.music.rooms.chat.ChatMessageAdapter
import com.nexus.music.rooms.chat.ChatMessageReducer
import com.nexus.music.rooms.chat.ChatMessageState
import com.nexus.music.rooms.chat.ChatFallbackPollPolicy
import com.nexus.music.rooms.chat.ChatFallbackWakeGate
import com.nexus.music.rooms.chat.HistoryLoadRetryPolicy
import com.nexus.music.rooms.chat.ReceiptCoalescer
import com.nexus.music.rooms.chat.PendingRoomMessage
import com.nexus.music.rooms.chat.PendingRoomMessageOutbox
import com.nexus.music.rooms.chat.PendingRoomMessageQueueRunner
import com.nexus.music.rooms.chat.SharedPreferencesPendingRoomMessageStorage
import com.nexus.music.rooms.chat.RoomMessageCache
import com.nexus.music.rooms.chat.SharedPreferencesRoomMessageCacheStorage
import android.widget.TextView
import android.widget.Toast
import com.nexus.music.R
import com.nexus.music.ui.NexusDesignSystem
import com.nexus.music.ui.MaterialSurface
import com.nexus.music.playback.PlaybackConnection
import com.nexus.music.playback.PlaybackService
import com.nexus.music.rooms.domain.RoomConnectionState
import com.nexus.music.rooms.domain.RoomChatBroadcastEvent
import com.nexus.music.rooms.domain.RoomReceiptBroadcastEvent
import com.nexus.music.rooms.domain.RoomController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-app prototype for private two-person listening rooms.
 *
 * Chat presentation is embedded in MainActivity as a regular page. Playback synchronization is owned by PlaybackService,
 * which observes the MediaSession's one ExoPlayer and reconciles the authoritative room snapshot.
 * This view observes room state and refreshes the room's chat history.
 */
private const val CHAT_PAGE_SIZE = 50
private const val MAX_CHAT_CATCH_UP_PAGES = 3

class ListeningRoomScreen(
    private val host: Activity,
    private val onActiveRoomChanged: (String?) -> Unit = {}
) : FrameLayout(host) {
    private val pendingMessageOutbox by lazy {
        PendingRoomMessageOutbox(SharedPreferencesPendingRoomMessageStorage(host.applicationContext))
    }
    private val roomMessageCache by lazy {
        RoomMessageCache(SharedPreferencesRoomMessageCacheStorage(host.applicationContext))
    }
    private var pendingOutboxJob: Job? = null
    private var pendingOutboxRunner: PendingRoomMessageQueueRunner? = null
    private var pendingOutboxRoomId: String? = null
    private var pendingOutboxGeneration: Long = -1L

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error ->
            if (error is CancellationException) return@CoroutineExceptionHandler
            Log.e("ListeningRoomScreen", "Unhandled room UI coroutine failure", error)
            if (::status.isInitialized) {
                status.visibility = View.VISIBLE
                status.text = "Room update interrupted. Please try again."
            }
        }
    )

    private lateinit var introPanel: LinearLayout
    private lateinit var status: TextView
    private lateinit var codeInput: EditText
    private lateinit var joinButton: Button
    private lateinit var createButton: Button
    private lateinit var roomPanel: LinearLayout
    private lateinit var roomActions: LinearLayout
    private lateinit var roomCodeButton: LinearLayout
    private lateinit var roomCodeLabel: TextView
    private lateinit var pingButton: LinearLayout
    private lateinit var chatRecyclerView: RecyclerView
    private lateinit var chatLayoutManager: LinearLayoutManager
    private lateinit var chatAdapter: ChatMessageAdapter
    private lateinit var memberBadgesRow: LinearLayout
    private lateinit var typingIndicator: TextView
    private lateinit var historyRetryRow: TextView
    private lateinit var newMessageBadge: TextView
    private lateinit var messageInput: EditText
    private lateinit var sendButton: Button
    private lateinit var playbackFailureRow: LinearLayout
    private lateinit var playbackFailureText: TextView
    private lateinit var playbackRetryButton: Button
    private var recoveryStatusJob: Job? = null
    private var presenceJob: Job? = null
    private var typingPollJob: Job? = null
    private var typingExpiryJob: Job? = null
    private var typingSendJob: Job? = null
    private var lastTypingSentAtMs = 0L
    private var realtimePeerTyping = false
    private var fallbackPeerTyping = false
    private var peerReadAtMillis = 0L
    private var peerReadRefreshJob: Job? = null
    private var receiptRequestJob: Job? = null
    private val receiptCoalescer = ReceiptCoalescer()
    private var chatMessages: List<ChatMessageState> = emptyList()
    private var latestMessageCursor: RoomMessageCursor? = null
    private var oldestMessageCursor: RoomMessageCursor? = null
    private var hasMoreHistory = false
    private var loadingOlder = false
    private val historyLoadRetryPolicy = HistoryLoadRetryPolicy()
    private var historyRetryJob: Job? = null
    private var nextOptimisticOrder = 0L
    private var chatWasAtBottomBeforeResize = false

    private var playback: PlaybackConnection? = null
    private var roomId: String? = null
    // Distinguishes a new join session even when the same room ID is re-entered.
    private var roomSessionGeneration = 0L
    private var messageRefreshGeneration = 0L
    // Polling and Realtime invalidations share one incremental cursor. Serialize reads so
    // a slow fallback request cannot race a newer event-driven catch-up and waste bandwidth.
    private val messageRefreshMutex = Mutex()
    private var userId: String? = null
    private var inviteCode: String? = null
    // This Activity observes service-owned synchronization; it only polls chat as a UI fallback.
    private var syncJob: Job? = null
    private var chatBroadcastJob: Job? = null
    private var chatReceiptJob: Job? = null
    private var chatCatchUpJob: Job? = null
    private var chatCatchUpPending = false
    private var receiptFallbackJob: Job? = null
    private var lastValidPeerReceiptBroadcastAtElapsedMs = 0L
    private val messageTapElapsedById = mutableMapOf<String, Long>()
    private var roomController: RoomController? = null
    private var roomStateJob: Job? = null
    private var lastChatSignalVersion = 0L
    private var lastChatReceiptSignalVersion = 0L
    private var initialMessagesLoaded = false
    private val handledPingMessageIds = mutableSetOf<String>()
    private var pingRequestBusy = false
    private var isActivityStarted = false
    private var hostStarted = false
    private var pageVisible = false

    private val background = NexusDesignSystem.Palette.archiveIvory
    private val surface = NexusDesignSystem.Palette.sleeveWhite
    private val raised = NexusDesignSystem.Palette.raised
    private val accent = NexusDesignSystem.Palette.muted
    private val foreground = NexusDesignSystem.Palette.carbonInk
    private val muted = NexusDesignSystem.Palette.muted

    init {
        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = MaterialSurface.background(host, MaterialSurface.Role.CANVAS)
            // Keep the rounded compartments close to the screen edges while
            // retaining a small, consistent breathing margin.
            setPadding(dp(7), dp(7), dp(7), dp(3))
        }

        introPanel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = outlinedPanel(28)
            setPadding(dp(18), dp(13), dp(18), dp(13))
        }
        introPanel.addView(
            label("Create or join a room", 23f, foreground, true).apply {
                typeface = Typeface.create(NexusDesignSystem.Type.display(host), Typeface.BOLD)
                includeFontPadding = false
                letterSpacing = -0.025f
                maxLines = 2
            },
            LinearLayout.LayoutParams(-1, -2)
        )
        content.addView(introPanel, LinearLayout.LayoutParams(-1, -2))

        status = label("", 12f, muted).apply {
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = rounded(raised, 16)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
            contentDescription = "Room connection status. Long-press for diagnostics."
            setOnLongClickListener {
                if (roomController == null) false else {
                    showDiagnostics()
                    true
                }
            }
        }

        roomActions = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            background = outlinedPanel(30)
            setPadding(dp(13), dp(13), dp(13), dp(13))
        }
        val actionRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            clipChildren = false
            clipToPadding = false
        }
        createButton = actionButton("Create room", true).apply {
            setOnClickListener { createRoom() }
        }
        joinButton = actionButton("Join room", false).apply {
            setOnClickListener { showJoinRoomDialog() }
        }
        actionRow.addView(createButton, LinearLayout.LayoutParams(0, dp(50), 1f).apply {
            marginEnd = dp(5)
        })
        actionRow.addView(joinButton, LinearLayout.LayoutParams(0, dp(50), 1f).apply {
            marginStart = dp(5)
        })
        roomActions.addView(actionRow, LinearLayout.LayoutParams(-1, -2))
        content.addView(roomActions, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(8)
        })

        roomPanel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = outlinedPanel(28)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            clipChildren = true
            clipToPadding = true
            visibility = View.GONE
        }
        val roomHeader = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val codeAction = roomActionButton("CODE", R.drawable.ic_room_copy, primary = false)
        roomCodeButton = codeAction.first.apply {
            contentDescription = "Copy room code"
            isEnabled = false
            alpha = 0.62f
            setOnClickListener { inviteCode?.let(::copyCode) }
        }
        roomCodeLabel = codeAction.second
        val pingAction = roomActionButton("PING", R.drawable.ic_room_ping, primary = true)
        pingButton = pingAction.first.apply {
            contentDescription = "Ping the other room member"
            setOnClickListener { sendPing() }
        }
        val leaveAction = roomActionButton("LEAVE", R.drawable.ic_room_leave, primary = false)
        leaveAction.first.apply {
            contentDescription = "Leave room"
            setOnClickListener { leaveRoom() }
        }
        roomHeader.addView(roomCodeButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginEnd = dp(5)
        })
        roomHeader.addView(pingButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(5)
            marginEnd = dp(5)
        })
        roomHeader.addView(leaveAction.first, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = dp(5)
        })
        roomPanel.addView(roomHeader, LinearLayout.LayoutParams(-1, dp(48)).apply {
            bottomMargin = dp(10)
        })
        roomPanel.setOnLongClickListener {
            if (roomController == null) false else {
                showDiagnostics()
                true
            }
        }

        playbackFailureRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(raised, 16)
            setPadding(dp(10), dp(4), dp(6), dp(4))
            visibility = View.GONE
        }
        playbackFailureText = label("", 11f, foreground).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        playbackFailureRow.addView(playbackFailureText, LinearLayout.LayoutParams(0, -2, 1f))
        playbackRetryButton = actionButton("Retry", true).apply {
            minHeight = dp(48)
            setOnClickListener { PlaybackService.retryPlaybackRecovery() }
        }
        playbackFailureRow.addView(playbackRetryButton, LinearLayout.LayoutParams(-2, dp(48)).apply {
            marginStart = dp(8)
        })
        roomPanel.addView(playbackFailureRow, params(8))

        val chatFrame = FrameLayout(host).apply {
            background = rounded(surface, 18)
            clipChildren = true
            clipToPadding = true
        }
        chatLayoutManager = LinearLayoutManager(host).apply {
            stackFromEnd = true
        }
        chatAdapter = ChatMessageAdapter(
            context = host,
            localUserId = { userId },
            foreground = foreground,
            muted = muted,
            raised = raised,
            formatTime = ::formatTime,
            maxBubbleWidthPx = {
                ((chatRecyclerView.width.takeIf { it > 0 }
                    ?: resources.displayMetrics.widthPixels) * 0.52f).toInt().coerceAtLeast(dp(112))
            },
            onRetry = ::retryMessage
        )
        chatRecyclerView = RecyclerView(host).apply {
            layoutManager = chatLayoutManager
            adapter = chatAdapter
            isNestedScrollingEnabled = false
            clipChildren = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setPadding(dp(10), dp(10), dp(10), dp(8))
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN,
                    android.view.MotionEvent.ACTION_MOVE ->
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL ->
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
        chatFrame.addView(chatRecyclerView, FrameLayout.LayoutParams(-1, -1))
        memberBadgesRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 0)
            clipChildren = false
            clipToPadding = false
        }
        // Each member gets an independent floating badge; neither reserves chat space.
        chatFrame.addView(memberBadgesRow, FrameLayout.LayoutParams(-2, dp(22), Gravity.TOP or Gravity.START).apply {
            marginStart = dp(8)
            topMargin = dp(8)
        })
        historyRetryRow = label("Couldn't load earlier messages. Tap to retry", 11f, muted).apply {
            includeFontPadding = false
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = rounded(raised, 12)
            visibility = View.GONE
            isClickable = true
            setOnClickListener { retryOlderMessagesManually() }
        }
        chatFrame.addView(historyRetryRow, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            marginStart = dp(8)
            topMargin = dp(34)
        })
        typingIndicator = label("typing…", 10f, muted).apply {
            includeFontPadding = false
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = rounded(Color.rgb(18, 20, 22), 12)
            visibility = View.GONE
            elevation = dp(5).toFloat()
        }
        chatFrame.addView(typingIndicator, FrameLayout.LayoutParams(-2, dp(24), Gravity.BOTTOM or Gravity.START).apply {
            marginStart = dp(8)
            bottomMargin = dp(6)
        })
        newMessageBadge = label("↓  New message", 10f, Color.rgb(8, 9, 10), true).apply {
            includeFontPadding = false
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = rounded(Color.rgb(232, 235, 238), 16)
            elevation = dp(7).toFloat()
            visibility = View.GONE
            setOnClickListener { scrollChatToBottom() }
        }
        chatFrame.addView(newMessageBadge, FrameLayout.LayoutParams(-2, dp(30), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(5)
        })
        memberBadgesRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateChatOverlayInsets()
        }
        typingIndicator.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateChatOverlayInsets()
        }
        historyRetryRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateChatOverlayInsets()
        }
        chatRecyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (isChatNearBottom()) {
                    newMessageBadge.visibility = View.GONE
                    markRoomMessagesSeen()
                }
                chatWasAtBottomBeforeResize = isChatNearBottom()
                if (!loadingOlder && hasMoreHistory &&
                    chatLayoutManager.findFirstVisibleItemPosition() <= 1
                ) {
                    scope.launch { loadOlderMessages() }
                }
            }
        })
        // Keep the last item anchored across either IME open or close when the reader
        // was at the bottom before the viewport changed.
        chatRecyclerView.addOnLayoutChangeListener { view, _, _, _, _, _, oldTop, _, oldBottom ->
            val oldHeight = oldBottom - oldTop
            if (view.height != oldHeight && chatWasAtBottomBeforeResize) {
                view.post {
                    if (chatAdapter.itemCount > 0) {
                        scrollChatToBottom()
                    }
                }
            }
        }
        updateMemberBadges(1)
        roomPanel.addView(chatFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = 0
            bottomMargin = dp(6)
        })

        val sendRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        messageInput = EditText(host).apply {
            hint = "Write a message…"
            setHintTextColor(muted)
            setTextColor(this@ListeningRoomScreen.foreground)
            textSize = 14f
            maxLines = 3
            setBackground(rounded(surface, 18))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!text.isNullOrBlank()) publishTypingState() else clearTypingState()
                }
                override fun afterTextChanged(editable: Editable?) = Unit
            })
        }
        sendRow.addView(messageInput, LinearLayout.LayoutParams(0, -2, 1f))
        sendButton = actionButton("Send", true).apply {
            setOnClickListener { sendMessage() }
        }
        sendRow.addView(sendButton, LinearLayout.LayoutParams(-2, dp(48)).apply {
            marginStart = dp(8)
        })
        roomPanel.addView(sendRow, params(0))

        content.addView(roomPanel, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            // The root already applies display-cutout/system-bar insets. This smaller
            // gap lifts the room panel slightly without moving it into the camera area.
            topMargin = dp(4)
        })
        addView(content, FrameLayout.LayoutParams(-1, -1))

        playback = PlaybackConnection(
            context = host,
            onReady = { restoreActiveRoomIfPresent() },
            onStateChanged = { },
            onError = { message ->
                if (!PlaybackService.isRecoveryInProgress() && roomId != null) {
                    status.visibility = View.VISIBLE
                    status.text = "Player: $message"
                }
            }
        )
        recoveryStatusJob = scope.launch {
            PlaybackService.recoveryStatus().collect { recovery ->
                if (!::playbackFailureRow.isInitialized) return@collect
                val visible = roomId != null && recovery != null
                playbackFailureRow.visibility = if (visible) View.VISIBLE else View.GONE
                playbackFailureText.text = recovery?.message.orEmpty()
                playbackRetryButton.visibility =
                    if (recovery?.canRetry == true) View.VISIBLE else View.GONE
                playbackRetryButton.isEnabled = recovery?.canRetry == true
            }
        }
    }

    private var restoreRoomAttempted = false

    /**
     * PlaybackService can outlive this Activity. If Android recreates the Activity while
     * the service still owns an active room, restore the room UI without resetting the
     * controller session or its realtime/heartbeat/drift jobs.
     */
    private fun restoreActiveRoomIfPresent() {
        if (restoreRoomAttempted || roomId != null) return
        // Prefer the live service session, but fall back to the stored room UUID when
        // Android stopped the paused service or process while the Activity was absent.
        val activeRoomId = PlaybackService.currentRoomController()?.state?.value?.roomId
            ?: ActiveRoomSessionStore.read(host)
            ?: return
        restoreRoomAttempted = true
        scope.launch {
            try {
                val api = PlaybackService.awaitRoomsApi()
                if (roomId != null || host.isFinishing || host.isDestroyed) return@launch
                userId = api.identity().userId
                enterRoom(activeRoomId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                restoreRoomAttempted = false
                Toast.makeText(host, error.message ?: "Couldn't restore the active room.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private var roomRequestBusy = false

    private fun createRoom() {
        if (roomRequestBusy || syncJob?.isActive == true) return
        roomRequestBusy = true
        setBusy(true)
        scope.launch {
            try {
                val api = PlaybackService.awaitRoomsApi()
                val identity = api.identity()
                userId = identity.userId
                val created = api.createRoom()
                inviteCode = created.inviteCode
                showCreatedRoomDialog(created.roomId, created.inviteCode)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Toast.makeText(
                    host,
                    error.message ?: "Couldn't create the room.",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                roomRequestBusy = false
                setBusy(false)
            }
        }
    }

    private fun showCreatedRoomDialog(createdRoomId: String, code: String) {
        val panel = dialogPanel()
        panel.addView(
            label("Room created", 22f, foreground, true).apply {
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(-1, -2)
        )
        panel.addView(label("Share this code", 12f, muted), params(5))

        val codeRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val codeText = label(code, 22f, foreground, true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            letterSpacing = 0.12f
            background = rounded(raised, 18)
        }
        codeRow.addView(codeText, LinearLayout.LayoutParams(0, dp(56), 1f))
        val copyButton = actionButton("Copy", false)
        codeRow.addView(copyButton, LinearLayout.LayoutParams(dp(94), dp(56)).apply {
            marginStart = dp(10)
        })
        panel.addView(codeRow, params(14))

        val okButton = actionButton("OK", true)
        panel.addView(okButton, params(14))
        val dialog = showThemedDialog(panel, cancelable = false)

        copyButton.setOnClickListener { copyCode(code) }
        okButton.setOnClickListener {
            dialog.dismiss()
            scope.launch {
                try {
                    enterRoom(createdRoomId)
                    status.visibility = View.VISIBLE
                    status.text = "Room created. Share the invite code with the other person."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Toast.makeText(
                        host,
                        error.message ?: "Couldn't open the room.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun showJoinRoomDialog() {
        codeInput = EditText(host).apply {
            hint = "Enter room code"
            setHintTextColor(muted)
            setTextColor(this@ListeningRoomScreen.foreground)
            textSize = 16f
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf<android.text.InputFilter>(
                android.text.InputFilter.LengthFilter(RoomInviteCode.MAX_LENGTH)
            )
            imeOptions = EditorInfo.IME_ACTION_GO
            setBackground(rounded(raised, 18))
            setPadding(dp(16), dp(15), dp(16), dp(15))
        }

        val panel = dialogPanel()
        panel.addView(
            label("Join a room", 22f, foreground, true).apply {
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(-1, -2)
        )
        panel.addView(codeInput, LinearLayout.LayoutParams(-1, dp(56)).apply {
            topMargin = dp(16)
        })

        val dialogJoinButton = actionButton("Join", true)
        panel.addView(dialogJoinButton, LinearLayout.LayoutParams(-1, dp(54)).apply {
            topMargin = dp(12)
        })
        val dialog = showThemedDialog(panel, cancelable = true)
        dialogJoinButton.setOnClickListener {
            joinRoom(codeInput, dialog, dialogJoinButton)
        }
        codeInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                joinRoom(codeInput, dialog, dialogJoinButton)
                true
            } else {
                false
            }
        }
    }

    private fun joinRoom(input: EditText, dialog: Dialog, action: Button) {
        if (roomRequestBusy || syncJob?.isActive == true) return
        val normalizedCode = RoomInviteCode.normalize(input.text.toString())
        if (!RoomInviteCode.isValid(normalizedCode)) {
            input.error = "Enter the 5-character room code"
            return
        }
        input.error = null
        roomRequestBusy = true
        setBusy(true)
        action.isEnabled = false
        action.text = "Joining…"
        scope.launch {
            try {
                val api = PlaybackService.awaitRoomsApi()
                val identity = api.identity()
                userId = identity.userId
                val joinedId = api.joinRoom(normalizedCode)
                inviteCode = normalizedCode
                enterRoom(joinedId)
                status.visibility = View.VISIBLE
                status.text = "Connected. This room has its own chat history."
                dialog.dismiss()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                input.error = error.message ?: "Couldn't join this room."
                action.isEnabled = true
                action.text = "Join"
            } finally {
                roomRequestBusy = false
                setBusy(false)
            }
        }
    }

    private fun dialogPanel() = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        background = outlinedPanel(26)
        setPadding(dp(20), dp(20), dp(20), dp(20))
    }

    private fun showThemedDialog(panel: LinearLayout, cancelable: Boolean): Dialog {
        val dialog = Dialog(host)
        dialog.setContentView(panel)
        dialog.setCancelable(cancelable)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (host.resources.displayMetrics.widthPixels - dp(48)).coerceAtMost(dp(380)),
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            val windowAttributes = attributes
            windowAttributes.dimAmount = 0.64f
            attributes = windowAttributes
        }
        return dialog
    }

    private suspend fun enterRoom(id: String) {
        roomSessionGeneration += 1L
        val sessionGeneration = roomSessionGeneration
        roomId = id
        initialMessagesLoaded = false
        latestMessageCursor = null
        oldestMessageCursor = null
        hasMoreHistory = false
        loadingOlder = false
        chatMessages = emptyList()
        chatAdapter.submitList(emptyList())
        nextOptimisticOrder = 0L
        peerReadAtMillis = 0L
        restoreCachedMessages(id)
        restorePendingMessages(id)
        handledPingMessageIds.clear()
        introPanel.visibility = View.GONE
        roomPanel.visibility = View.VISIBLE
        roomActions.visibility = View.GONE
        createButton.visibility = View.GONE
        joinButton.visibility = View.GONE
        roomCodeLabel.text = inviteCode ?: "CODE"
        roomCodeButton.isEnabled = inviteCode != null
        roomCodeButton.alpha = if (inviteCode != null) 1f else 0.62f
        roomCodeButton.contentDescription = if (inviteCode != null) {
            "Copy room code " + inviteCode
        } else {
            "Room code unavailable"
        }
        status.visibility = View.VISIBLE
        status.text = "Connected · starting room engine…"

        try {
            // PlaybackConnection has already caused PlaybackService to start. The room
            // controller is obtained from that service and survives Activity navigation.
            val controller = PlaybackService.awaitRoomController()
            if (roomId != id || roomSessionGeneration != sessionGeneration) return
            roomController = controller
            chatBroadcastJob?.cancel()
            chatBroadcastJob = scope.launch {
                controller.chatBroadcastEvents.collect { event ->
                    if (roomId == id && roomSessionGeneration == sessionGeneration) {
                        displayBroadcastMessage(event)
                    }
                }
            }
            chatReceiptJob?.cancel()
            chatReceiptJob = scope.launch {
                controller.chatReceiptEvents.collect { event ->
                    if (roomId == id && roomSessionGeneration == sessionGeneration) {
                        handleReceiptBroadcast(event)
                    }
                }
            }
            // The controller may already own this room after Activity recreation.
            // Observe the live session instead of tearing down and restarting its jobs.
            if (controller.state.value.roomId != id) {
                controller.attach(id)
            }
            if (roomId != id || roomSessionGeneration != sessionGeneration) return
            ActiveRoomSessionStore.save(host, id)

            lastChatSignalVersion = controller.state.value.chatSignalVersion
            lastChatReceiptSignalVersion = controller.state.value.chatReceiptSignalVersion
            roomStateJob?.cancel()
            var previousHeartbeatHealthy = false
            roomStateJob = scope.launch {
                controller.state.collect { roomState ->
                    if (roomId != id || roomSessionGeneration != sessionGeneration) {
                        return@collect
                    }
                    onActiveRoomChanged(roomState.roomId)
                    if (roomState.roomId == null ||
                        roomState.lastError == "This room has expired or your membership ended."
                    ) {
                        exitRoom()
                        return@collect
                    }
                    if (realtimePeerTyping != roomState.peerTyping) {
                        realtimePeerTyping = roomState.peerTyping
                        renderTypingIndicator()
                    }
                    val heartbeatHealthy = ChatFallbackPollPolicy.isHealthy(
                        joined = roomState.realtimeConnected,
                        lastHeartbeatReplyElapsedMs = roomState.lastHeartbeatReplyElapsedMs,
                        nowElapsedMs = SystemClock.elapsedRealtime()
                    )
                    if (heartbeatHealthy && !previousHeartbeatHealthy) pendingOutboxRunner?.wake()
                    previousHeartbeatHealthy = heartbeatHealthy
                    setRoomStatus(if (!heartbeatHealthy) "Reconnecting…" else roomState.lastError ?: roomState.statusMessage ?: when (roomState.connection) {
                        RoomConnectionState.CONNECTED ->
                            if (roomState.realtimeConnected) "Connected · live sync"
                            else "Connected · restoring live sync"
                        RoomConnectionState.CONNECTING -> "Connected · restoring room connection…"
                        RoomConnectionState.RECONCILING -> "Connected · reconciling playback…"
                        RoomConnectionState.ERROR -> "Room connection needs attention."
                        RoomConnectionState.DISCONNECTED -> "Room disconnected."
                    })
                    if (roomState.chatSignalVersion > lastChatSignalVersion) {
                        lastChatSignalVersion = roomState.chatSignalVersion
                        if (roomState.chatSignalVia == "reconnect_catchup") pendingOutboxRunner?.wake()
                        // Keep chat and incoming ping events current even while another
                        // in-app page is visible; the service-owned realtime room lives on.
                        scheduleChatCatchUp(via = roomState.chatSignalVia)
                    }
                    if (roomState.chatReceiptSignalVersion > lastChatReceiptSignalVersion) {
                        lastChatReceiptSignalVersion = roomState.chatReceiptSignalVersion
                        // The version counter is durable state; use it to recover if the
                        // non-replaying receipt event was emitted before this UI collector
                        // could consume it. A valid direct broadcast cancels this fallback.
                        scheduleReceiptFallback()
                    }
                }
            }

            // Chat polling is a visible-UI fallback only; the service owns playback sync.
            startChatFallbackSync()
            startPresenceSync()
            startTypingSync()
            try {
                refreshMessages(via = "initial_load")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (chatMessages.isEmpty()) throw error
                status.text = "Reconnecting…"
                roomController?.recordDiagnostic(
                    "chat.cache_server_refresh_failed",
                    "cached_count=${chatMessages.size} error=${error.javaClass.simpleName}"
                )
            }
            startPendingOutboxWorker(id, sessionGeneration)
        } catch (cancelled: CancellationException) {
            if (roomId == id && roomSessionGeneration == sessionGeneration) {
                exitRoom(clearPersistedRoom = false)
            }
            throw cancelled
        } catch (error: Exception) {
            if (roomId == id && roomSessionGeneration == sessionGeneration) {
                exitRoom(clearPersistedRoom = false)
            }
            throw error
        }
    }

    private fun showDiagnostics() {
        val diagnostics = roomController?.diagnostics?.value ?: return
        android.app.AlertDialog.Builder(host)
            .setTitle("Room diagnostics")
            .setMessage(diagnostics.summary)
            .setPositiveButton("Copy log") { _, _ -> copyDiagnostics() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun copyDiagnostics() {
        val diagnostics = roomController?.diagnostics?.value ?: return
        val clipboard = host.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(
            ClipData.newPlainText("Nexus room diagnostics", diagnostics.exportText())
        )
        Toast.makeText(host, "Synchronization log copied", Toast.LENGTH_SHORT).show()
    }

    private fun startChatFallbackSync() {
        val id = roomId ?: return
        if (!ChatFallbackPollPolicy.shouldPoll(pageVisible, isActivityStarted) ||
            syncJob?.isActive == true
        ) return
        val sessionGeneration = roomSessionGeneration

        syncJob = scope.launch {
            var unhealthySinceElapsedMs: Long? = null
            var consecutivePollFailures = 0
            val initialState = roomController?.state?.value
            val initialHealthy = ChatFallbackPollPolicy.isHealthy(
                joined = initialState?.realtimeConnected == true,
                lastHeartbeatReplyElapsedMs = initialState?.lastHeartbeatReplyElapsedMs ?: 0L,
                nowElapsedMs = SystemClock.elapsedRealtime()
            )
            val wakeGate = ChatFallbackWakeGate(
                initialHealthy = initialHealthy,
                initialChatSignalVersion = initialState?.chatSignalVersion ?: 0L
            )
            val healthWatcher = roomController?.state?.let { state ->
                launch {
                    state.collect { next ->
                        val healthy = ChatFallbackPollPolicy.isHealthy(
                            joined = next.realtimeConnected,
                            lastHeartbeatReplyElapsedMs = next.lastHeartbeatReplyElapsedMs,
                            nowElapsedMs = SystemClock.elapsedRealtime()
                        )
                        wakeGate.onState(healthy, next.chatSignalVersion)
                    }
                }
            }
            try {
                while (isActive &&
                    roomId == id &&
                    roomSessionGeneration == sessionGeneration &&
                    ChatFallbackPollPolicy.shouldPoll(pageVisible, isActivityStarted)
                ) {
                    val now = SystemClock.elapsedRealtime()
                    val roomState = roomController?.state?.value
                    val healthy = ChatFallbackPollPolicy.isHealthy(
                        joined = roomState?.realtimeConnected == true,
                        lastHeartbeatReplyElapsedMs = roomState?.lastHeartbeatReplyElapsedMs ?: 0L,
                        nowElapsedMs = now
                    )
                    if (healthy) unhealthySinceElapsedMs = null
                    else if (unhealthySinceElapsedMs == null) unhealthySinceElapsedMs = now
                    setRoomStatus(if (healthy) {
                        roomState?.lastError ?: roomState?.statusMessage ?: "Connected · live sync"
                    } else {
                        "Reconnecting…"
                    })
                    val interval = maxOf(
                        ChatFallbackPollPolicy.intervalMs(
                            healthy = healthy,
                            unhealthySinceElapsedMs = unhealthySinceElapsedMs,
                            nowElapsedMs = now
                        ),
                        ChatFallbackPollPolicy.failureBackoffMs(consecutivePollFailures)
                    )
                    if (wakeGate.awaitChangeOrTimeout(interval)) continue
                    if (roomId != id || roomSessionGeneration != sessionGeneration ||
                        !ChatFallbackPollPolicy.shouldPoll(pageVisible, isActivityStarted)
                    ) break
                    try {
                        refreshMessages(via = "fallback_poll")
                        consecutivePollFailures = 0
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        consecutivePollFailures = (consecutivePollFailures + 1).coerceAtMost(5)
                        roomController?.recordDiagnostic(
                            "chat.fallback_poll_failed",
                            "consecutive_failures=$consecutivePollFailures"
                        )
                        setRoomStatus("Reconnecting…")
                    }
                }
            } finally {
                healthWatcher?.cancel()
                wakeGate.close()
            }
        }
    }

    private fun setRoomStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    private fun stopChatFallbackSync() {
        syncJob?.cancel()
        syncJob = null
    }

    private fun scheduleChatCatchUp(via: String) {
        val id = roomId ?: return
        val generation = roomSessionGeneration
        if (chatCatchUpJob?.isActive == true) {
            chatCatchUpPending = true
            return
        }
        chatCatchUpJob = scope.launch {
            // Coalesce the broadcast and Postgres Changes invalidations emitted by one insert.
            delay(40L)
            var nextVia = via
            do {
                chatCatchUpPending = false
                try {
                    refreshMessages(via = nextVia)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (roomId == id && roomSessionGeneration == generation) {
                        setRoomStatus("Chat reconnecting · ${error.message ?: "retrying"}")
                    }
                }
                nextVia = "coalesced_broadcast_catchup"
            } while (
                chatCatchUpPending &&
                roomId == id &&
                roomSessionGeneration == generation
            )
        }
    }

    private fun displayBroadcastMessage(event: RoomChatBroadcastEvent) {
        if (event.roomId != roomId || event.message.body == ROOM_PING_MESSAGE_BODY) return
        val wasAlreadyVisible = chatMessages.any { it.message.id == event.message.id }
        val wasAtBottom = chatAdapter.itemCount == 0 || isChatNearBottom()
        val merged = ChatMessageReducer.reconcile(
            current = chatMessages,
            incoming = listOf(event.message),
            localUserId = userId,
            peerReadAtMillis = peerReadAtMillis
        )
        submitChatMessages(
            messages = merged,
            scrollToBottom = wasAtBottom,
            showNewBadge = pageVisible && !wasAtBottom && !wasAlreadyVisible,
            onCommitted = if (wasAlreadyVisible) null else {
                {
                    val latency = (SystemClock.elapsedRealtime() - event.receivedAtElapsedMs).coerceAtLeast(0L)
                    roomController?.recordDiagnostic(
                        "chat.message_broadcast_displayed",
                        "id=${event.message.id} signal_to_displayed_ms=$latency via=broadcast_payload"
                    )
                }
            }
        )
    }

    private fun handleReceiptBroadcast(event: RoomReceiptBroadcastEvent) {
        if (event.roomId != roomId) return
        val receipt = event.receipt
        if (receipt == null) {
            val sinceValidPayload = SystemClock.elapsedRealtime() -
                lastValidPeerReceiptBroadcastAtElapsedMs
            if (lastValidPeerReceiptBroadcastAtElapsedMs > 0L && sinceValidPayload in 0L..300L) {
                return
            }
            scheduleReceiptFallback()
        } else if (receipt.userId != userId) {
            lastValidPeerReceiptBroadcastAtElapsedMs = SystemClock.elapsedRealtime()
            receiptFallbackJob?.cancel()
            receiptFallbackJob = null
            if (!applyPeerReadAt(receipt.lastReadAt)) scheduleReceiptFallback()
        }
    }

    private fun scheduleReceiptFallback() {
        val id = roomId ?: return
        val generation = roomSessionGeneration
        receiptFallbackJob?.cancel()
        receiptFallbackJob = scope.launch {
            // Give a paired private broadcast a chance to supersede the Postgres invalidation.
            delay(250L)
            if (roomId == id && roomSessionGeneration == generation) {
                refreshPeerReadReceipt()
            }
        }
    }

    private fun applyPeerReadAt(raw: String): Boolean {
        val parsed = parseTimestamp(raw) ?: return false
        val monotonicReadAt = ChatMessageReducer.monotonicPeerReadAt(peerReadAtMillis, parsed)
        if (monotonicReadAt != peerReadAtMillis) {
            peerReadAtMillis = monotonicReadAt
            val updated = ChatMessageReducer.updatePeerReadAt(
                current = chatMessages,
                localUserId = userId,
                peerReadAtMillis = peerReadAtMillis
            )
            submitChatMessages(updated, scrollToBottom = false)
        }
        return true
    }

    private suspend fun refreshMessages(via: String = "manual") {
        messageRefreshMutex.withLock { refreshMessagesLocked(via) }
    }

    private suspend fun refreshMessagesLocked(via: String) {
        val id = roomId ?: return
        val sessionGeneration = roomSessionGeneration
        val requestGeneration = ++messageRefreshGeneration
        val api = PlaybackService.awaitRoomsApi()
        val initialLoad = !initialMessagesLoaded
        val cursor = latestMessageCursor
        val bootstrapLoad = initialLoad || cursor == null
        var pagesFetched = 0
        var pageOffset = 0
        var lastPageSize = 0

        do {
            val messages = if (bootstrapLoad) {
                api.loadMessages(id, limit = CHAT_PAGE_SIZE)
            } else {
                api.loadMessagesAfter(
                    id,
                    checkNotNull(cursor),
                    limit = CHAT_PAGE_SIZE,
                    offset = pageOffset
                )
            }
            if (roomId != id ||
                roomSessionGeneration != sessionGeneration ||
                requestGeneration != messageRefreshGeneration
            ) return

            if (bootstrapLoad) {
                initialMessagesLoaded = true
                hasMoreHistory = messages.size >= CHAT_PAGE_SIZE
                oldestMessageCursor = messages.firstOrNull()?.let {
                    RoomMessageCursor(it.createdAt, it.id)
                }
            }
            // Only server-fetched pages advance the incremental cursor. A send ACK must
            // never move it past a peer row that committed earlier but has not been fetched.
            advanceNewestCursor(messages.lastOrNull())

            val pingMessages = messages.filter { it.body == ROOM_PING_MESSAGE_BODY }
            if (initialLoad) {
                pingMessages.forEach { handledPingMessageIds.add(it.id) }
            } else {
                pingMessages.forEach { ping ->
                    if (handledPingMessageIds.add(ping.id) && ping.senderId != userId) {
                        playPingSound()
                    }
                }
            }

            val visibleMessages = messages.filterNot { it.body == ROOM_PING_MESSAGE_BODY }
            val confirmedLocalIds = visibleMessages.asSequence()
                .filter { it.senderId == userId }
                .map { it.id }
                .toSet()
            withContext(Dispatchers.IO) { pendingMessageOutbox.removeAll(id, confirmedLocalIds) }
            val wasAtBottom = chatAdapter.itemCount == 0 || isChatNearBottom()
            val oldIds = chatMessages.mapTo(mutableSetOf()) { it.message.id }
            val incomingPeerMessages = messages.filter { it.id !in oldIds && it.senderId != userId }
            val deliveryVia = if (initialLoad) "initial_load" else via
            incomingPeerMessages.forEach { incoming ->
                val receivedAt = System.currentTimeMillis()
                roomController?.recordDiagnostic(
                    "chat.message_received",
                    "id=${incoming.id} created_at=${incoming.createdAt} received_at=$receivedAt via=$deliveryVia"
                )
            }
            val hasIncomingRows = visibleMessages.any { it.id !in oldIds && it.senderId != userId }
            val merged = ChatMessageReducer.reconcile(
                current = chatMessages,
                incoming = visibleMessages,
                localUserId = userId,
                peerReadAtMillis = peerReadAtMillis
            )
            submitChatMessages(
                merged,
                scrollToBottom = wasAtBottom,
                showNewBadge = pageVisible && !wasAtBottom && hasIncomingRows
            )
            withContext(Dispatchers.IO) {
                roomMessageCache.save(
                    id,
                    merged.asSequence().filterNot { it.isPending }.map { it.message }.toList()
                )
            }

            pagesFetched += 1
            lastPageSize = messages.size
            pageOffset += messages.size
        } while (!bootstrapLoad && ChatMessageReducer.shouldFetchAnotherPage(
            pageSize = lastPageSize,
            limit = CHAT_PAGE_SIZE,
            pagesFetched = pagesFetched,
            maxPages = MAX_CHAT_CATCH_UP_PAGES
        ))

        if (roomId != id || roomSessionGeneration != sessionGeneration ||
            requestGeneration != messageRefreshGeneration
        ) return
        if (bootstrapLoad) ensureHistoryFillsViewport()
        // Hydrate the existing peer-read state once when no receipt payload has arrived.
        // Incremental message refreshes and valid receipt broadcasts never issue this RPC.
        if (initialLoad && peerReadAtMillis == 0L) {
            receiptFallbackJob?.cancel()
            receiptFallbackJob = null
            if (peerReadRefreshJob?.isActive != true) refreshPeerReadReceipt()
        }
    }

    private suspend fun loadOlderMessages() {
        val id = roomId ?: return
        if (loadingOlder) return
        val sessionGeneration = roomSessionGeneration
        try {
            loadOlderMessagesPage(id, sessionGeneration)
            historyLoadRetryPolicy.succeeded()
            historyRetryJob?.cancel()
            historyRetryJob = null
            historyRetryRow.visibility = View.GONE
            updateChatOverlayInsets()
            ensureHistoryFillsViewport()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (roomId == id && roomSessionGeneration == sessionGeneration) {
                historyRetryRow.text = "Couldn't load earlier messages. Tap to retry"
                historyRetryRow.visibility = View.VISIBLE
                updateChatOverlayInsets()
                val backoff = historyLoadRetryPolicy.failed()
                if (backoff != null) {
                    historyRetryJob?.cancel()
                    historyRetryJob = scope.launch {
                        delay(backoff)
                        if (roomId == id && roomSessionGeneration == sessionGeneration) {
                            loadOlderMessages()
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadOlderMessagesPage(id: String, sessionGeneration: Long): Boolean {
        val cursor = oldestMessageCursor ?: return false
        if (!hasMoreHistory || loadingOlder) return false
        loadingOlder = true
        try {
            val page = PlaybackService.awaitRoomsApi().loadMessagesBefore(id, cursor, limit = CHAT_PAGE_SIZE)
            if (roomId != id || roomSessionGeneration != sessionGeneration) return false
            if (page.isEmpty()) {
                hasMoreHistory = false
                return false
            }
            oldestMessageCursor = page.firstOrNull()?.let {
                RoomMessageCursor(it.createdAt, it.id)
            }
            hasMoreHistory = page.size >= CHAT_PAGE_SIZE
            page.filter { it.body == ROOM_PING_MESSAGE_BODY }
                .forEach { handledPingMessageIds.add(it.id) }
            val visible = page.filterNot { it.body == ROOM_PING_MESSAGE_BODY }
            val firstVisible = chatLayoutManager.findFirstVisibleItemPosition()
            val firstTop = chatLayoutManager.findViewByPosition(firstVisible)?.top
                ?: chatRecyclerView.paddingTop
            val oldCount = chatAdapter.itemCount
            val merged = ChatMessageReducer.reconcile(
                current = chatMessages,
                incoming = visible,
                localUserId = userId,
                peerReadAtMillis = peerReadAtMillis
            )
            val inserted = (merged.size - oldCount).coerceAtLeast(0)
            chatMessages = merged
            chatAdapter.submitList(merged) {
                if (roomId == id && inserted > 0 && firstVisible >= 0) {
                    chatLayoutManager.scrollToPositionWithOffset(firstVisible + inserted, firstTop)
                }
            }
            withContext(Dispatchers.IO) {
                roomMessageCache.save(
                    id,
                    merged.asSequence().filterNot { it.isPending }.map { it.message }.toList()
                )
            }
            return hasMoreHistory
        } finally {
            loadingOlder = false
        }
    }

    private suspend fun ensureHistoryFillsViewport() {
        val id = roomId ?: return
        val generation = roomSessionGeneration
        while (roomId == id && roomSessionGeneration == generation &&
            ChatMessageReducer.shouldLoadOlderForViewport(
                hasMoreHistory = hasMoreHistory,
                isScrollable = isChatScrollable()
            )
        ) {
            try {
                val canContinue = loadOlderMessagesPage(id, generation)
                if (!canContinue) break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                historyRetryRow.text = "Couldn't load earlier messages. Tap to retry"
                historyRetryRow.visibility = View.VISIBLE
                updateChatOverlayInsets()
                val backoff = historyLoadRetryPolicy.failed()
                if (backoff != null) {
                    historyRetryJob?.cancel()
                    historyRetryJob = scope.launch {
                        delay(backoff)
                        if (roomId == id && roomSessionGeneration == generation) loadOlderMessages()
                    }
                }
                break
            }
        }
    }

    private fun retryOlderMessagesManually() {
        historyLoadRetryPolicy.manualRetry()
        historyRetryJob?.cancel()
        historyRetryJob = null
        scope.launch { loadOlderMessages() }
    }

    private fun isChatScrollable(): Boolean =
        chatRecyclerView.computeVerticalScrollRange() > chatRecyclerView.computeVerticalScrollExtent()

    private fun updateChatOverlayInsets() {
        if (!::chatRecyclerView.isInitialized) return
        val wasAtBottom = isChatNearBottom()
        val badgeParams = memberBadgesRow.layoutParams as? FrameLayout.LayoutParams
        val retryParams = historyRetryRow.layoutParams as? FrameLayout.LayoutParams
        val typingParams = typingIndicator.layoutParams as? FrameLayout.LayoutParams
        val topInset = (if (memberBadgesRow.visibility == View.VISIBLE) {
            memberBadgesRow.height + (badgeParams?.topMargin ?: 0)
        } else 0) + (if (historyRetryRow.visibility == View.VISIBLE) {
            historyRetryRow.height + (retryParams?.topMargin ?: 0)
        } else 0)
        val bottomInset = if (typingIndicator.visibility == View.VISIBLE) {
            typingIndicator.height + (typingParams?.bottomMargin ?: 0)
        } else 0
        chatRecyclerView.setPadding(
            dp(10),
            dp(10) + topInset,
            dp(10),
            dp(8) + bottomInset
        )
        if (wasAtBottom) chatRecyclerView.post { scrollChatToBottom() }
    }

    private fun advanceNewestCursor(message: RoomMessage?) {
        message ?: return
        val next = RoomMessageCursor(message.createdAt, message.id)
        val current = latestMessageCursor
        if (current == null ||
            compareValuesBy(next, current, RoomMessageCursor::createdAt, RoomMessageCursor::id) > 0
        ) {
            latestMessageCursor = next
        }
    }

    private fun submitChatMessages(
        messages: List<ChatMessageState>,
        scrollToBottom: Boolean,
        showNewBadge: Boolean = false,
        onCommitted: (() -> Unit)? = null
    ) {
        val expectedRoom = roomId
        chatMessages = messages
        chatAdapter.submitList(messages) {
            if (expectedRoom == null || roomId != expectedRoom) return@submitList
            if (scrollToBottom) {
                scrollChatToBottom()
            } else if (showNewBadge) {
                newMessageBadge.visibility = View.VISIBLE
            }
            onCommitted?.invoke()
        }
    }

    private fun scrollChatToBottom() {
        if (!::chatRecyclerView.isInitialized || chatAdapter.itemCount == 0) return
        chatRecyclerView.post {
            val lastPosition = chatAdapter.itemCount - 1
            if (lastPosition < 0) return@post
            chatLayoutManager.scrollToPosition(lastPosition)
            chatRecyclerView.post {
                val lastRow = chatLayoutManager.findViewByPosition(lastPosition)
                if (lastRow != null) {
                    val viewportBottom = chatRecyclerView.height - chatRecyclerView.paddingBottom
                    val delta = lastRow.bottom - viewportBottom
                    if (delta != 0) chatRecyclerView.scrollBy(0, delta)
                }
                chatWasAtBottomBeforeResize = isChatNearBottom()
                newMessageBadge.visibility = View.GONE
                markRoomMessagesSeen()
            }
        }
    }

    private fun isChatNearBottom(): Boolean {
        if (!::chatRecyclerView.isInitialized ||
            !chatRecyclerView.isLaidOut ||
            chatRecyclerView.height <= 0 ||
            chatAdapter.itemCount == 0
        ) return false
        return chatLayoutManager.findLastVisibleItemPosition() >= chatAdapter.itemCount - 1
    }

    private fun canMarkRoomMessagesSeen(): Boolean =
        ChatMessageReducer.shouldMarkSeen(
            pageVisible = pageVisible,
            activityStarted = isActivityStarted,
            listLaidOut = ::chatRecyclerView.isInitialized && chatRecyclerView.isLaidOut &&
                chatRecyclerView.height > 0,
            itemCount = if (::chatAdapter.isInitialized) chatAdapter.itemCount else 0,
            lastItemVisible = ::chatAdapter.isInitialized && chatAdapter.itemCount > 0 &&
                chatLayoutManager.findLastVisibleItemPosition() >= chatAdapter.itemCount - 1
        )

    private fun markRoomMessagesSeen() {
        val id = roomId ?: return
        if (!canMarkRoomMessagesSeen() || !receiptCoalescer.request()) return
        val sessionGeneration = roomSessionGeneration
        receiptRequestJob = scope.launch {
            var runTrailing = true
            while (runTrailing && roomId == id && roomSessionGeneration == sessionGeneration) {
                if (!canMarkRoomMessagesSeen()) {
                    receiptCoalescer.reset()
                    break
                }
                try {
                    PlaybackService.awaitRoomsApi().markMessagesSeen(id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A later visible-bottom event or coalesced trailing request retries.
                }
                runTrailing = receiptCoalescer.complete()
            }
        }
    }

    private fun refreshPeerReadReceipt() {
        val id = roomId ?: return
        val sessionGeneration = roomSessionGeneration
        peerReadRefreshJob?.cancel()
        peerReadRefreshJob = scope.launch {
            val raw = runCatching {
                PlaybackService.awaitRoomsApi().otherMemberReadAt(id)
            }.getOrNull()
            if (roomId != id || roomSessionGeneration != sessionGeneration) return@launch
            if (raw != null) applyPeerReadAt(raw)
        }
    }

    private fun publishTypingState() {
        val id = roomId ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTypingSentAtMs >= 1_200L) {
            lastTypingSentAtMs = now
            typingSendJob?.cancel()
            typingSendJob = scope.launch {
                runCatching { roomController?.broadcastTyping(true) }
                runCatching { PlaybackService.awaitRoomsApi().setTyping(id, true) }
            }
        }
        typingExpiryJob?.cancel()
        typingExpiryJob = scope.launch {
            delay(2_400L)
            runCatching { roomController?.broadcastTyping(false) }
            runCatching { PlaybackService.awaitRoomsApi().setTyping(id, false) }
        }
    }

    private fun clearTypingState() {
        val id = roomId ?: return
        typingExpiryJob?.cancel()
        typingSendJob?.cancel()
        typingSendJob = scope.launch {
            runCatching { roomController?.broadcastTyping(false) }
            runCatching { PlaybackService.awaitRoomsApi().setTyping(id, false) }
        }
    }

    private fun startTypingSync() {
        val id = roomId ?: return
        if (!pageVisible || !isActivityStarted) return
        val generation = roomSessionGeneration
        if (typingPollJob?.isActive == true) return
        typingPollJob = scope.launch {
            while (isActive && roomId == id && roomSessionGeneration == generation) {
                val typing = runCatching { PlaybackService.awaitRoomsApi().otherMemberTyping(id) }
                    .getOrDefault(false)
                if (roomId == id && roomSessionGeneration == generation) {
                    fallbackPeerTyping = typing
                    renderTypingIndicator()
                }
                delay(4_000L)
            }
        }
    }

    private fun renderTypingIndicator() {
        if (!::typingIndicator.isInitialized) return
        typingIndicator.visibility = if (realtimePeerTyping || fallbackPeerTyping) View.VISIBLE else View.GONE
        updateChatOverlayInsets()
    }

    private fun stopTypingSync() {
        typingPollJob?.cancel()
        typingPollJob = null
        typingExpiryJob?.cancel()
        typingExpiryJob = null
        typingSendJob?.cancel()
        typingSendJob = null
        realtimePeerTyping = false
        fallbackPeerTyping = false
        renderTypingIndicator()
    }

    private fun sendPing() {
        val id = roomId ?: return
        val sender = userId ?: return
        if (pingRequestBusy) return
        pingRequestBusy = true
        pingButton.isEnabled = false
        pingButton.alpha = 0.62f
        val sessionGeneration = roomSessionGeneration
        scope.launch {
            try {
                val api = PlaybackService.awaitRoomsApi()
                api.sendMessage(id, sender, ROOM_PING_MESSAGE_BODY)
                // The sender hears the same ping immediately; the partner hears it
                // when the room's realtime chat invalidation delivers the event.
                if (roomId == id && roomSessionGeneration == sessionGeneration) {
                    playPingSound()
                }
                if (roomId == id && roomSessionGeneration == sessionGeneration) {
                    Toast.makeText(host, "Ping sent", Toast.LENGTH_SHORT).show()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (roomId == id && roomSessionGeneration == sessionGeneration) {
                    Toast.makeText(
                        host,
                        "Couldn't send ping. " + (error.message ?: "Try again."),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                pingRequestBusy = false
                if (roomId == id && roomSessionGeneration == sessionGeneration) {
                    pingButton.isEnabled = true
                    pingButton.alpha = 1f
                }
            }
        }
    }

    /** Play the bundled room-ping sound at full, clear volume on both devices. */
    private fun playPingSound() {
        val player = runCatching { MediaPlayer.create(host, R.raw.meow) }.getOrNull() ?: return
        player.setVolume(1f, 1f)
        player.setOnCompletionListener { it.release() }
        player.setOnErrorListener { mediaPlayer, _, _ ->
            mediaPlayer.release()
            true
        }
        runCatching { player.start() }.onFailure { player.release() }
    }

    private fun updateMemberBadges(activeMembers: Int) {
        if (!::memberBadgesRow.isInitialized) return
        memberBadgesRow.removeAllViews()
        fun addMemberBadge(text: String, first: Boolean) {
            val badge = label(text, 8f, Color.rgb(8, 9, 10), true).apply {
                includeFontPadding = false
                gravity = Gravity.CENTER
                letterSpacing = 0.02f
                setPadding(dp(6), 0, dp(6), 0)
                background = rounded(Color.rgb(232, 235, 238), 9)
            }
            memberBadgesRow.addView(badge, LinearLayout.LayoutParams(-2, dp(16)).apply {
                if (!first) marginStart = dp(4)
            })
        }
        addMemberBadge("YOU", true)
        if (activeMembers >= 2) addMemberBadge("PARTNER", false)
    }

    private fun startPresenceSync() {
        val id = roomId ?: return
        val generation = roomSessionGeneration
        if (presenceJob?.isActive == true) return
        presenceJob = scope.launch {
            while (isActive && roomId == id && roomSessionGeneration == generation) {
                try {
                    val count = PlaybackService.awaitRoomsApi().activeMemberCount(id)
                    if (roomId == id && roomSessionGeneration == generation) {
                        updateMemberBadges(count.coerceIn(1, 2))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Keep the last known presence state during a brief network outage.
                }
                delay(10_000L)
            }
        }
    }

    private fun stopPresenceSync() {
        presenceJob?.cancel()
        presenceJob = null
    }

    private fun sendMessage() {
        val id = roomId ?: return
        val generation = roomSessionGeneration
        val sender = userId ?: return
        val body = messageInput.text.toString().trim()
        if (body.isEmpty() || body.length > 2000) return
        val optimistic = RoomMessage(
            id = java.util.UUID.randomUUID().toString(),
            senderId = sender,
            body = body,
            createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }.format(Date())
        )
        val tapElapsedMs = SystemClock.elapsedRealtime()
        messageTapElapsedById[optimistic.id] = tapElapsedMs
        roomController?.recordDiagnostic(
            "chat.message_tap",
            "id=${optimistic.id} tap_elapsed_ms=$tapElapsedMs"
        )
        nextOptimisticOrder += 1L
        submitChatMessages(
            ChatMessageReducer.insertOptimistic(chatMessages, optimistic, nextOptimisticOrder),
            scrollToBottom = true
        )
        messageInput.text.clear()
        val now = System.currentTimeMillis()
        val pending = PendingRoomMessage(
            id = optimistic.id,
            roomId = id,
            senderId = sender,
            body = body,
            createdAt = optimistic.createdAt,
            createdAtMillis = now
        )
        scope.launch {
            val queued = withContext(Dispatchers.IO) {
                pendingMessageOutbox.enqueue(pending, now)
            }
            if (roomId != id || roomSessionGeneration != generation) return@launch
            if (!queued) {
                messageTapElapsedById.remove(optimistic.id)
                submitChatMessages(ChatMessageReducer.markFailed(chatMessages, optimistic.id), scrollToBottom = false)
                status.text = "Message queue is full or local storage is unavailable. Tap retry."
                return@launch
            }
            Log.d("NexusRoomChat", "message_send_tap id=${optimistic.id} tap_elapsed_ms=$tapElapsedMs")
            startPendingOutboxWorker(id, generation)
            pendingOutboxRunner?.wake()
        }
    }

    private fun retryMessage(messageId: String) {
        val id = roomId ?: return
        val generation = roomSessionGeneration
        val failed = chatMessages.firstOrNull {
            it.message.id == messageId && it.delivery == ChatDeliveryState.FAILED
        } ?: return
        val now = System.currentTimeMillis()
        messageTapElapsedById[failed.message.id] = SystemClock.elapsedRealtime()
        val pending = PendingRoomMessage(
            id = failed.message.id,
            roomId = id,
            senderId = failed.message.senderId,
            body = failed.message.body,
            createdAt = failed.message.createdAt,
            createdAtMillis = parseTimestamp(failed.message.createdAt) ?: now
        )
        scope.launch {
            val queued = withContext(Dispatchers.IO) {
                pendingMessageOutbox.enqueue(pending, now)
            }
            if (roomId != id || roomSessionGeneration != generation) return@launch
            if (!queued) {
                status.text = "Message queue is full or local storage is unavailable. Tap retry later."
                return@launch
            }
            submitChatMessages(
                ChatMessageReducer.markSending(chatMessages, messageId),
                scrollToBottom = isChatNearBottom()
            )
            Log.d("NexusRoomChat", "message_retry_tap id=${failed.message.id} tap_elapsed_ms=${SystemClock.elapsedRealtime()}")
            startPendingOutboxWorker(id, generation)
            pendingOutboxRunner?.wake()
        }
    }

    private suspend fun restoreCachedMessages(id: String) {
        val cached = withContext(Dispatchers.IO) { roomMessageCache.restore(id) }
        if (roomId != id || cached.isEmpty()) return
        chatMessages = ChatMessageReducer.reconcile(
            current = chatMessages,
            incoming = cached,
            localUserId = userId,
            peerReadAtMillis = peerReadAtMillis
        )
        submitChatMessages(chatMessages, scrollToBottom = false)
    }

    private suspend fun restorePendingMessages(id: String) {
        val generation = roomSessionGeneration
        val restored = withContext(Dispatchers.IO) {
            pendingMessageOutbox.restore(id, System.currentTimeMillis())
        }
        if (roomId != id || roomSessionGeneration != generation) return
        restored.forEach { pending ->
            if (chatMessages.none { it.message.id == pending.id }) {
                nextOptimisticOrder += 1L
                chatMessages = ChatMessageReducer.insertOptimistic(
                    chatMessages,
                    RoomMessage(
                        id = pending.id,
                        senderId = pending.senderId,
                        body = pending.body,
                        createdAt = pending.createdAt
                    ),
                    nextOptimisticOrder
                )
            }
        }
        if (restored.isNotEmpty()) submitChatMessages(chatMessages, scrollToBottom = false)
    }

    private fun startPendingOutboxWorker(id: String, generation: Long) {
        if (pendingOutboxJob?.isActive == true &&
            pendingOutboxRoomId == id &&
            pendingOutboxGeneration == generation
        ) return
        pendingOutboxJob?.cancel()
        val runner = PendingRoomMessageQueueRunner(
            roomId = id,
            outbox = pendingMessageOutbox,
            nowMillis = { System.currentTimeMillis() },
            send = { pending ->
                PlaybackService.awaitRoomsApi().sendMessage(
                    roomId = pending.roomId,
                    senderId = pending.senderId,
                    body = pending.body,
                    messageId = pending.id
                )
            },
            onSent = { pending, confirmed ->
                if (roomId == id && roomSessionGeneration == generation) {
                    val acknowledgedAt = SystemClock.elapsedRealtime()
                    val tapElapsedMs = messageTapElapsedById.remove(pending.id)
                    val tapToAckMs = tapElapsedMs?.let { (acknowledgedAt - it).coerceAtLeast(0L) }
                    Log.d(
                        "NexusRoomChat",
                        "message_server_ack id=${pending.id} server_ack_elapsed_ms=$acknowledgedAt tap_to_ack_ms=${tapToAckMs ?: -1L} server_created_at=${confirmed.createdAt}"
                    )
                    roomController?.recordDiagnostic(
                        "chat.message_server_ack",
                        "id=${pending.id} created_at=${confirmed.createdAt} tap_to_ack_ms=${tapToAckMs ?: "unknown"}"
                    )
                    val notified = roomController?.broadcastChatInvalidation(pending.id) == true
                    roomController?.recordDiagnostic(
                        "chat.client_broadcast_queued",
                        "id=${pending.id} socket_accepted=$notified"
                    )
                    val updated = ChatMessageReducer.markSent(
                        current = chatMessages,
                        confirmed = confirmed,
                        localUserId = userId,
                        peerReadAtMillis = peerReadAtMillis
                    )
                    submitChatMessages(updated, scrollToBottom = isChatNearBottom())
                    scope.launch(Dispatchers.IO) {
                        roomMessageCache.save(
                            id,
                            updated.asSequence().filterNot { it.isPending }.map { it.message }.toList()
                        )
                    }
                }
            },
            onFailed = { pending, error ->
                messageTapElapsedById.remove(pending.id)
                if (roomId == id && roomSessionGeneration == generation) {
                    submitChatMessages(
                        ChatMessageReducer.markFailed(chatMessages, pending.id),
                        scrollToBottom = false
                    )
                    status.text = error.message ?: "Message could not be sent. Tap its retry icon."
                }
            }
        )
        pendingOutboxRunner = runner
        pendingOutboxRoomId = id
        pendingOutboxGeneration = generation
        pendingOutboxJob = runner.start(scope)
    }

    private fun stopPendingOutboxWorker() {
        pendingOutboxJob?.cancel()
        pendingOutboxJob = null
        pendingOutboxRunner = null
        pendingOutboxRoomId = null
        pendingOutboxGeneration = -1L
    }

    private fun leaveRoom() {
        val id = roomId ?: return
        val sessionGeneration = roomSessionGeneration
        scope.launch {
            var leaveFailed = false
            try {
                val api = PlaybackService.awaitRoomsApi()
                api.leaveRoom(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                leaveFailed = true
            }
            if (roomId != id || roomSessionGeneration != sessionGeneration) return@launch
            exitRoom()
            if (leaveFailed) {
                Toast.makeText(host, "Exited here. The server will release the seat automatically if the connection was interrupted.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun exitRoom(clearPersistedRoom: Boolean = true) {
        // Detaching cancels only this room session. It never releases the service/player.
        val exitingRoomId = roomId
        stopPendingOutboxWorker()
        chatBroadcastJob?.cancel()
        chatBroadcastJob = null
        chatReceiptJob?.cancel()
        chatReceiptJob = null
        chatCatchUpJob?.cancel()
        chatCatchUpJob = null
        chatCatchUpPending = false
        receiptFallbackJob?.cancel()
        receiptFallbackJob = null
        lastValidPeerReceiptBroadcastAtElapsedMs = 0L
        messageTapElapsedById.clear()
        if (clearPersistedRoom) {
            exitingRoomId?.let(pendingMessageOutbox::clear)
            exitingRoomId?.let(roomMessageCache::clear)
        }
        roomSessionGeneration += 1L
        messageRefreshGeneration += 1L
        stopChatFallbackSync()
        stopPresenceSync()
        stopTypingSync()
        peerReadAtMillis = 0L
        peerReadRefreshJob?.cancel()
        peerReadRefreshJob = null
        receiptRequestJob?.cancel()
        receiptRequestJob = null
        receiptCoalescer.reset()
        chatMessages = emptyList()
        latestMessageCursor = null
        oldestMessageCursor = null
        hasMoreHistory = false
        loadingOlder = false
        nextOptimisticOrder = 0L
        chatAdapter.submitList(emptyList())
        newMessageBadge.visibility = View.GONE
        roomStateJob?.cancel()
        roomStateJob = null
        val controller = roomController
        roomController = null
        if (controller != null) {
            scope.launch { runCatching { controller.detach() } }
        }

        messageInput.text.clear()
        if (::codeInput.isInitialized) codeInput.text.clear()
        roomId = null
        initialMessagesLoaded = false
        handledPingMessageIds.clear()
        pingRequestBusy = false
        pingButton.isEnabled = true
        pingButton.alpha = 1f
        roomCodeLabel.text = "CODE"
        updateMemberBadges(1)
        roomCodeButton.isEnabled = false
        roomCodeButton.alpha = 0.62f
        roomCodeButton.contentDescription = "Room code unavailable"
        playbackFailureRow.visibility = View.GONE
        inviteCode = null
        userId = null
        if (clearPersistedRoom) ActiveRoomSessionStore.clear(host)
        lastChatSignalVersion = 0L
        lastChatReceiptSignalVersion = 0L
        introPanel.visibility = View.VISIBLE
        roomPanel.visibility = View.GONE
        status.visibility = View.GONE
        roomActions.visibility = View.VISIBLE
        createButton.visibility = View.VISIBLE
        joinButton.visibility = View.VISIBLE
        sendButton.isEnabled = true
    }

    private fun setBusy(busy: Boolean) {
        createButton.isEnabled = !busy
        joinButton.isEnabled = !busy
        createButton.alpha = if (busy) 0.58f else 1f
        joinButton.alpha = if (busy) 0.58f else 1f
    }

    private fun copyCode(code: String) {
        val clipboard = host.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Nexus room code", code))
        Toast.makeText(host, "Invite code copied", Toast.LENGTH_SHORT).show()
    }

    private fun parseTimestamp(value: String): Long? = RoomTimestampParser.parse(value)

    private fun formatTime(raw: String): String = runCatching {
        val date = parseTimestamp(raw) ?: return@runCatching ""
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(date))
    }.getOrDefault("")

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(host).apply {
            text = value
            textSize = size
            setTextColor(color)
            typeface = if (bold) NexusDesignSystem.Type.experimental(host)
                else NexusDesignSystem.Type.interfaceText(host)
        }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun roomActionButton(
        value: String,
        iconResource: Int,
        primary: Boolean
    ): Pair<LinearLayout, TextView> {
        val textColor = if (primary) Color.rgb(8, 9, 10) else foreground
        val container = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            background = if (primary) {
                rounded(Color.rgb(232, 235, 238), 26)
            } else {
                GradientDrawable().apply {
                    setColor(Color.rgb(18, 20, 22))
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), Color.argb(180, 218, 222, 226))
                }
            }
            isClickable = true
            isFocusable = true
        }
        val content = FrameLayout(host)
        val caption = label(value, 13.5f, textColor, true).apply {
            includeFontPadding = false
            maxLines = 1
            gravity = Gravity.CENTER
            translationX = -dp(2).toFloat()
            ellipsize = android.text.TextUtils.TruncateAt.END
            letterSpacing = 0.005f
            typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(host), Typeface.BOLD)
        }
        // Center the caption against the full button width. The icon is an
        // independent end overlay and must not shift the text's center.
        content.addView(caption, FrameLayout.LayoutParams(-1, -1))
        val icon = ImageView(host).apply {
            setImageResource(iconResource)
            setColorFilter(textColor)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.addView(icon, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(1)
        })
        container.addView(content, LinearLayout.LayoutParams(-1, -1))
        return container to caption
    }

    private fun outlinedPanel(radius: Int) = GradientDrawable().apply {
        setColor(Color.rgb(6, 7, 8))
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.argb(150, 218, 222, 226))
    }

    private fun actionButton(value: String, primary: Boolean) = Button(host).apply {
        text = value
        textSize = 13f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(52)
        minimumHeight = dp(52)
        setPadding(dp(14), 0, dp(14), 0)
        setTextColor(if (primary) Color.rgb(8, 9, 10) else this@ListeningRoomScreen.foreground)
        typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(host), Typeface.BOLD)
        background = if (primary) {
            rounded(Color.rgb(232, 235, 238), 28)
        } else {
            GradientDrawable().apply {
                setColor(Color.rgb(18, 20, 22))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.argb(180, 218, 222, 226))
            }
        }
    }

    private fun params(top: Int) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    fun onHostStart() {
        hostStarted = true
        isActivityStarted = pageVisible
        if (roomId != null) roomController?.onAppForeground()
        if (isActivityStarted) startChatFallbackSync()
        if (roomId != null) startPresenceSync()
        if (roomId != null && pageVisible) startTypingSync()
        if (roomId != null) {
            scope.launch {
                try {
                    refreshMessages(via = "reconnect_catchup")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    status.text = "Chat reconnecting · ${error.message ?: "retrying"}"
                }
            }
        }
    }

    fun onHostStop() {
        hostStarted = false
        isActivityStarted = false
        stopChatFallbackSync()
        stopPresenceSync()
        stopTypingSync()
    }

    fun onPageShown() {
        pageVisible = true
        isActivityStarted = hostStarted
        if (isActivityStarted) {
            startChatFallbackSync()
            if (roomId != null) {
                startPresenceSync()
                startTypingSync()
                scope.launch {
                    runCatching { refreshMessages(via = "reconnect_catchup") }
                    recyclerViewAfterPageReturn()
                }
            }
        }
    }

    private fun recyclerViewAfterPageReturn() {
        chatRecyclerView.post {
            if (isChatNearBottom()) markRoomMessagesSeen()
        }
    }

    fun onPageHidden() {
        pageVisible = false
        isActivityStarted = false
        stopChatFallbackSync()
        stopPresenceSync()
        stopTypingSync()
    }

    fun onHostDestroy() {
        isActivityStarted = false
        hostStarted = false
        pageVisible = false
        // Do not detach the service-owned room controller here. The room must survive
        // Activity navigation/recreation while PlaybackService remains alive.
        stopChatFallbackSync()
        stopPresenceSync()
        stopTypingSync()
        peerReadRefreshJob?.cancel()
        receiptRequestJob?.cancel()
        roomStateJob?.cancel()
        recoveryStatusJob?.cancel()
        recoveryStatusJob = null
        playback?.close()
        playback = null
        scope.cancel()
    }
}
