package com.deepseek.fakeoff

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.deepseek.fakeoff.audio.AudioSilencer
import com.deepseek.fakeoff.compat.MiuiCompat
import com.deepseek.fakeoff.service.FakeOffGuardService
import com.deepseek.fakeoff.session.ExitCoordinator
import com.deepseek.fakeoff.session.SessionManager
import com.deepseek.fakeoff.session.SessionRuntime
import com.deepseek.fakeoff.session.SessionStore
import com.deepseek.fakeoff.settings.ExitReasons
import com.deepseek.fakeoff.settings.UnlockConfig
import com.deepseek.fakeoff.settings.UnlockPart
import com.deepseek.fakeoff.settings.UnlockSettings
import com.deepseek.fakeoff.shizuku.ShizukuManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import rikka.shizuku.Shizuku

/**
 * Dashboard: one-tap entry, unlock gesture settings, optional silent/anti-exit enhancements
 * and the Shizuku / Device-Owner "deep guard" controls.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var unlockSettings: UnlockSettings
    private lateinit var store: SessionStore
    private var currentConfig = UnlockConfig()
    private var updatingUi = false
    private var dndReady = false
    private var overlayReady = false
    private var shizukuInstalled = false
    private var shizukuBinderAlive = false
    private var shizukuReady = false
    private var deviceOwner = false
    private var busyShizuku = false
    private var busyDeviceOwner = false
    private var pendingStartAfterNotificationPermission = false
    private var listenersRegistered = false
    private var miuiLike = false
    private var miuiLockAcknowledged = false

    private lateinit var startButton: MaterialButton
    private lateinit var startHelper: TextView
    private lateinit var unlockSummary: TextView
    private lateinit var tapCountRow: LinearLayout
    private lateinit var tapCountValue: TextView
    private lateinit var tapMinus: MaterialButton
    private lateinit var tapPlus: MaterialButton
    private val ruleSwitches = mutableMapOf<Rule, MaterialSwitch>()
    private val chipViews = mutableListOf<TextView>()
    private lateinit var dndRow: ActionRowUi
    private lateinit var miuiLockRow: ActionRowUi
    private lateinit var antiExitRow: ActionRowUi
    private lateinit var shizukuRow: ActionRowUi
    private lateinit var deviceOwnerRow: ActionRowUi
    private lateinit var languageRow: ActionRowUi

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        // Whether or not the optional notification permission was granted, starting the
        // foreground service is still allowed and the fake-off itself still works.
        if (pendingStartAfterNotificationPermission) {
            pendingStartAfterNotificationPermission = false
            startSessionNow()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread { if (!isDestroyed) refreshState() }
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { if (!isDestroyed) refreshState() }
    }
    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { request, result ->
        if (request == SHIZUKU_PERMISSION_REQUEST) {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                refreshState()
                if (result == PackageManager.PERMISSION_GRANTED) {
                    applyShizukuGrantsAsync()
                } else {
                    showMessage(s(R.string.shizuku_denied_title), s(R.string.shizuku_denied_message))
                }
            }
        }
    }

    private enum class Rule { VOLUME_UP, VOLUME_DOWN, VOLUME_BOTH, CHARGING, TAPS }
    private enum class ActionKind { NORMAL, READY, DANGER }

    private data class ActionRowUi(
        val root: LinearLayout,
        val subtitle: TextView,
        val button: MaterialButton,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        unlockSettings = UnlockSettings(this)
        store = SessionStore(this)
        miuiLike = MiuiCompat.isMiuiLike()
        miuiLockAcknowledged = isMiuiLockAcknowledged()

        // A normal process death ends the Activity, but START_STICKY normally restarts the
        // guard. If the dashboard is opened in a fresh process with no guard alive, this is
        // an orphaned session (e.g. the user force-stopped the app): restore first, then show UI.
        if (store.active && !SessionRuntime.guardServiceRunning) {
            ExitCoordinator.cleanupWithoutActivity(applicationContext, "orphaned_on_launch")
        }
        AudioSilencer.restoreOrphansIfInactive(this)
        currentConfig = unlockSettings.load()

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.navigationBarColor = color(R.color.ink)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        setContentView(buildDashboard())
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        registerShizukuListeners()
        refreshState()
        handleUnlockReason(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUnlockReason(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) refreshState()
    }

    override fun onDestroy() {
        if (listenersRegistered) {
            try { Shizuku.removeBinderReceivedListener(binderReceivedListener) } catch (_: Throwable) {}
            try { Shizuku.removeBinderDeadListener(binderDeadListener) } catch (_: Throwable) {}
            try { Shizuku.removeRequestPermissionResultListener(permissionResultListener) } catch (_: Throwable) {}
            listenersRegistered = false
        }
        super.onDestroy()
    }

    private fun registerShizukuListeners() {
        if (listenersRegistered) return
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            listenersRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku listeners unavailable", t)
        }
    }

    private fun handleUnlockReason(intent: Intent?) {
        val reason = intent?.getStringExtra(ExitCoordinator.EXTRA_UNLOCK_REASON) ?: return
        intent.removeExtra(ExitCoordinator.EXTRA_UNLOCK_REASON)
        Toast.makeText(
            this,
            s(R.string.unlocked_toast, exitReasonText(reason)),
            Toast.LENGTH_SHORT,
        ).show()
    }

    // ---------------------------------------------------------------------------------------
    // Dashboard construction
    // ---------------------------------------------------------------------------------------

    private fun buildDashboard(): View {
        val accent = color(R.color.accent)
        val textPrimary = color(R.color.text_primary)
        val textSecondary = color(R.color.text_secondary)
        val textTertiary = color(R.color.text_tertiary)
        val ink = color(R.color.ink)
        val card = color(R.color.card)
        val outline = color(R.color.outline)

        val root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0B201B"), ink, ink),
            )
        }
        val glow = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                colors = intArrayOf(0x2E72F2CE, 0x0072F2CE)
                gradientRadius = dp(220).toFloat()
            }
        }
        root.addView(
            glow,
            FrameLayout.LayoutParams(dp(420), dp(420)).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = -dp(170)
                rightMargin = -dp(120)
            },
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(38))
        }

        // Header ---------------------------------------------------------------------------
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val badge = tv("FAKE OFF", 10.5f, accent, bold = true).apply {
            letterSpacing = 0.16f
            gravity = Gravity.CENTER
            background = roundedBg(0x1A72F2CE.toInt(), 99f, 0x3372F2CE.toInt())
            setPadding(dp(11), dp(5), dp(11), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        titleColumn.addView(badge)
        titleColumn.addView(
            tv(s(R.string.app_name), 32f, textPrimary, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
            },
        )
        titleColumn.addView(
            tv(s(R.string.hero_subtitle), 14f, textSecondary).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) }
            },
        )
        header.addView(
            titleColumn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            },
        )
        header.addView(
            iconBox(R.drawable.ic_power, 52, accent, 0x1F72F2CE.toInt(), 14),
            LinearLayout.LayoutParams(dp(52), dp(52)),
        )
        content.addView(header)

        // Hero card ------------------------------------------------------------------------
        val hero = newCard(Color.parseColor("#10211C"), Color.parseColor("#2E5E52"), 26f).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(24) }
        }
        val heroContent = cardContent(hero, 20f)
        val kicker = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        kicker.addView(View(this).apply { background = roundedBg(accent, 99f) }, LinearLayout.LayoutParams(dp(7), dp(7)))
        kicker.addView(
            tv(s(R.string.hero_kicker), 11.5f, accent, medium = true).apply {
                letterSpacing = 0.04f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(7) }
            },
        )
        heroContent.addView(kicker)
        heroContent.addView(
            tv(s(R.string.hero_heading), 23f, textPrimary, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10) }
            },
        )
        heroContent.addView(
            tv(
                s(R.string.hero_body),
                13.5f, textSecondary,
            ).apply {
                setLineSpacing(0f, 1.3f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            },
        )
        startButton = MaterialButton(this).apply {
            isAllCaps = false
            textSize = 17f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.parseColor("#04271E"))
            backgroundTintList = ColorStateList.valueOf(accent)
            rippleColor = ColorStateList.valueOf(0x5504271E)
            cornerRadius = dp(18)
            insetTop = 0
            insetBottom = 0
            setPadding(dp(12), 0, dp(12), 0)
            icon = AppCompatResources.getDrawable(this@MainActivity, R.drawable.ic_power)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconPadding = dp(8)
            iconTint = ColorStateList.valueOf(Color.parseColor("#04271E"))
            setOnClickListener { onStartClicked() }
        }
        heroContent.addView(
            startButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(58),
            ).apply { topMargin = dp(18) },
        )
        startHelper = tv("", 12f, textSecondary).apply {
            setLineSpacing(0f, 1.2f)
        }
        heroContent.addView(
            startHelper,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) },
        )
        content.addView(hero)

        // Status chips ---------------------------------------------------------------------
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) }
        }
        repeat(3) { index ->
            val chip = tv("", 10.5f, textSecondary, medium = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(7), dp(9), dp(7), dp(9))
            }
            chipViews.add(chip)
            chips.addView(
                chip,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = dp(8)
                },
            )
        }
        content.addView(chips)

        // Unlock rules ---------------------------------------------------------------------
        content.addView(
            sectionHeader(
                s(R.string.section_unlock_title),
                s(R.string.section_unlock_subtitle),
            ),
        )
        val unlockCard = newCard()
        val unlockContent = cardContent(unlockCard, 16f)
        unlockContent.addView(
            buildSwitchRow(Rule.VOLUME_UP, R.drawable.ic_volume_up, s(R.string.gesture_volume_up_title), s(R.string.gesture_volume_up_desc)),
        )
        addDivider(unlockContent)
        unlockContent.addView(
            buildSwitchRow(Rule.VOLUME_DOWN, R.drawable.ic_volume_down, s(R.string.gesture_volume_down_title), s(R.string.gesture_volume_up_desc)),
        )
        addDivider(unlockContent)
        unlockContent.addView(
            buildSwitchRow(
                Rule.VOLUME_BOTH, R.drawable.ic_volume_both, s(R.string.gesture_volume_both_title),
                s(R.string.gesture_volume_both_desc),
            ),
        )
        addDivider(unlockContent)
        unlockContent.addView(
            buildSwitchRow(
                Rule.CHARGING, R.drawable.ic_bolt, s(R.string.gesture_charging_title),
                s(R.string.gesture_charging_desc),
            ),
        )
        addDivider(unlockContent)
        unlockContent.addView(
            buildSwitchRow(
                Rule.TAPS, R.drawable.ic_touch, s(R.string.gesture_taps_title),
                s(R.string.gesture_taps_desc),
            ),
        )
        buildTapCountRow().also {
            tapCountRow = it
            unlockContent.addView(it)
        }
        addDivider(unlockContent)
        val summaryBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Color.parseColor("#0B1215"), 14f, Color.parseColor("#1F2C29"))
            setPadding(dp(13), dp(11), dp(13), dp(11))
        }
        summaryBox.addView(
            tv(s(R.string.unlock_summary_title), 10.5f, textTertiary, bold = true).apply { letterSpacing = 0.08f },
        )
        unlockSummary = tv("", 12.5f, textPrimary).apply {
            setLineSpacing(0f, 1.25f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
        }
        summaryBox.addView(unlockSummary)
        unlockContent.addView(
            summaryBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) },
        )
        content.addView(unlockCard)

        // Permissions & deep guard ----------------------------------------------------------
        content.addView(
            sectionHeader(
                s(R.string.section_permissions_title),
                s(R.string.section_permissions_subtitle),
            ),
        )
        val permsCard = newCard()
        val permsContent = cardContent(permsCard, 16f)
        if (miuiLike) {
            miuiLockRow = buildActionRow(
                R.drawable.ic_lock,
                s(R.string.miui_lock_title),
                s(R.string.miui_lock_subtitle_todo),
                s(R.string.action_open),
            ) { onMiuiLockAction() }
            permsContent.addView(miuiLockRow.root)
            addDivider(permsContent)
        }
        dndRow = buildActionRow(
            R.drawable.ic_sound_off,
            s(R.string.dnd_title),
            s(R.string.action_checking),
            s(R.string.action_grant),
        ) { onDndAction() }
        permsContent.addView(dndRow.root)
        addDivider(permsContent)
        antiExitRow = buildActionRow(
            R.drawable.ic_shield,
            s(R.string.anti_exit_title),
            s(R.string.action_checking),
            s(R.string.action_grant),
        ) { onAntiExitAction() }
        permsContent.addView(antiExitRow.root)
        addDivider(permsContent)
        shizukuRow = buildActionRow(
            R.drawable.ic_terminal,
            s(R.string.shizuku_title),
            s(R.string.action_checking),
            s(R.string.action_connect),
        ) { onShizukuAction() }
        permsContent.addView(shizukuRow.root)
        addDivider(permsContent)
        deviceOwnerRow = buildActionRow(
            R.drawable.ic_lock,
            s(R.string.owner_title),
            s(R.string.action_checking),
            s(R.string.action_enable),
        ) { onDeviceOwnerAction() }
        permsContent.addView(deviceOwnerRow.root)
        addDivider(permsContent)
        languageRow = buildActionRow(
            R.drawable.ic_language,
            s(R.string.language_title),
            s(R.string.language_subtitle_system),
            s(R.string.action_change),
        ) { onLanguageAction() }
        permsContent.addView(languageRow.root)
        content.addView(permsCard)

        // Notes ----------------------------------------------------------------------------
        content.addView(sectionHeader(s(R.string.section_notes_title), s(R.string.section_notes_subtitle)))
        val notesCard = newCard(Color.parseColor("#0D1417"), Color.parseColor("#1C2A27"), 20f)
        val notesContent = cardContent(notesCard, 16f)
        val notes = listOf(
            s(R.string.note_display),
            s(R.string.note_vendor_lockscreen),
            s(R.string.note_power),
            s(R.string.note_limits),
            s(R.string.note_restore),
        )
        notes.forEachIndexed { index, note ->
            notesContent.addView(
                tv("•  $note", 12.5f, textSecondary).apply {
                    setLineSpacing(0f, 1.35f)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { if (index > 0) topMargin = dp(9) }
                },
            )
        }
        content.addView(notesCard)

        content.addView(
            tv(s(R.string.footer_text, BuildConfig.VERSION_NAME), 11f, textTertiary).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(22) }
            },
        )

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        root.addView(
            scroll,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        ViewCompat.requestApplyInsets(scroll)
        return root
    }

    private fun buildSwitchRow(
        rule: Rule,
        iconRes: Int,
        title: String,
        subtitle: String,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(
            iconBox(iconRes, 38, color(R.color.accent), 0x1A72F2CE.toInt(), 11),
            LinearLayout.LayoutParams(dp(38), dp(38)),
        )
        val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textColumn.addView(tv(title, 15.5f, color(R.color.text_primary), medium = true))
        textColumn.addView(
            tv(subtitle, 12f, color(R.color.text_secondary)).apply {
                setLineSpacing(0f, 1.2f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(3) }
            },
        )
        row.addView(
            textColumn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(4)
            },
        )
        val switch = MaterialSwitch(this).apply {
            contentDescription = title
            minimumWidth = dp(48)
            thumbTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.switch_thumb)
            trackTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.switch_track)
            trackDecorationTintList =
                ContextCompat.getColorStateList(this@MainActivity, R.color.switch_thumb)
            setOnCheckedChangeListener { _, isChecked ->
                if (!updatingUi) onRuleToggled(rule, isChecked)
            }
        }
        ruleSwitches[rule] = switch
        row.addView(
            switch,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        return row
    }

    private fun buildTapCountRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(50), 0, 0, dp(9))
        }
        row.addView(
            tv(s(R.string.taps_count_prompt), 13f, color(R.color.text_secondary)),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        tapMinus = countButton("−") { changeTapCount(-1) }
        tapCountValue = tv(s(R.string.taps_count_value, 5), 15f, color(R.color.text_primary), bold = true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(54)
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(38))
        }
        tapPlus = countButton("+") { changeTapCount(1) }
        row.addView(tapMinus, LinearLayout.LayoutParams(dp(38), dp(38)))
        row.addView(tapCountValue)
        row.addView(tapPlus, LinearLayout.LayoutParams(dp(38), dp(38)))
        return row
    }

    private fun countButton(label: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(this).apply {
            isAllCaps = false
            text = label
            textSize = 21f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            minWidth = dp(38)
            minimumWidth = dp(38)
            minHeight = dp(38)
            minimumHeight = dp(38)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(11)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1A2622"))
            setTextColor(color(R.color.accent))
            rippleColor = ColorStateList.valueOf(0x3372F2CE)
            setOnClickListener { onClick() }
        }

    private fun buildActionRow(
        iconRes: Int,
        title: String,
        subtitle: String,
        buttonText: String,
        onClick: () -> Unit,
    ): ActionRowUi {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(
            iconBox(iconRes, 36, color(R.color.accent), 0x1A72F2CE.toInt(), 10),
            LinearLayout.LayoutParams(dp(36), dp(36)),
        )
        val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textColumn.addView(tv(title, 15f, color(R.color.text_primary), medium = true))
        val subtitleView = tv(subtitle, 12f, color(R.color.text_secondary)).apply {
            setLineSpacing(0f, 1.22f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) }
        }
        textColumn.addView(subtitleView)
        row.addView(
            textColumn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(8)
            },
        )
        val button = MaterialButton(this).apply {
            isAllCaps = false
            textSize = 12.5f
            setPadding(dp(13), 0, dp(13), 0)
            minWidth = dp(68)
            minimumWidth = dp(68)
            minHeight = dp(36)
            minimumHeight = dp(36)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(12)
            setOnClickListener { onClick() }
        }
        styleActionButton(button, buttonText, ActionKind.NORMAL)
        row.addView(
            button,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(36),
            ),
        )
        return ActionRowUi(row, subtitleView, button)
    }

    private fun sectionHeader(title: String, subtitle: String): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(27) }
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            View(this).apply { background = roundedBg(color(R.color.accent), 99f) },
            LinearLayout.LayoutParams(dp(4), dp(17)).apply { marginEnd = dp(9) },
        )
        titleRow.addView(tv(title, 18f, color(R.color.text_primary), bold = true))
        wrapper.addView(titleRow)
        wrapper.addView(
            tv(subtitle, 12.5f, color(R.color.text_secondary)).apply {
                setLineSpacing(0f, 1.25f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(6) }
            },
        )
        return wrapper
    }

    private fun addDivider(parent: LinearLayout) {
        parent.addView(
            View(this).apply { setBackgroundColor(Color.parseColor("#1F2B28")) },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1),
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            },
        )
    }

    private fun newCard(
        fill: Int = color(R.color.card),
        stroke: Int = color(R.color.outline),
        radiusDp: Float = 24f,
    ): MaterialCardView = MaterialCardView(this).apply {
        setCardBackgroundColor(fill)
        strokeColor = stroke
        strokeWidth = dp(1)
        radius = dp(radiusDp).toFloat()
        cardElevation = 0f
        preventCornerOverlap = false
        isClickable = false
        isFocusable = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(12) }
    }

    private fun cardContent(card: MaterialCardView, paddingDp: Float): LinearLayout {
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
        }
        card.addView(
            inner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        return inner
    }

    private fun iconBox(
        iconRes: Int,
        sizeDp: Int,
        tint: Int,
        fill: Int,
        radiusDp: Int,
    ): ImageView = ImageView(this).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val pad = (sizeDp * 0.24f).toInt()
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        background = roundedBg(fill, radiusDp.toFloat())
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun tv(
        text: CharSequence,
        sizeSp: Float,
        textColor: Int,
        bold: Boolean = false,
        medium: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(textColor)
        includeFontPadding = false
        typeface = Typeface.create(
            if (medium) "sans-serif-medium" else "sans-serif",
            if (bold) Typeface.BOLD else Typeface.NORMAL,
        )
    }

    private fun roundedBg(
        fill: Int,
        radiusDp: Float,
        stroke: Int? = null,
        strokeDp: Float = 1f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(fill)
        if (stroke != null) setStroke(dp(strokeDp), stroke)
    }

    private fun styleActionButton(button: MaterialButton, text: String, kind: ActionKind) {
        val accent = color(R.color.accent)
        val danger = color(R.color.danger)
        val (bg, fg, stroke) = when (kind) {
            ActionKind.NORMAL -> Triple(Color.TRANSPARENT, accent, Color.parseColor("#3B655C"))
            ActionKind.READY -> Triple(Color.parseColor("#193A31"), accent, Color.parseColor("#193A31"))
            ActionKind.DANGER -> Triple(Color.TRANSPARENT, danger, Color.parseColor("#6B3B39"))
        }
        button.text = text
        button.backgroundTintList = ColorStateList.valueOf(bg)
        button.setTextColor(fg)
        button.strokeColor = ColorStateList.valueOf(stroke)
        button.strokeWidth = dp(1)
        button.rippleColor = ColorStateList.valueOf(0x3372F2CE)
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun dp(value: Int): Int = dp(value.toFloat())
    private fun color(id: Int): Int = ContextCompat.getColor(this, id)

    /** Resource lookup with formatting arguments; the activity context carries the app locale. */
    private fun s(id: Int, vararg args: Any): String = getString(id, *args)

    private fun exitReasonText(reason: String): String = s(
        when (reason) {
            ExitReasons.TAP -> R.string.exit_tap
            ExitReasons.VOLUME_UP -> R.string.exit_volume_up
            ExitReasons.VOLUME_DOWN -> R.string.exit_volume_down
            ExitReasons.VOLUME_BOTH -> R.string.exit_volume_both
            ExitReasons.CHARGING -> R.string.exit_charging
            ExitReasons.SERVICE_STOPPED -> R.string.exit_service_stopped
            ExitReasons.START_FAILED -> R.string.exit_start_failed
            else -> R.string.exit_unknown
        },
    )

    private fun unlockSummaryText(config: UnlockConfig): String {
        val parts = config.parts().map { part ->
            when (part) {
                UnlockPart.VOLUME_UP -> s(R.string.gesture_volume_up_short)
                UnlockPart.VOLUME_DOWN -> s(R.string.gesture_volume_down_short)
                UnlockPart.VOLUME_BOTH -> s(R.string.gesture_volume_both_short)
                UnlockPart.CHARGING -> s(R.string.gesture_charging_short)
                UnlockPart.TAPS -> s(R.string.gesture_taps_short, config.tapCount)
            }
        }
        return if (parts.isEmpty()) s(R.string.unlock_summary_none) else parts.joinToString(" · ")
    }

    // ---------------------------------------------------------------------------------------
    // State and UI refresh
    // ---------------------------------------------------------------------------------------

    private fun isDndGranted(): Boolean = try {
        getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
    } catch (_: Throwable) {
        false
    }

    private fun refreshState() {
        currentConfig = unlockSettings.load()
        dndReady = isDndGranted()
        overlayReady = try { Settings.canDrawOverlays(this) } catch (_: Throwable) { false }
        shizukuInstalled = ShizukuManager.isShizukuInstalled(this)
        shizukuBinderAlive = ShizukuManager.isBinderAlive()
        shizukuReady = ShizukuManager.hasPermission()
        deviceOwner = ShizukuManager.isDeviceOwner(this)
        miuiLockAcknowledged = isMiuiLockAcknowledged()
        val antiExitReady = overlayReady || shizukuReady || deviceOwner
        val active = store.active && !store.exiting

        updatingUi = true
        for ((rule, sw) in ruleSwitches) {
            val checked = when (rule) {
                Rule.VOLUME_UP -> currentConfig.volumeUp
                Rule.VOLUME_DOWN -> currentConfig.volumeDown
                Rule.VOLUME_BOTH -> currentConfig.volumeBoth
                Rule.CHARGING -> currentConfig.charging
                Rule.TAPS -> currentConfig.taps
            }
            if (sw.isChecked != checked) sw.isChecked = checked
            sw.isEnabled = !active
        }
        tapCountRow.visibility = if (currentConfig.taps) View.VISIBLE else View.GONE
        tapCountValue.text = s(R.string.taps_count_value, currentConfig.tapCount)
        tapMinus.isEnabled = !active && currentConfig.tapCount > UnlockConfig.MIN_TAPS
        tapPlus.isEnabled = !active && currentConfig.tapCount < UnlockConfig.MAX_TAPS
        tapMinus.alpha = if (tapMinus.isEnabled) 1f else 0.35f
        tapPlus.alpha = if (tapPlus.isEnabled) 1f else 0.35f
        unlockSummary.text = unlockSummaryText(currentConfig)
        updatingUi = false

        // Hero button and readiness helper
        if (active) {
            startButton.text = s(R.string.start_return)
            startButton.isEnabled = true
            startHelper.text = s(R.string.start_helper_running)
            startHelper.setTextColor(color(R.color.accent))
        } else {
            startButton.text = s(R.string.start_enter)
            startButton.isEnabled = true
            val missing = mutableListOf<String>()
            if (miuiLike && !miuiLockAcknowledged) missing.add(s(R.string.missing_lock_display))
            if (!dndReady) missing.add(s(R.string.missing_silence))
            if (!antiExitReady) missing.add(s(R.string.missing_anti_exit))
            if (missing.isEmpty()) {
                startHelper.text = if (deviceOwner) {
                    s(R.string.start_helper_all_ready_owner)
                } else {
                    s(R.string.start_helper_all_ready)
                }
                startHelper.setTextColor(color(R.color.accent))
            } else {
                startHelper.text = s(R.string.start_helper_missing, missing.joinToString(s(R.string.list_separator)))
                startHelper.setTextColor(color(R.color.warm))
            }
        }

        // Chips
        setChip(chipViews[0], s(R.string.chip_silence), if (dndReady) s(R.string.status_ready) else s(R.string.status_pending), dndReady)
        setChip(chipViews[1], s(R.string.chip_anti_exit), if (antiExitReady) s(R.string.status_ready) else s(R.string.status_pending), antiExitReady)
        setChip(
            chipViews[2],
            "Shizuku",
            if (shizukuReady) s(R.string.status_connected) else s(R.string.status_offline),
            shizukuReady,
        )

        // Xiaomi/Redmi/POCO vendor permission row
        if (miuiLike) {
            miuiLockRow.subtitle.text = if (miuiLockAcknowledged) {
                s(R.string.miui_lock_subtitle_ack)
            } else {
                s(R.string.miui_lock_subtitle_todo)
            }
            styleActionButton(
                miuiLockRow.button,
                if (miuiLockAcknowledged) s(R.string.action_confirmed) else s(R.string.action_open),
                if (miuiLockAcknowledged) ActionKind.READY else ActionKind.NORMAL,
            )
        }

        // DND row
        dndRow.subtitle.text = when {
            dndReady -> s(R.string.dnd_subtitle_ready)
            shizukuReady -> s(R.string.dnd_subtitle_shizuku)
            else -> s(R.string.dnd_subtitle_manual)
        }
        styleActionButton(
            dndRow.button,
            if (dndReady) s(R.string.status_ready) else if (shizukuReady) s(R.string.action_auto_grant) else s(R.string.action_grant),
            if (dndReady) ActionKind.READY else ActionKind.NORMAL,
        )
        dndRow.button.isEnabled = !busyShizuku
        dndRow.button.alpha = if (busyShizuku) 0.55f else 1f

        // Anti-exit row
        antiExitRow.subtitle.text = when {
            deviceOwner -> s(R.string.anti_exit_subtitle_owner)
            overlayReady -> s(R.string.anti_exit_subtitle_overlay)
            shizukuReady -> s(R.string.anti_exit_subtitle_shizuku)
            else -> s(R.string.anti_exit_subtitle_none)
        }
        styleActionButton(
            antiExitRow.button,
            if (antiExitReady) s(R.string.status_ready) else if (shizukuReady) s(R.string.action_auto_grant) else s(R.string.action_grant),
            if (antiExitReady) ActionKind.READY else ActionKind.NORMAL,
        )
        antiExitRow.button.isEnabled = !busyShizuku
        antiExitRow.button.alpha = if (busyShizuku) 0.55f else 1f

        // Shizuku row
        when {
            !shizukuInstalled -> {
                shizukuRow.subtitle.text = s(R.string.shizuku_subtitle_not_installed)
                styleActionButton(shizukuRow.button, s(R.string.action_learn), ActionKind.NORMAL)
            }
            !shizukuBinderAlive -> {
                shizukuRow.subtitle.text = s(R.string.shizuku_subtitle_not_running)
                styleActionButton(shizukuRow.button, s(R.string.action_open_app), ActionKind.NORMAL)
            }
            !shizukuReady -> {
                shizukuRow.subtitle.text = s(R.string.shizuku_subtitle_need_auth)
                styleActionButton(shizukuRow.button, s(R.string.action_authorize), ActionKind.NORMAL)
            }
            else -> {
                shizukuRow.subtitle.text = if (busyShizuku) {
                    s(R.string.shizuku_subtitle_granting)
                } else {
                    s(R.string.shizuku_subtitle_ready)
                }
                styleActionButton(
                    shizukuRow.button,
                    if (busyShizuku) s(R.string.action_working) else s(R.string.status_connected),
                    ActionKind.READY,
                )
            }
        }
        shizukuRow.button.isEnabled = !busyShizuku
        shizukuRow.button.alpha = if (busyShizuku) 0.55f else 1f

        // Device owner row
        deviceOwnerRow.subtitle.text = when {
            deviceOwner -> s(R.string.owner_subtitle_on)
            shizukuReady -> s(R.string.owner_subtitle_can)
            else -> s(R.string.owner_subtitle_need)
        }
        when {
            busyDeviceOwner -> styleActionButton(deviceOwnerRow.button, s(R.string.action_working), ActionKind.NORMAL)
            deviceOwner -> styleActionButton(deviceOwnerRow.button, s(R.string.action_remove), ActionKind.DANGER)
            else -> styleActionButton(deviceOwnerRow.button, s(R.string.action_enable), ActionKind.NORMAL)
        }
        deviceOwnerRow.button.isEnabled = !busyDeviceOwner
        deviceOwnerRow.button.alpha = if (busyDeviceOwner) 0.55f else 1f

        // App language row (system default unless the user chose an override)
        val languageTag = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        languageRow.subtitle.text = when {
            languageTag.isEmpty() -> s(R.string.language_subtitle_system)
            languageTag.startsWith("zh", ignoreCase = true) -> s(R.string.language_subtitle_chinese)
            else -> s(R.string.language_subtitle_english)
        }
        styleActionButton(languageRow.button, s(R.string.action_change), ActionKind.NORMAL)
    }

    private fun setChip(chip: TextView, label: String, status: String, ready: Boolean) {
        chip.text = "$label · $status"
        chip.setTextColor(if (ready) color(R.color.accent) else color(R.color.warm))
        chip.background = roundedBg(
            if (ready) Color.parseColor("#16352D") else Color.parseColor("#302B20"),
            14f,
            if (ready) Color.parseColor("#29564A") else Color.parseColor("#524431"),
        )
    }

    // ---------------------------------------------------------------------------------------
    // Unlock rule edits
    // ---------------------------------------------------------------------------------------

    private fun onRuleToggled(rule: Rule, checked: Boolean) {
        val candidate = when (rule) {
            Rule.VOLUME_UP -> currentConfig.copy(volumeUp = checked)
            Rule.VOLUME_DOWN -> currentConfig.copy(volumeDown = checked)
            Rule.VOLUME_BOTH -> currentConfig.copy(volumeBoth = checked)
            Rule.CHARGING -> currentConfig.copy(charging = checked)
            Rule.TAPS -> currentConfig.copy(taps = checked)
        }
        if (!unlockSettings.save(candidate)) {
            updatingUi = true
            ruleSwitches[rule]?.isChecked = !checked
            updatingUi = false
            showSnack(s(R.string.snack_keep_one))
            return
        }
        currentConfig = candidate
        refreshState()
    }

    private fun changeTapCount(delta: Int) {
        val candidate = currentConfig.copy(
            tapCount = (currentConfig.tapCount + delta)
                .coerceIn(UnlockConfig.MIN_TAPS, UnlockConfig.MAX_TAPS),
        )
        if (candidate != currentConfig && unlockSettings.save(candidate)) {
            currentConfig = candidate
            refreshState()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Start fake-off
    // ---------------------------------------------------------------------------------------

    private fun onStartClicked() {
        if (store.active && !store.exiting) {
            // From a visible dashboard a direct launch is allowed even without overlay permission.
            try {
                startActivity(
                    Intent(this, FakeOffActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
                )
            } catch (t: Throwable) {
                showMessage(s(R.string.return_error_title), t.message ?: s(R.string.return_error_message))
            }
            return
        }
        currentConfig = unlockSettings.load()
        if (!currentConfig.hasAnyMethod) {
            showMessage(s(R.string.no_gestures_title), s(R.string.no_gestures_message))
            return
        }
        if (miuiLike && !miuiLockAcknowledged) {
            showMiuiLockStartDialog()
            return
        }
        continueStartChecks()
    }

    /**
     * On Xiaomi/Redmi/POCO, `setShowWhenLocked()` is ignored until the vendor-only
     * "Show on lock screen" permission is enabled manually in Other permissions. There is no
     * public API to read it, so we deep-link the vendor page and ask the user to confirm.
     */
    private fun showMiuiLockStartDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(s(R.string.miui_start_title))
            .setMessage(s(R.string.miui_start_message))
            .setNegativeButton(s(R.string.cancel), null)
            .setNeutralButton(s(R.string.open_permission_page)) { _, _ -> openMiuiPermissionPage() }
            .setPositiveButton(s(R.string.miui_i_enabled_continue)) { _, _ ->
                setMiuiLockAcknowledged(true)
                continueStartChecks()
            }
            .show()
    }

    private fun continueStartChecks() {
        val antiExitReady = overlayReady || shizukuReady || deviceOwner
        if (!dndReady || !antiExitReady) {
            val gaps = mutableListOf<String>()
            if (!dndReady) gaps.add(s(R.string.missing_gap_dnd))
            if (!antiExitReady) gaps.add(s(R.string.missing_gap_anti_exit))
            MaterialAlertDialogBuilder(this)
                .setTitle(s(R.string.start_missing_title))
                .setMessage(s(R.string.start_missing_message, gaps.joinToString("\n")))
                .setNegativeButton(s(R.string.cancel), null)
                .setPositiveButton(s(R.string.enter_anyway)) { _, _ -> requestNotificationAndStart() }
                .show()
        } else {
            requestNotificationAndStart()
        }
    }

    private fun onMiuiLockAction() {
        if (miuiLockAcknowledged) {
            openMiuiPermissionPage()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(s(R.string.miui_action_title))
            .setMessage(s(R.string.miui_action_message))
            .setNegativeButton(s(R.string.cancel), null)
            .setNeutralButton(s(R.string.miui_i_enabled)) { _, _ -> setMiuiLockAcknowledged(true) }
            .setPositiveButton(s(R.string.open_permission_page)) { _, _ -> openMiuiPermissionPage() }
            .show()
    }

    private fun isMiuiLockAcknowledged(): Boolean = getSharedPreferences(
        UI_PREFS_NAME,
        MODE_PRIVATE,
    ).getBoolean(KEY_MIUI_LOCK_ACK, false)

    private fun setMiuiLockAcknowledged(value: Boolean) {
        getSharedPreferences(UI_PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MIUI_LOCK_ACK, value)
            .apply()
        miuiLockAcknowledged = value
        refreshState()
    }

    private fun openMiuiPermissionPage() {
        val intents = MiuiCompat.permissionEditorIntents(packageName, applicationInfo.uid)
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
                // Try the next vendor editor component, then the standard app-details page.
            }
        }
        showMessage(
            s(R.string.miui_permission_failed_title),
            s(R.string.miui_permission_failed_message),
        )
    }

    private fun requestNotificationAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingStartAfterNotificationPermission = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startSessionNow()
        }
    }

    private fun startSessionNow() {
        val started = SessionManager.start(this)
        if (!started) {
            showMessage(s(R.string.start_failed_title), s(R.string.start_failed_message))
        } else {
            refreshState()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Permission actions
    // ---------------------------------------------------------------------------------------

    private fun onDndAction() {
        if (dndReady) {
            openDndSettings()
        } else if (shizukuReady) {
            applyShizukuGrantsAsync()
        } else {
            openDndSettings()
        }
    }

    private fun onAntiExitAction() {
        val antiExitReady = overlayReady || shizukuReady || deviceOwner
        if (!antiExitReady && shizukuReady) {
            applyShizukuGrantsAsync()
        } else {
            openOverlaySettings()
        }
    }

    private fun openDndSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Throwable) {
                showMessage(s(R.string.cannot_open_settings_title), s(R.string.settings_dnd_guide))
            }
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Throwable) {
                showMessage(s(R.string.cannot_open_settings_title), s(R.string.settings_overlay_guide))
            }
        }
    }

    private fun onShizukuAction() {
        if (busyShizuku) return
        if (!shizukuBinderAlive) {
            if (!ShizukuManager.isShizukuInstalled(this)) showInstallShizukuDialog()
            else showShizukuNotRunningDialog()
            return
        }
        if (!shizukuReady) {
            try {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST)
            } catch (t: Throwable) {
                showMessage(s(R.string.shizuku_request_failed_title), t.message ?: s(R.string.shizuku_retry_hint))
            }
            return
        }
        applyShizukuGrantsAsync()
    }

    private fun applyShizukuGrantsAsync() {
        if (busyShizuku) return
        if (!ShizukuManager.isReady()) {
            showSnack(s(R.string.shizuku_not_authorized))
            return
        }
        busyShizuku = true
        refreshState()
        Thread({
            val result = ShizukuManager.applyConvenienceGrants(applicationContext)
            runOnUiThread {
                busyShizuku = false
                if (isDestroyed) return@runOnUiThread
                refreshState()
                val dndNow = isDndGranted()
                val overlayNow = try { Settings.canDrawOverlays(this) } catch (_: Throwable) { false }
                when {
                    dndNow && overlayNow ->
                        showSnack(s(R.string.shizuku_grants_all))
                    dndNow || overlayNow -> showSnack(s(R.string.shizuku_grants_partial))
                    else -> showMessage(
                        s(R.string.shizuku_grants_failed_title),
                        s(
                            R.string.shizuku_grants_failed_message,
                            (result.dnd.display + "\n" + result.overlay.display).trim().take(500),
                        ),
                    )
                }
            }
        }, "fakeoff-shizuku-grants").apply { isDaemon = true }.start()
    }

    private fun showInstallShizukuDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(s(R.string.install_shizuku_title))
            .setMessage(s(R.string.install_shizuku_message))
            .setNegativeButton(s(R.string.cancel), null)
            .setPositiveButton(s(R.string.open_official_site)) { _, _ -> openShizukuWebsite() }
            .show()
    }

    private fun showShizukuNotRunningDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(s(R.string.shizuku_not_running_title))
            .setMessage(s(R.string.shizuku_not_running_message))
            .setNegativeButton(s(R.string.cancel), null)
            .setPositiveButton(s(R.string.shizuku_open)) { _, _ ->
                val launch = packageManager.getLaunchIntentForPackage(ShizukuManager.SHIZUKU_PACKAGE)
                if (launch == null) {
                    showMessage(s(R.string.shizuku_cannot_open_title), s(R.string.shizuku_open_manually))
                } else {
                    try { startActivity(launch) } catch (t: Throwable) {
                        showMessage(s(R.string.shizuku_cannot_open_title), t.message ?: s(R.string.shizuku_start_manually))
                    }
                }
            }
            .show()
    }

    private fun openShizukuWebsite() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/guide/setup/")))
        } catch (_: ActivityNotFoundException) {
            showMessage(s(R.string.shizuku_website_title), s(R.string.shizuku_website_message))
        } catch (t: Throwable) {
            showMessage(s(R.string.shizuku_browser_failed_title), s(R.string.shizuku_website_message))
        }
    }

    // ---------------------------------------------------------------------------------------
    // Device owner lock task
    // ---------------------------------------------------------------------------------------

    private fun onDeviceOwnerAction() {
        if (busyDeviceOwner) return
        if (ShizukuManager.isDeviceOwner(this)) {
            if (store.active) {
                showMessage(s(R.string.owner_exit_first_title), s(R.string.owner_exit_first_message))
                return
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(s(R.string.owner_remove_title))
                .setMessage(s(R.string.owner_remove_message))
                .setNegativeButton(s(R.string.cancel), null)
                .setPositiveButton(s(R.string.action_remove)) { _, _ -> removeDeviceOwnerNow() }
                .show()
            return
        }
        if (!ShizukuManager.isReady()) {
            showMessage(
                s(R.string.owner_need_shizuku_title),
                s(R.string.owner_need_shizuku_message),
            )
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(s(R.string.owner_enable_title))
            .setMessage(s(R.string.owner_enable_message))
            .setNegativeButton(s(R.string.cancel), null)
            .setPositiveButton(s(R.string.action_enable)) { _, _ -> enableDeviceOwnerNow() }
            .show()
    }

    private fun enableDeviceOwnerNow() {
        busyDeviceOwner = true
        refreshState()
        Thread({
            val result = ShizukuManager.provisionDeviceOwner(applicationContext)
            val nowOwner = ShizukuManager.isDeviceOwner(applicationContext)
            runOnUiThread {
                busyDeviceOwner = false
                if (isDestroyed) return@runOnUiThread
                refreshState()
                if (nowOwner) {
                    showMessage(
                        s(R.string.owner_enabled_title),
                        s(R.string.owner_enabled_message),
                    )
                } else {
                    showMessage(
                        s(R.string.owner_enable_failed_title),
                        s(R.string.owner_enable_failed_message, result.display.take(1100)),
                    )
                }
            }
        }, "fakeoff-device-owner").apply { isDaemon = true }.start()
    }

    private fun removeDeviceOwnerNow() {
        busyDeviceOwner = true
        refreshState()
        Thread({
            val removed = ShizukuManager.removeDeviceOwner(applicationContext)
            runOnUiThread {
                busyDeviceOwner = false
                if (isDestroyed) return@runOnUiThread
                refreshState()
                if (removed) {
                    showSnack(s(R.string.owner_removed_snack))
                } else {
                    showMessage(
                        s(R.string.owner_remove_failed_title),
                        s(R.string.owner_remove_failed_message),
                    )
                }
            }
        }, "fakeoff-device-owner-remove").apply { isDaemon = true }.start()
    }

    // ---------------------------------------------------------------------------------------
    // Small UI helpers
    // ---------------------------------------------------------------------------------------

    private fun onLanguageAction() {
        val currentTag = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        val checked = when {
            currentTag.isEmpty() -> 0
            currentTag.startsWith("zh", ignoreCase = true) -> 2
            else -> 1
        }
        val options = arrayOf(
            s(R.string.language_system),
            s(R.string.language_english),
            s(R.string.language_chinese),
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.language_dialog_title)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                dialog.dismiss()
                val tags = when (which) {
                    0 -> ""
                    1 -> "en"
                    else -> "zh-CN"
                }
                if (tags != currentTag) {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tags))
                    recreate()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showMessage(title: String, message: String) {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(s(R.string.got_it), null)
            .show()
    }

    private fun showSnack(message: String) {
        if (isFinishing || isDestroyed) return
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAG = "FakeOffMain"
        private const val SHIZUKU_PERMISSION_REQUEST = 0x5348
        private const val UI_PREFS_NAME = "fakeoff_ui"
        private const val KEY_MIUI_LOCK_ACK = "miui_lock_ack"
    }
}
