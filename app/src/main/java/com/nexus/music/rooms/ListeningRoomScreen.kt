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
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.nexus.music.R
import com.nexus.music.ui.NexusDesignSystem
import com.nexus.music.ui.MaterialSurface
import com.nexus.music.playback.PlaybackConnection
import com.nexus.music.playback.PlaybackService
import com.nexus.music.rooms.domain.RoomConnectionState
import com.nexus.music.rooms.domain.RoomController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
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
private const val ROOM_PING_MESSAGE_BODY = "[[NEXUS_ROOM_PING_V1]]"

class ListeningRoomScreen(private val host: Activity) : FrameLayout(host) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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
    private lateinit var messagesBox: LinearLayout
    private lateinit var chatScrollView: ScrollView
    private lateinit var memberBadgesRow: LinearLayout
    private lateinit var typingIndicator: TextView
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
    private var lastReadReceiptSentAtMs = 0L
    private var peerReadAtMillis = 0L

    private var playback: PlaybackConnection? = null
    private var roomId: String? = null
    // Distinguishes a new join session even when the same room ID is re-entered.
    private var roomSessionGeneration = 0L
    private var messageRefreshGeneration = 0L
    private var userId: String? = null
    private var inviteCode: String? = null
    // This Activity observes service-owned synchronization; it only polls chat as a UI fallback.
    private var syncJob: Job? = null
    private var roomController: RoomController? = null
    private var roomStateJob: Job? = null
    private var lastChatSignalVersion = 0L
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
            background = NexusDesignSystem.Materials.recessed(host, 18)
            elevation = dp(3).toFloat()
            clipChildren = true
            clipToPadding = true
        }
        chatScrollView = ScrollView(host).apply {
            isFillViewport = true
            isSmoothScrollingEnabled = true
            isNestedScrollingEnabled = false
            clipChildren = true
            clipToPadding = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setPadding(0, 0, 0, 0)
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
        messagesBox = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(12))
        }
        chatScrollView.addView(messagesBox, LinearLayout.LayoutParams(-1, -2))
        chatFrame.addView(chatScrollView, FrameLayout.LayoutParams(-1, -1))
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
        typingIndicator = label("typing…", 10f, muted).apply {
            includeFontPadding = false
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = NexusDesignSystem.Materials.panel(host, 12)
            visibility = View.GONE
            elevation = dp(5).toFloat()
        }
        chatFrame.addView(typingIndicator, FrameLayout.LayoutParams(-2, dp(24), Gravity.BOTTOM or Gravity.START).apply {
            marginStart = dp(8)
            bottomMargin = dp(6)
        })
        newMessageBadge = label("↓  New message", 10f, Color.WHITE, true).apply {
            includeFontPadding = false
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = NexusDesignSystem.Materials.button(host, primary = true, radiusDp = 16)
            elevation = dp(7).toFloat()
            visibility = View.GONE
            setOnClickListener {
                chatScrollView.post {
                    chatScrollView.smoothScrollTo(0, messagesBox.height)
                    newMessageBadge.visibility = View.GONE
                    markRoomMessagesSeen()
                }
            }
        }
        chatFrame.addView(newMessageBadge, FrameLayout.LayoutParams(-2, dp(30), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(5)
        })
        chatScrollView.setOnScrollChangeListener { _, _, _, _, _ ->
            if (isChatNearBottom()) {
                newMessageBadge.visibility = View.GONE
                markRoomMessagesSeen()
            }
        }
        // When the IME opens, the chat viewport becomes shorter. Re-anchor to the
        // latest message after that resize instead of preserving the old scroll offset.
        chatScrollView.addOnLayoutChangeListener { view, _, _, _, bottom, _, oldTop, _, oldBottom ->
            val newHeight = bottom - view.top
            val oldHeight = oldBottom - oldTop
            if (newHeight < oldHeight && messageInput.hasFocus()) {
                view.post {
                    chatScrollView.fullScroll(View.FOCUS_DOWN)
                    newMessageBadge.visibility = View.GONE
                    markRoomMessagesSeen()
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
            // The controller may already own this room after Activity recreation.
            // Observe the live session instead of tearing down and restarting its jobs.
            if (controller.state.value.roomId != id) {
                controller.attach(id)
            }
            if (roomId != id || roomSessionGeneration != sessionGeneration) return
            ActiveRoomSessionStore.save(host, id)

            lastChatSignalVersion = controller.state.value.chatSignalVersion
            roomStateJob?.cancel()
            roomStateJob = scope.launch {
                controller.state.collect { roomState ->
                    if (roomId != id || roomSessionGeneration != sessionGeneration) {
                        return@collect
                    }
                    if (roomState.roomId == null) {
                        exitRoom()
                        return@collect
                    }
                    status.text = roomState.lastError ?: roomState.statusMessage ?: when (roomState.connection) {
                        RoomConnectionState.CONNECTED ->
                            if (roomState.realtimeConnected) "Connected · live sync"
                            else "Connected · restoring live sync"
                        RoomConnectionState.CONNECTING -> "Connected · restoring room connection…"
                        RoomConnectionState.RECONCILING -> "Connected · reconciling playback…"
                        RoomConnectionState.ERROR -> "Room connection needs attention."
                        RoomConnectionState.DISCONNECTED -> "Room disconnected."
                    }
                    if (roomState.chatSignalVersion > lastChatSignalVersion) {
                        lastChatSignalVersion = roomState.chatSignalVersion
                        // Keep chat and incoming ping events current even while another
                        // in-app page is visible; the service-owned realtime room lives on.
                        try {
                            refreshMessages()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            status.text = "Chat reconnecting · ${error.message ?: "retrying"}"
                        }
                    }
                }
            }

            // Chat polling is a visible-UI fallback only; the service owns playback sync.
            startChatFallbackSync()
            startPresenceSync()
            startTypingSync()
            refreshMessages()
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
        val controller = roomController ?: return
        val sessionGeneration = roomSessionGeneration
        if (!isActivityStarted || syncJob?.isActive == true) return

        syncJob = scope.launch {
            while (isActive &&
                roomId == id &&
                roomSessionGeneration == sessionGeneration
            ) {
                val realtimeHealthy = controller.state.value.realtimeConnected
                delay(if (realtimeHealthy) 30_000L else 10_000L)
                if (roomId != id || roomSessionGeneration != sessionGeneration) break
                try {
                    refreshMessages()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    status.text = "Chat reconnecting · ${error.message ?: "connection interrupted"}"
                }
            }
        }
    }

    private fun stopChatFallbackSync() {
        syncJob?.cancel()
        syncJob = null
    }

    private suspend fun refreshMessages() {
        val id = roomId ?: return
        val sessionGeneration = roomSessionGeneration
        val requestGeneration = ++messageRefreshGeneration
        val api = PlaybackService.awaitRoomsApi()
        val messages = api.loadMessages(id)
        // Ignore both cross-room responses and older concurrent reads from this same room.
        if (roomId != id ||
            roomSessionGeneration != sessionGeneration ||
            requestGeneration != messageRefreshGeneration
        ) return
        val shouldFollowNewMessages = messagesBox.childCount == 0 || messagesBehindViewport() <= 15
        if (messages.isEmpty()) {
            initialMessagesLoaded = true
            if (messagesBox.childCount > 0) messagesBox.removeAllViews()
            newMessageBadge.visibility = View.GONE
            return
        }

        val pingMessages = messages.filter { it.body == ROOM_PING_MESSAGE_BODY }
        if (!initialMessagesLoaded) {
            // Do not replay pings from chat history when a room is first opened/restored.
            pingMessages.forEach { handledPingMessageIds.add(it.id) }
            initialMessagesLoaded = true
        } else {
            pingMessages.forEach { ping ->
                if (handledPingMessageIds.add(ping.id) && ping.senderId != userId) {
                    playPingSound()
                }
            }
        }

        // Ping events travel through the existing room_messages realtime signal but are
        // intentionally hidden from the visible chat transcript.
        val visibleMessages = messages.filterNot { it.body == ROOM_PING_MESSAGE_BODY }
        if (visibleMessages.isEmpty()) {
            messagesBox.removeAllViews()
            newMessageBadge.visibility = View.GONE
            return
        }
        val currentIds = (0 until messagesBox.childCount).mapNotNull { index ->
            messagesBox.getChildAt(index).tag as? String
        }
        val incomingIds = visibleMessages.map { it.id }
        if (incomingIds == currentIds) {
            refreshPeerReadReceipt()
            if (isChatNearBottom()) markRoomMessagesSeen()
            return
        }

        // Realtime refreshes are append-only in normal operation. Add only the new
        // tail so existing rows and the user's scroll position are not destroyed.
        val canAppend = currentIds.isNotEmpty() &&
            incomingIds.size >= currentIds.size &&
            incomingIds.take(currentIds.size) == currentIds
        if (canAppend) {
            visibleMessages.drop(currentIds.size).forEach { message ->
                messagesBox.addView(createMessageRow(message))
            }
        } else {
            // A history correction or reorder is unusual; rebuild only in that case.
            messagesBox.removeAllViews()
            visibleMessages.forEach { message ->
                messagesBox.addView(createMessageRow(message))
            }
        }
        refreshPeerReadReceipt()
        chatScrollView.post {
            if (shouldFollowNewMessages) {
                // Stay with the conversation while the reader is within ~15 messages
                // of the tail; only show the jump affordance when they are farther back.
                chatScrollView.smoothScrollTo(0, messagesBox.height)
                newMessageBadge.visibility = View.GONE
                markRoomMessagesSeen()
            } else {
                newMessageBadge.visibility = View.VISIBLE
            }
        }
    }

    private fun createMessageRow(message: RoomMessage): View {
        val mine = message.senderId == userId
        val bubbleText = if (mine) Color.WHITE else foreground
        val bubbleMeta = if (mine) Color.rgb(224, 247, 255) else muted
        val maxBubbleWidth = ((chatScrollView.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels) * 0.52f).toInt().coerceAtLeast(dp(112))
        val bubble = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = if (mine) {
                NexusDesignSystem.Materials.button(host, primary = true, radiusDp = 17)
            } else {
                NexusDesignSystem.Materials.panel(host, 17)
            }
            setPadding(dp(11), dp(8), dp(11), dp(7))
        }
        // No sender label inside the bubble: alignment already distinguishes the sender.
        // This keeps short messages compact and avoids the oversized, boxed appearance.
        val body = label(message.body, 13f, bubbleText).apply {
            includeFontPadding = false
            maxWidth = maxBubbleWidth - dp(22)
            setLineSpacing(dp(1).toFloat(), 1f)
        }
        bubble.addView(body, LinearLayout.LayoutParams(-2, -2))
        val footer = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = (if (mine) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
        }
        footer.addView(label(formatTime(message.createdAt), 8.5f, bubbleMeta).apply {
            includeFontPadding = false
            maxLines = 1
        })
        if (mine) {
            val sentAt = parseTimestamp(message.createdAt) ?: 0L
            val seen = sentAt > 0L && peerReadAtMillis >= sentAt
            val tick = ImageView(host).apply {
                setImageResource(if (seen) R.drawable.ic_chat_check_double else R.drawable.ic_chat_check_single)
                setColorFilter(if (seen) NexusDesignSystem.Palette.metal else bubbleMeta)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = if (seen) "Seen" else "Sent"
            }
            footer.addView(tick, LinearLayout.LayoutParams(dp(13), dp(10)).apply {
                marginStart = dp(3)
            })
        }
        bubble.addView(footer, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        return LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (mine) Gravity.END else Gravity.START
            tag = message.id
            addView(bubble, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(7) })
        }
    }

    private fun isChatNearBottom(): Boolean {
        if (!::chatScrollView.isInitialized || !::messagesBox.isInitialized) return true
        return messagesBox.height - (chatScrollView.scrollY + chatScrollView.height) <= dp(56)
    }

    /** Number of message rows fully below the visible viewport. */
    private fun messagesBehindViewport(): Int {
        if (!::chatScrollView.isInitialized || !::messagesBox.isInitialized) return 0
        val viewportBottom = chatScrollView.scrollY + chatScrollView.height
        for (index in 0 until messagesBox.childCount) {
            if (messagesBox.getChildAt(index).top >= viewportBottom) {
                return messagesBox.childCount - index
            }
        }
        return 0
    }

    private fun markRoomMessagesSeen() {
        val id = roomId ?: return
        if (!isChatNearBottom()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastReadReceiptSentAtMs < 2_500L) return
        lastReadReceiptSentAtMs = now
        scope.launch {
            runCatching { PlaybackService.awaitRoomsApi().markMessagesSeen(id) }
            refreshPeerReadReceipt()
        }
    }

    private fun refreshPeerReadReceipt() {
        val id = roomId ?: return
        scope.launch {
            val raw = runCatching { PlaybackService.awaitRoomsApi().otherMemberReadAt(id) }.getOrNull()
            if (roomId != id) return@launch
            val parsed = raw?.let(::parseTimestamp) ?: 0L
            if (parsed != peerReadAtMillis) {
                peerReadAtMillis = parsed
                val oldY = chatScrollView.scrollY
                val apiMessages = runCatching { PlaybackService.awaitRoomsApi().loadMessages(id) }
                    .getOrNull().orEmpty().filterNot { it.body == ROOM_PING_MESSAGE_BODY }
                if (roomId == id && apiMessages.isNotEmpty()) {
                    messagesBox.removeAllViews()
                    apiMessages.forEach { messagesBox.addView(createMessageRow(it)) }
                    chatScrollView.post { chatScrollView.scrollTo(0, oldY) }
                }
            }
        }
    }

    private fun publishTypingState() {
        val id = roomId ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastTypingSentAtMs >= 1_200L) {
            lastTypingSentAtMs = now
            typingSendJob?.cancel()
            typingSendJob = scope.launch {
                runCatching { PlaybackService.awaitRoomsApi().setTyping(id, true) }
            }
        }
        typingExpiryJob?.cancel()
        typingExpiryJob = scope.launch {
            delay(2_400L)
            runCatching { PlaybackService.awaitRoomsApi().setTyping(id, false) }
        }
    }

    private fun clearTypingState() {
        val id = roomId ?: return
        typingExpiryJob?.cancel()
        typingSendJob?.cancel()
        typingSendJob = scope.launch {
            runCatching { PlaybackService.awaitRoomsApi().setTyping(id, false) }
        }
    }

    private fun startTypingSync() {
        val id = roomId ?: return
        val generation = roomSessionGeneration
        if (typingPollJob?.isActive == true) return
        typingPollJob = scope.launch {
            while (isActive && roomId == id && roomSessionGeneration == generation) {
                val typing = runCatching { PlaybackService.awaitRoomsApi().otherMemberTyping(id) }
                    .getOrDefault(false)
                if (roomId == id && roomSessionGeneration == generation) {
                    typingIndicator.visibility = if (typing) View.VISIBLE else View.GONE
                }
                delay(1_500L)
            }
        }
    }

    private fun stopTypingSync() {
        typingPollJob?.cancel()
        typingPollJob = null
        typingExpiryJob?.cancel()
        typingExpiryJob = null
        typingSendJob?.cancel()
        typingSendJob = null
        typingIndicator.visibility = View.GONE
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
            val badge = label(text, 8f, foreground, true).apply {
                includeFontPadding = false
                gravity = Gravity.CENTER
                letterSpacing = 0.02f
                setPadding(dp(6), 0, dp(6), 0)
                background = NexusDesignSystem.Materials.control(host, 9)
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
        val sender = userId ?: return
        val body = messageInput.text.toString().trim()
        if (body.isEmpty()) return
        val sessionGeneration = roomSessionGeneration
        sendButton.isEnabled = false
        scope.launch {
            try {
                val api = PlaybackService.awaitRoomsApi()
                api.sendMessage(id, sender, body)
                if (roomId != id || roomSessionGeneration != sessionGeneration) return@launch
                messageInput.text.clear()
                refreshMessages()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (roomId == id && roomSessionGeneration == sessionGeneration) {
                    status.text = error.message ?: "Message could not be sent."
                }
            } finally {
                if (roomId == id && roomSessionGeneration == sessionGeneration) sendButton.isEnabled = true
            }
        }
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
        roomSessionGeneration += 1L
        messageRefreshGeneration += 1L
        stopChatFallbackSync()
        stopPresenceSync()
        stopTypingSync()
        peerReadAtMillis = 0L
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
        introPanel.visibility = View.VISIBLE
        roomPanel.visibility = View.GONE
        status.visibility = View.GONE
        roomActions.visibility = View.VISIBLE
        createButton.visibility = View.VISIBLE
        joinButton.visibility = View.VISIBLE
        messagesBox.removeAllViews()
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

    private fun rounded(color: Int, radius: Int): android.graphics.drawable.Drawable =
        when (color) {
            NexusDesignSystem.Palette.surface -> NexusDesignSystem.Materials.panel(host, radius)
            NexusDesignSystem.Palette.raised -> NexusDesignSystem.Materials.control(host, radius)
            else -> NexusDesignSystem.Materials.solid(host, color, radius)
        }

    private fun roomActionButton(
        value: String,
        iconResource: Int,
        primary: Boolean
    ): Pair<LinearLayout, TextView> {
        val textColor = if (primary) Color.WHITE else foreground
        val container = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            background = NexusDesignSystem.Materials.button(
                host,
                primary = primary,
                radiusDp = 26
            )
            elevation = dp(2).toFloat()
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

    private fun outlinedPanel(radius: Int): android.graphics.drawable.Drawable =
        NexusDesignSystem.Materials.panel(host, radius)

    private fun actionButton(value: String, primary: Boolean) = Button(host).apply {
        text = value
        textSize = 13f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(52)
        minimumHeight = dp(52)
        setPadding(dp(14), 0, dp(14), 0)
        setTextColor(if (primary) Color.WHITE else this@ListeningRoomScreen.foreground)
        typeface = Typeface.create(NexusDesignSystem.Type.interfaceText(host), Typeface.BOLD)
        background = NexusDesignSystem.Materials.button(host, primary = primary, radiusDp = 28)
        elevation = dp(2).toFloat()
    }

    private fun params(top: Int) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    fun onHostStart() {
        hostStarted = true
        isActivityStarted = pageVisible
        if (isActivityStarted) startChatFallbackSync()
        if (roomId != null) startPresenceSync()
        if (roomId != null && pageVisible) startTypingSync()
        if (roomId != null) {
            scope.launch {
                try {
                    refreshMessages()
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
                scope.launch { runCatching { refreshMessages() } }
            }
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
        roomStateJob?.cancel()
        recoveryStatusJob?.cancel()
        recoveryStatusJob = null
        playback?.close()
        playback = null
        scope.cancel()
    }
}
