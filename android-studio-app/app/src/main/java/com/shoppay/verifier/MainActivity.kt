package com.shoppay.verifier

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

class MainActivity : AppCompatActivity() {

    private enum class Tab { LIVE, STAFF, RULES, SMS }

    private var isRegisterMode = false
    private var activeTab = Tab.LIVE
    private var suppressSwitchCallbacks = false
    private var keyboardOpen = false

    private var currentSettings: OwnerSettings? = null
    private var currentStaff: List<SalespersonItem> = emptyList()

    // Header & Containers
    private lateinit var rootContainer: LinearLayout
    private lateinit var topAppBar: LinearLayout
    private lateinit var txtHeaderSubtitle: TextView
    private lateinit var btnHeaderRefresh: MaterialButton
    private lateinit var authContainer: ScrollView
    private lateinit var mainContainer: FrameLayout
    private lateinit var bottomTabBar: LinearLayout

    // Auth Views
    private lateinit var txtAuthHeading: TextView
    private lateinit var btnModeSignIn: MaterialButton
    private lateinit var btnModeRegister: MaterialButton
    private lateinit var txtAuthError: TextView
    private lateinit var inputAuthEmail: EditText
    private lateinit var registerExtraFields: LinearLayout
    private lateinit var inputAuthPhone: EditText
    private lateinit var inputAuthShop: EditText
    private lateinit var inputAuthPassword: EditText
    private lateinit var btnAuthSubmit: MaterialButton

    // Tabs
    private lateinit var tabLive: ScrollView
    private lateinit var tabStaff: ScrollView
    private lateinit var tabRules: ScrollView
    private lateinit var tabSms: ScrollView
    private lateinit var navTabLive: MaterialButton
    private lateinit var navTabStaff: MaterialButton
    private lateinit var navTabRules: MaterialButton
    private lateinit var navTabSms: MaterialButton

    // Tab 1: Live
    private lateinit var txtSummaryAmount: TextView
    private lateinit var txtSummaryCounts: TextView
    private lateinit var txtSummaryStaff: TextView
    private lateinit var listTransactions: LinearLayout

    // Tab 2: Staff
    private lateinit var inputStaffName: EditText
    private lateinit var inputStaffNote: EditText
    private lateinit var inputStaffChatId: EditText
    private lateinit var switchStaffOnDuty: MaterialSwitch
    private lateinit var btnAddStaff: MaterialButton
    private lateinit var listStaff: LinearLayout

    // Tab 3: Rules
    private lateinit var inputNewBankId: EditText
    private lateinit var btnAddBankId: MaterialButton
    private lateinit var listWhitelist: LinearLayout
    private lateinit var switchHideBalance: MaterialSwitch
    private lateinit var switchIgnoreDebits: MaterialSwitch
    private lateinit var inputSimSender: EditText
    private lateinit var inputSimMessage: EditText
    private lateinit var btnRunSimulation: MaterialButton
    private lateinit var txtSimResult: TextView

    // Tab 4: SMS Bridge & Connection
    private lateinit var txtPermissionDetails: TextView
    private lateinit var txtLastForwardLog: TextView
    private lateinit var txtAccountConnectionInfo: TextView
    private lateinit var switchForwardingEnabled: MaterialSwitch

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshSmsBridgeViews()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = true
        }

        bindViews()
        applyWindowInsets()
        setupKeyboardAutoScroll()
        setupAuthListeners()
        setupTabListeners()
        setupStaffListeners()
        setupRulesListeners()
        setupSmsBridgeListeners()

        updateAuthModeButtons()

        if (BridgeConfig.getAuthToken(this).isNotEmpty()) {
            showMainWorkspace()
            loadAllWorkspaceData()
        } else {
            showAuthScreen()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSmsBridgeViews()
        val ownerId = currentOwnerKey()
        if (BridgeConfig.getAuthToken(this).isNotEmpty() &&
            (LocalDeviceStore.getStaffSyncMeta(this, ownerId).pendingSync ||
                LocalDeviceStore.getRulesSyncMeta(this, ownerId).pendingSync)
        ) {
            SheetSyncWorker.enqueue(this)
        }
    }

    private fun currentOwnerKey(): String =
        BridgeConfig.getUserId(this).ifEmpty { BridgeConfig.getUserEmail(this) }

    private fun nowIsoString(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        topAppBar = findViewById(R.id.topAppBar)
        txtHeaderSubtitle = findViewById(R.id.txtHeaderSubtitle)
        btnHeaderRefresh = findViewById(R.id.btnHeaderRefresh)
        authContainer = findViewById(R.id.authContainer)
        mainContainer = findViewById(R.id.mainContainer)
        bottomTabBar = findViewById(R.id.bottomTabBar)

        txtAuthHeading = findViewById(R.id.txtAuthHeading)
        btnModeSignIn = findViewById(R.id.btnModeSignIn)
        btnModeRegister = findViewById(R.id.btnModeRegister)
        txtAuthError = findViewById(R.id.txtAuthError)
        inputAuthEmail = findViewById(R.id.inputAuthEmail)
        registerExtraFields = findViewById(R.id.registerExtraFields)
        inputAuthPhone = findViewById(R.id.inputAuthPhone)
        inputAuthShop = findViewById(R.id.inputAuthShop)
        inputAuthPassword = findViewById(R.id.inputAuthPassword)
        btnAuthSubmit = findViewById(R.id.btnAuthSubmit)

        tabLive = findViewById(R.id.tabLive)
        tabStaff = findViewById(R.id.tabStaff)
        tabRules = findViewById(R.id.tabRules)
        tabSms = findViewById(R.id.tabSms)
        navTabLive = findViewById(R.id.navTabLive)
        navTabStaff = findViewById(R.id.navTabStaff)
        navTabRules = findViewById(R.id.navTabRules)
        navTabSms = findViewById(R.id.navTabSms)

        txtSummaryAmount = findViewById(R.id.txtSummaryAmount)
        txtSummaryCounts = findViewById(R.id.txtSummaryCounts)
        txtSummaryStaff = findViewById(R.id.txtSummaryStaff)
        listTransactions = findViewById(R.id.listTransactions)

        inputStaffName = findViewById(R.id.inputStaffName)
        inputStaffNote = findViewById(R.id.inputStaffNote)
        inputStaffChatId = findViewById(R.id.inputStaffChatId)
        switchStaffOnDuty = findViewById(R.id.switchStaffOnDuty)
        btnAddStaff = findViewById(R.id.btnAddStaff)
        listStaff = findViewById(R.id.listStaff)

        inputNewBankId = findViewById(R.id.inputNewBankId)
        btnAddBankId = findViewById(R.id.btnAddBankId)
        listWhitelist = findViewById(R.id.listWhitelist)
        switchHideBalance = findViewById(R.id.switchHideBalance)
        switchIgnoreDebits = findViewById(R.id.switchIgnoreDebits)
        inputSimSender = findViewById(R.id.inputSimSender)
        inputSimMessage = findViewById(R.id.inputSimMessage)
        btnRunSimulation = findViewById(R.id.btnRunSimulation)
        txtSimResult = findViewById(R.id.txtSimResult)

        txtPermissionDetails = findViewById(R.id.txtPermissionDetails)
        txtLastForwardLog = findViewById(R.id.txtLastForwardLog)
        txtAccountConnectionInfo = findViewById(R.id.txtAccountConnectionInfo)
        switchForwardingEnabled = findViewById(R.id.switchForwardingEnabled)
    }

    private fun applyWindowInsets() {
        val density = resources.displayMetrics.density
        val headerHorizontalPad = (18 * density).toInt()
        val headerBottomPad = (14 * density).toInt()
        val headerExtraTopPad = (14 * density).toInt()
        val authPad = (18 * density).toInt()
        val tabPad = (16 * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, windowInsets ->
            val systemBars = windowInsets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                    WindowInsetsCompat.Type.navigationBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val isImeVisible = ime.bottom > systemBars.bottom
            keyboardOpen = isImeVisible

            topAppBar.setPadding(
                headerHorizontalPad + systemBars.left,
                systemBars.top + headerExtraTopPad,
                headerHorizontalPad + systemBars.right,
                headerBottomPad
            )

            val isSignedIn = BridgeConfig.getAuthToken(this).isNotEmpty()
            bottomTabBar.visibility = if (isSignedIn && !isImeVisible) View.VISIBLE else View.GONE
            bottomTabBar.setPadding(
                systemBars.left,
                0,
                systemBars.right,
                systemBars.bottom
            )

            val bottomInset = maxOf(systemBars.bottom, ime.bottom)
            authContainer.setPadding(
                authPad + systemBars.left,
                authPad,
                authPad + systemBars.right,
                authPad + bottomInset
            )

            val tabBottomPad = if (isImeVisible) ime.bottom + tabPad else tabPad
            for (sv in listOf(tabLive, tabStaff, tabRules, tabSms)) {
                sv.setPadding(
                    tabPad + systemBars.left,
                    tabPad,
                    tabPad + systemBars.right,
                    tabBottomPad
                )
            }

            if (isImeVisible) {
                scrollFocusedFieldIntoView()
            }

            windowInsets
        }
    }

    private fun setupKeyboardAutoScroll() {
        val scrollTarget: (ScrollView, View) -> Unit = { sv, target ->
            sv.postDelayed({
                val rect = Rect()
                target.getDrawingRect(rect)
                sv.offsetDescendantRectToMyCoords(target, rect)
                val extraBottom = (96 * resources.displayMetrics.density).toInt()
                sv.smoothScrollTo(0, maxOf(0, rect.bottom - sv.height + extraBottom))
            }, 180)
        }

        for (field in listOf(inputSimSender, inputSimMessage, inputNewBankId)) {
            field.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) scrollTarget(tabRules, v)
            }
        }

        for (field in listOf(inputStaffName, inputStaffNote, inputStaffChatId)) {
            field.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) scrollTarget(tabStaff, v)
            }
        }
    }

    private fun scrollFocusedFieldIntoView() {
        val focused = currentFocus ?: return
        val targetScroll = when (activeTab) {
            Tab.RULES -> tabRules
            Tab.STAFF -> tabStaff
            Tab.SMS -> tabSms
            Tab.LIVE -> tabLive
        }
        val activeContainer = if (authContainer.visibility == View.VISIBLE) authContainer else targetScroll
        activeContainer.post {
            val rect = Rect()
            focused.getDrawingRect(rect)
            try {
                activeContainer.offsetDescendantRectToMyCoords(focused, rect)
                val extra = (64 * resources.displayMetrics.density).toInt()
                activeContainer.smoothScrollTo(0, maxOf(0, rect.bottom - activeContainer.height + extra))
            } catch (_: IllegalArgumentException) {
                // Focused view is not inside activeContainer
            }
        }
    }

    private fun updateAuthModeButtons() {
        val teal = ContextCompat.getColor(this, R.color.brand_teal)
        val white = Color.WHITE
        val slateText = ContextCompat.getColor(this, R.color.text_slate_600)
        val borderColor = ContextCompat.getColor(this, R.color.border_slate_300)

        if (isRegisterMode) {
            btnModeRegister.backgroundTintList = ColorStateList.valueOf(teal)
            btnModeRegister.setTextColor(white)
            btnModeRegister.strokeWidth = 0

            btnModeSignIn.backgroundTintList = ColorStateList.valueOf(white)
            btnModeSignIn.setTextColor(slateText)
            btnModeSignIn.strokeColor = ColorStateList.valueOf(borderColor)
            btnModeSignIn.strokeWidth = (resources.displayMetrics.density * 1).toInt()

            registerExtraFields.visibility = View.VISIBLE
            txtAuthHeading.text = "Create Shop Account"
            btnAuthSubmit.text = "Create Account"
        } else {
            btnModeSignIn.backgroundTintList = ColorStateList.valueOf(teal)
            btnModeSignIn.setTextColor(white)
            btnModeSignIn.strokeWidth = 0

            btnModeRegister.backgroundTintList = ColorStateList.valueOf(white)
            btnModeRegister.setTextColor(slateText)
            btnModeRegister.strokeColor = ColorStateList.valueOf(borderColor)
            btnModeRegister.strokeWidth = (resources.displayMetrics.density * 1).toInt()

            registerExtraFields.visibility = View.GONE
            txtAuthHeading.text = "Welcome back"
            btnAuthSubmit.text = "Sign In"
        }
    }

    private fun setupAuthListeners() {
        btnModeSignIn.setOnClickListener {
            isRegisterMode = false
            txtAuthError.visibility = View.GONE
            updateAuthModeButtons()
        }

        btnModeRegister.setOnClickListener {
            isRegisterMode = true
            txtAuthError.visibility = View.GONE
            updateAuthModeButtons()
        }

        btnAuthSubmit.setOnClickListener {
            val email = inputAuthEmail.text.toString().trim()
            val password = inputAuthPassword.text.toString()
            val serverUrl = BridgeConfig.DEFAULT_APP_URL

            if (email.isEmpty() || password.isEmpty()) {
                showAuthError("Email and password are required.")
                return@setOnClickListener
            }

            btnAuthSubmit.isEnabled = false
            txtAuthError.visibility = View.GONE

            lifecycleScope.launch {
                try {
                    val result = if (isRegisterMode) {
                        val phone = inputAuthPhone.text.toString().trim()
                        val shop = inputAuthShop.text.toString().trim()
                        if (phone.isEmpty() || shop.isEmpty()) {
                            showAuthError("Phone number and shop name are required.")
                            btnAuthSubmit.isEnabled = true
                            return@launch
                        }
                        ApiClient.register(serverUrl, email, phone, shop, password)
                    } else {
                        ApiClient.login(serverUrl, email, password)
                    }

                    BridgeConfig.saveSession(
                        this@MainActivity,
                        result.token,
                        result.user.id,
                        result.user.email,
                        result.user.shopName
                    )
                    inputAuthPassword.setText("")
                    showMainWorkspace()
                    loadAllWorkspaceData()
                    if (!hasReceiveSmsPermission() || !hasReadSmsPermission()) {
                        switchToTab(Tab.SMS)
                        Toast.makeText(
                            this@MainActivity,
                            "Tap Grant SMS Permissions to start auto-forwarding.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } catch (ex: Exception) {
                    showAuthError(ex.message ?: "Unable to sign in. Check your connection.")
                } finally {
                    btnAuthSubmit.isEnabled = true
                }
            }
        }
    }

    private fun setupTabListeners() {
        btnHeaderRefresh.setOnClickListener { loadAllWorkspaceData() }
        navTabLive.setOnClickListener { switchToTab(Tab.LIVE) }
        navTabStaff.setOnClickListener { switchToTab(Tab.STAFF) }
        navTabRules.setOnClickListener { switchToTab(Tab.RULES) }
        navTabSms.setOnClickListener { switchToTab(Tab.SMS) }
    }

    private fun setupStaffListeners() {
        btnAddStaff.setOnClickListener {
            val name = inputStaffName.text.toString().trim()
            val note = inputStaffNote.text.toString().trim()
            val chatId = inputStaffChatId.text.toString().trim()
            val onDuty = switchStaffOnDuty.isChecked

            if (name.isEmpty() || !Regex("^-?\\d{5,20}$").matches(chatId)) {
                Toast.makeText(
                    this,
                    "Enter a valid name and numeric Telegram Chat ID.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            val newPerson = SalespersonItem(
                id = "sp_${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}",
                name = name,
                phoneNote = note,
                telegramChatId = chatId,
                isOnDuty = onDuty,
                createdAt = nowIsoString()
            )
            inputStaffName.setText("")
            inputStaffNote.setText("")
            inputStaffChatId.setText("")
            persistStaffAndSync(currentStaff + newPerson)
        }
    }

    private fun persistStaffAndSync(nextList: List<SalespersonItem>) {
        val ownerId = currentOwnerKey()
        val token = BridgeConfig.getAuthToken(this)
        val baseUrl = BridgeConfig.DEFAULT_APP_URL

        currentStaff = nextList
        LocalDeviceStore.saveSalespeople(
            context = this,
            ownerId = ownerId,
            list = nextList,
            pendingSync = true,
            statusMessage = "Syncing in background..."
        )
        renderStaffList()

        lifecycleScope.launch {
            try {
                val (syncedList, synced, sheetMsg) = ApiClient.syncSalespeople(baseUrl, token, nextList)
                currentStaff = syncedList
                LocalDeviceStore.saveSalespeople(
                    context = this@MainActivity,
                    ownerId = ownerId,
                    list = syncedList,
                    pendingSync = !synced,
                    statusMessage = sheetMsg ?: "Synced",
                    syncedAt = if (synced) nowIsoString() else null
                )
                if (!synced) {
                    SheetSyncWorker.enqueue(this@MainActivity)
                }
                renderStaffList()
            } catch (ex: Exception) {
                if (ex is ApiException && ex.statusCode == 401) {
                    handleApiError(ex)
                } else {
                    LocalDeviceStore.saveSalespeople(
                        context = this@MainActivity,
                        ownerId = ownerId,
                        list = nextList,
                        pendingSync = true,
                        statusMessage = "Queued for background sync"
                    )
                    SheetSyncWorker.enqueue(this@MainActivity)
                    renderStaffList()
                }
            }
        }
    }

    private fun setupRulesListeners() {
        btnAddBankId.setOnClickListener {
            val cleanId = inputNewBankId.text.toString().trim()
            val settings = currentSettings ?: OwnerSettings(
                bankWhitelist = emptyList(),
                hideAccountBalance = false,
                ignoreDebitsAndOtps = false,
                webhookApiKey = BridgeConfig.getApiKey(this),
                hasBotToken = false,
                botTokenMasked = "",
                botUsername = null,
                botTokenLockedByEnv = false
            )
            if (cleanId.isEmpty()) return@setOnClickListener
            if (settings.bankWhitelist.any { it.equals(cleanId, ignoreCase = true) }) {
                Toast.makeText(this, "\"$cleanId\" is already whitelisted.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val nextList = settings.bankWhitelist + cleanId
            val arr = JSONArray()
            nextList.forEach { arr.put(it) }
            inputNewBankId.setText("")
            updateSettingsPatch(
                patch = JSONObject().put("bankWhitelist", arr),
                optimistic = settings.copy(bankWhitelist = nextList)
            )
        }

        switchHideBalance.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchCallbacks) {
                val updated = currentSettings?.copy(hideAccountBalance = isChecked)
                updateSettingsPatch(JSONObject().put("hideAccountBalance", isChecked), updated)
            }
        }

        switchIgnoreDebits.setOnCheckedChangeListener { _, isChecked ->
            if (!suppressSwitchCallbacks) {
                val updated = currentSettings?.copy(ignoreDebitsAndOtps = isChecked)
                updateSettingsPatch(JSONObject().put("ignoreDebitsAndOtps", isChecked), updated)
            }
        }

        btnRunSimulation.setOnClickListener {
            val sender = inputSimSender.text.toString().trim()
            val msg = inputSimMessage.text.toString().trim()
            if (sender.isEmpty() || msg.isEmpty()) {
                Toast.makeText(this, "Enter sender ID and sample SMS.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val token = BridgeConfig.getAuthToken(this)
            val baseUrl = BridgeConfig.DEFAULT_APP_URL
            btnRunSimulation.isEnabled = false
            lifecycleScope.launch {
                try {
                    val outcome = ApiClient.simulateSms(
                        baseUrl,
                        token,
                        sender,
                        msg,
                        nowIsoString()
                    )
                    txtSimResult.text = outcome
                    txtSimResult.visibility = View.VISIBLE
                    loadTransactionsOnly()
                } catch (ex: Exception) {
                    handleApiError(ex)
                } finally {
                    btnRunSimulation.isEnabled = true
                }
            }
        }
    }

    private fun updateSettingsPatch(
        patch: JSONObject,
        optimistic: OwnerSettings? = null
    ) {
        val ownerId = currentOwnerKey()
        val token = BridgeConfig.getAuthToken(this)
        val baseUrl = BridgeConfig.DEFAULT_APP_URL

        if (optimistic != null) {
            currentSettings = optimistic
            LocalDeviceStore.saveSettings(
                context = this,
                ownerId = ownerId,
                settings = optimistic,
                pendingSync = true,
                statusMessage = "Syncing in background..."
            )
            renderSettingsViews()
        }

        lifecycleScope.launch {
            try {
                val (updated, synced, syncMsg) = ApiClient.updateSettings(baseUrl, token, patch)
                currentSettings = updated
                LocalDeviceStore.saveSettings(
                    context = this@MainActivity,
                    ownerId = ownerId,
                    settings = updated,
                    pendingSync = !synced,
                    statusMessage = syncMsg ?: "Synced",
                    syncedAt = if (synced) nowIsoString() else null
                )
                if (!synced) {
                    SheetSyncWorker.enqueue(this@MainActivity)
                }
                renderSettingsViews()
            } catch (ex: Exception) {
                if (ex is ApiException && ex.statusCode == 401) {
                    handleApiError(ex)
                } else if (optimistic != null) {
                    LocalDeviceStore.saveSettings(
                        context = this@MainActivity,
                        ownerId = ownerId,
                        settings = optimistic,
                        pendingSync = true,
                        statusMessage = "Queued for background sync"
                    )
                    SheetSyncWorker.enqueue(this@MainActivity)
                    renderSettingsViews()
                } else {
                    handleApiError(ex)
                }
            }
        }
    }

    private fun setupSmsBridgeListeners() {
        findViewById<MaterialButton>(R.id.btnGrantPermissions).setOnClickListener {
            requestRequiredPermissions()
        }

        findViewById<MaterialButton>(R.id.btnBatteryUnrestricted).setOnClickListener {
            requestBatteryExemption()
        }

        switchForwardingEnabled.setOnCheckedChangeListener { _, isChecked ->
            BridgeConfig.setForwardingEnabled(this, isChecked)
            refreshSmsBridgeViews()
        }

        findViewById<MaterialButton>(R.id.btnTestForward).setOnClickListener {
            enqueueTestForward()
        }

        findViewById<MaterialButton>(R.id.btnTestTelegram).setOnClickListener {
            val token = BridgeConfig.getAuthToken(this)
            val baseUrl = BridgeConfig.DEFAULT_APP_URL
            lifecycleScope.launch {
                try {
                    val msg = ApiClient.testTelegram(baseUrl, token, sendTestPing = true)
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                } catch (ex: Exception) {
                    handleApiError(ex)
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnRotateApiKey).setOnClickListener {
            val ownerId = currentOwnerKey()
            val token = BridgeConfig.getAuthToken(this)
            val baseUrl = BridgeConfig.DEFAULT_APP_URL
            lifecycleScope.launch {
                try {
                    val updated = ApiClient.regenerateWebhookKey(baseUrl, token)
                    currentSettings = updated
                    BridgeConfig.saveWebhookConfig(
                        this@MainActivity,
                        "$baseUrl/api/webhook/sms",
                        updated.webhookApiKey
                    )
                    LocalDeviceStore.saveSettings(
                        context = this@MainActivity,
                        ownerId = ownerId,
                        settings = updated,
                        pendingSync = false,
                        statusMessage = LocalDeviceStore.getRulesSyncMeta(this@MainActivity, ownerId).statusMessage
                    )
                    renderSettingsViews()
                    refreshSmsBridgeViews()
                    Toast.makeText(
                        this@MainActivity,
                        "Rotated webhook key and synced to phone.",
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (ex: Exception) {
                    handleApiError(ex)
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnSignOut).setOnClickListener {
            BridgeConfig.clearSession(this)
            currentSettings = null
            currentStaff = emptyList()
            showAuthScreen()
        }
    }

    private fun showAuthError(msg: String) {
        txtAuthError.text = msg
        txtAuthError.visibility = View.VISIBLE
    }

    private fun showAuthScreen() {
        authContainer.visibility = View.VISIBLE
        mainContainer.visibility = View.GONE
        bottomTabBar.visibility = View.GONE
        btnHeaderRefresh.visibility = View.GONE
        txtHeaderSubtitle.text = "Native Bank SMS Bridge"
    }

    private fun showMainWorkspace() {
        authContainer.visibility = View.GONE
        mainContainer.visibility = View.VISIBLE
        bottomTabBar.visibility = if (keyboardOpen) View.GONE else View.VISIBLE
        btnHeaderRefresh.visibility = View.VISIBLE
        val shop = BridgeConfig.getShopName(this).ifEmpty { BridgeConfig.getUserEmail(this) }
        txtHeaderSubtitle.text =
            "$shop · ${if (hasReceiveSmsPermission()) "SMS Ready" else "SMS Permission Needed"}"
        switchToTab(activeTab)
        refreshSmsBridgeViews()
    }

    private fun switchToTab(tab: Tab) {
        activeTab = tab
        tabLive.visibility = if (tab == Tab.LIVE) View.VISIBLE else View.GONE
        tabStaff.visibility = if (tab == Tab.STAFF) View.VISIBLE else View.GONE
        tabRules.visibility = if (tab == Tab.RULES) View.VISIBLE else View.GONE
        tabSms.visibility = if (tab == Tab.SMS) View.VISIBLE else View.GONE

        val activeColor = ContextCompat.getColor(this, R.color.brand_teal)
        val inactiveColor = ContextCompat.getColor(this, R.color.text_slate_500)

        val tabMap = listOf(
            navTabLive to Tab.LIVE,
            navTabStaff to Tab.STAFF,
            navTabRules to Tab.RULES,
            navTabSms to Tab.SMS
        )
        for ((btn, t) in tabMap) {
            val isActive = t == tab
            btn.setTextColor(if (isActive) activeColor else inactiveColor)
            btn.setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
        }

        if (tab == Tab.SMS) {
            refreshSmsBridgeViews()
        }
    }

    private fun loadAllWorkspaceData() {
        val token = BridgeConfig.getAuthToken(this)
        val baseUrl = BridgeConfig.DEFAULT_APP_URL
        val ownerId = currentOwnerKey()
        if (token.isEmpty()) return

        // 1. Hydrate immediately from local device storage (works even offline)
        LocalDeviceStore.loadSettings(this, ownerId)?.let { localSettings ->
            currentSettings = localSettings
            renderSettingsViews()
        }
        if (LocalDeviceStore.hasSavedSalespeople(this, ownerId)) {
            currentStaff = LocalDeviceStore.loadSalespeople(this, ownerId)
            renderStaffList()
        }
        LocalDeviceStore.loadTransactions(this, ownerId)?.let { localTx ->
            renderTransactions(localTx)
        }

        // 2. Sync bidirectional with server & Google Sheets
        lifecycleScope.launch {
            try {
                val rulesMeta = LocalDeviceStore.getRulesSyncMeta(this@MainActivity, ownerId)
                val localSettings = LocalDeviceStore.loadSettings(this@MainActivity, ownerId)

                val syncedSettings: OwnerSettings = if (rulesMeta.pendingSync && localSettings != null) {
                    val wlArr = JSONArray()
                    localSettings.bankWhitelist.forEach { wlArr.put(it) }
                    val patch = JSONObject()
                        .put("bankWhitelist", wlArr)
                        .put("hideAccountBalance", localSettings.hideAccountBalance)
                        .put("ignoreDebitsAndOtps", localSettings.ignoreDebitsAndOtps)
                    val (updated, synced, msg) = ApiClient.updateSettings(baseUrl, token, patch)
                    LocalDeviceStore.saveSettings(
                        this@MainActivity,
                        ownerId,
                        updated,
                        pendingSync = !synced,
                        statusMessage = if (synced) "Saved on phone · Encrypted in Google Sheets" else (msg ?: "Saved locally"),
                        syncedAt = if (synced) nowIsoString() else null
                    )
                    updated
                } else {
                    val remote = ApiClient.fetchSettings(baseUrl, token)
                    LocalDeviceStore.saveSettings(
                        this@MainActivity,
                        ownerId,
                        remote,
                        pendingSync = false,
                        statusMessage = "Saved on phone · Synced with Google Sheets",
                        syncedAt = nowIsoString()
                    )
                    remote
                }

                currentSettings = syncedSettings
                BridgeConfig.saveWebhookConfig(
                    this@MainActivity,
                    "$baseUrl/api/webhook/sms",
                    syncedSettings.webhookApiKey
                )
                renderSettingsViews()
                refreshSmsBridgeViews()

                val hasLocalStaff = LocalDeviceStore.hasSavedSalespeople(this@MainActivity, ownerId)
                if (hasLocalStaff) {
                    val localStaff = LocalDeviceStore.loadSalespeople(this@MainActivity, ownerId)
                    val (syncedList, synced, sheetMsg) = ApiClient.syncSalespeople(baseUrl, token, localStaff)
                    currentStaff = syncedList
                    LocalDeviceStore.saveSalespeople(
                        this@MainActivity,
                        ownerId,
                        syncedList,
                        pendingSync = !synced,
                        statusMessage = if (synced) "Saved on phone · Synced to Google Sheets" else (sheetMsg ?: "Saved locally"),
                        syncedAt = if (synced) nowIsoString() else null
                    )
                } else {
                    val remoteStaff = ApiClient.fetchSalespeople(baseUrl, token)
                    currentStaff = remoteStaff
                    LocalDeviceStore.saveSalespeople(
                        this@MainActivity,
                        ownerId,
                        remoteStaff,
                        pendingSync = false,
                        statusMessage = "Loaded from Google Sheets · Saved on phone",
                        syncedAt = nowIsoString()
                    )
                }
                renderStaffList()

                val txPayload = ApiClient.fetchTransactions(baseUrl, token)
                LocalDeviceStore.saveTransactions(this@MainActivity, ownerId, txPayload)
                renderTransactions(txPayload)
            } catch (ex: Exception) {
                if (ex is ApiException && ex.statusCode == 401) {
                    handleApiError(ex)
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Offline mode: showing data saved on this phone.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun loadTransactionsOnly() {
        val token = BridgeConfig.getAuthToken(this)
        val baseUrl = BridgeConfig.DEFAULT_APP_URL
        val ownerId = currentOwnerKey()
        if (token.isEmpty()) return

        lifecycleScope.launch {
            try {
                val txPayload = ApiClient.fetchTransactions(baseUrl, token)
                LocalDeviceStore.saveTransactions(this@MainActivity, ownerId, txPayload)
                renderTransactions(txPayload)
            } catch (ex: Exception) {
                handleApiError(ex)
            }
        }
    }

    private fun renderTransactions(payload: TransactionsPayload) {
        val fmt = NumberFormat.getNumberInstance(Locale.US).apply {
            maximumFractionDigits = 2
        }
        txtSummaryAmount.text =
            "${fmt.format(payload.stats.totalVerifiedToday)} ETB (${payload.stats.verifiedCountToday})"
        txtSummaryCounts.text =
            "Sent: ${payload.stats.sentCount} · Ignored: ${payload.stats.ignoredCount} · Failed: ${payload.stats.failedCount}"
        txtSummaryStaff.text = if (payload.stats.activeStaffNames.isEmpty()) {
            "On-Duty: None assigned"
        } else {
            "On-Duty: ${payload.stats.activeStaffNames.joinToString(", ")}"
        }

        listTransactions.removeAllViews()
        if (payload.transactions.isEmpty()) {
            listTransactions.addView(makeEmptyCard("No incoming bank SMS transactions yet."))
            return
        }

        val token = BridgeConfig.getAuthToken(this)
        val baseUrl = BridgeConfig.DEFAULT_APP_URL
        val density = resources.displayMetrics.density
        val padH = (16 * density).toInt()
        val padV = (14 * density).toInt()

        for (tx in payload.transactions.take(40)) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_card_surface)
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * density).toInt() }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val title = TextView(this).apply {
                text = "${tx.bankName.ifEmpty { tx.bankSenderId }} · ${tx.amountFormatted}"
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.text_slate_900))
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val statusLabel = TextView(this).apply {
                text = tx.status
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                val statusColor = when (tx.status) {
                    "Sent" -> ContextCompat.getColor(context, R.color.status_green)
                    "Failed" -> ContextCompat.getColor(context, R.color.status_red)
                    else -> ContextCompat.getColor(context, R.color.text_slate_500)
                }
                setTextColor(statusColor)
            }

            topRow.addView(title)
            topRow.addView(statusLabel)

            val meta = TextView(this).apply {
                text = "From: ${tx.customerSender} · Ref: ${tx.referenceId}\nStaff: ${tx.assignedSalespersonName} · ${tx.source}\n${tx.statusReason}"
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.text_slate_600))
                setLineSpacing(0f, 1.25f)
                setPadding(0, (6 * density).toInt(), 0, 0)
            }

            card.addView(topRow)
            card.addView(meta)

            if (tx.status == "Failed" || tx.status == "Sent") {
                val resendBtn = MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = "Resend to Telegram"
                    textSize = 12f
                    cornerRadius = (8 * density).toInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (40 * density).toInt()
                    ).apply { topMargin = (8 * density).toInt() }
                    setOnClickListener {
                        isEnabled = false
                        lifecycleScope.launch {
                            try {
                                ApiClient.resendTransaction(baseUrl, token, tx.id)
                                Toast.makeText(
                                    this@MainActivity,
                                    "Resent to Telegram.",
                                    Toast.LENGTH_SHORT
                                ).show()
                                loadTransactionsOnly()
                            } catch (ex: Exception) {
                                handleApiError(ex)
                            } finally {
                                isEnabled = true
                            }
                        }
                    }
                }
                card.addView(resendBtn)
            }

            listTransactions.addView(card)
        }
    }

    private fun renderStaffList() {
        listStaff.removeAllViews()
        if (currentStaff.isEmpty()) {
            listStaff.addView(makeEmptyCard("No salespeople added yet. Add one above."))
            return
        }

        val density = resources.displayMetrics.density
        val padH = (16 * density).toInt()
        val padV = (14 * density).toInt()

        for (person in currentStaff) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_card_surface)
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * density).toInt() }
            }

            val nameView = TextView(this).apply {
                text = person.name
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.text_slate_900))
                setTypeface(null, Typeface.BOLD)
            }
            val detailView = TextView(this).apply {
                text = "Chat ID: ${person.telegramChatId}${if (person.phoneNote.isNotEmpty()) " · ${person.phoneNote}" else ""}"
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.text_slate_600))
                setPadding(0, (4 * density).toInt(), 0, (10 * density).toInt())
            }

            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            val dutySwitch = MaterialSwitch(this).apply {
                text = if (person.isOnDuty) "On-Duty" else "Off-Duty"
                isChecked = person.isOnDuty
                setTextColor(ContextCompat.getColor(context, R.color.text_slate_900))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, checked ->
                    val nextList = currentStaff.map {
                        if (it.id == person.id) it.copy(isOnDuty = checked) else it
                    }
                    persistStaffAndSync(nextList)
                }
            }

            val deleteBtn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.borderlessButtonStyle
            ).apply {
                text = "Delete"
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.status_red))
                setOnClickListener {
                    val remaining = currentStaff.filterNot { it.id == person.id }
                    persistStaffAndSync(remaining)
                }
            }

            actionsRow.addView(dutySwitch)
            actionsRow.addView(deleteBtn)
            card.addView(nameView)
            card.addView(detailView)
            card.addView(actionsRow)
            listStaff.addView(card)
        }
    }

    private fun renderSettingsViews() {
        val settings = currentSettings ?: return
        suppressSwitchCallbacks = true
        switchHideBalance.isChecked = settings.hideAccountBalance
        switchIgnoreDebits.isChecked = settings.ignoreDebitsAndOtps
        suppressSwitchCallbacks = false

        val density = resources.displayMetrics.density
        listWhitelist.removeAllViews()
        if (settings.bankWhitelist.isEmpty()) {
            listWhitelist.addView(makeEmptyNote("No sender IDs whitelisted yet."))
        } else {
            for (senderId in settings.bankWhitelist) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = ContextCompat.getDrawable(context, R.drawable.bg_soft_tint)
                    setPadding((12 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * density).toInt() }
                }
                val label = TextView(this).apply {
                    text = senderId
                    textSize = 13f
                    setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.text_slate_900))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val removeBtn = MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.borderlessButtonStyle
                ).apply {
                    text = "Remove"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(context, R.color.status_red))
                    setOnClickListener {
                        val remaining = settings.bankWhitelist.filterNot { it == senderId }
                        val arr = JSONArray()
                        remaining.forEach { arr.put(it) }
                        updateSettingsPatch(
                            patch = JSONObject().put("bankWhitelist", arr),
                            optimistic = settings.copy(bankWhitelist = remaining)
                        )
                    }
                }
                row.addView(label)
                row.addView(removeBtn)
                listWhitelist.addView(row)
            }
        }

        val maskedKey = if (settings.webhookApiKey.length > 8) {
            "••••${settings.webhookApiKey.takeLast(6)}"
        } else {
            "Configured"
        }
        val botInfo = if (settings.hasBotToken) {
            "@${settings.botUsername ?: "bot"} (${settings.botTokenMasked})"
        } else {
            "Not configured on server"
        }
        txtAccountConnectionInfo.text =
            "Shop: ${BridgeConfig.getShopName(this)}\n" +
                "Owner Email: ${BridgeConfig.getUserEmail(this)}\n" +
                "Webhook Key: $maskedKey\n" +
                "Shared Telegram Bot: $botInfo"
    }

    private fun refreshSmsBridgeViews() {
        val smsReady = hasReceiveSmsPermission() && hasReadSmsPermission()
        val configured = BridgeConfig.isConfigured(this)
        val batteryFree = isBatteryUnrestricted()

        switchForwardingEnabled.isChecked = BridgeConfig.isForwardingEnabled(this)

        txtPermissionDetails.text = buildString {
            appendLine("RECEIVE_SMS: ${if (hasReceiveSmsPermission()) "Granted" else "Missing (tap Grant SMS Permissions)"}")
            appendLine("READ_SMS: ${if (hasReadSmsPermission()) "Granted" else "Missing (tap Grant SMS Permissions)"}")
            appendLine("Notifications: ${if (hasNotificationPermission()) "Granted" else "Optional / Missing"}")
            appendLine("Background Battery: ${if (batteryFree) "Unrestricted" else "Restricted (tap Allow Background Run)"}")
            append("Webhook Linked: ${if (configured) "Active" else "Pending Sign-In"}")
        }

        val lastAt = BridgeConfig.getLastAt(this)
        txtLastForwardLog.text = if (lastAt.isEmpty()) {
            BridgeConfig.getLastStatus(this)
        } else {
            "${BridgeConfig.getLastStatus(this)}\nTime: $lastAt"
        }

        if (BridgeConfig.getAuthToken(this).isNotEmpty()) {
            val shop = BridgeConfig.getShopName(this).ifEmpty { BridgeConfig.getUserEmail(this) }
            txtHeaderSubtitle.text =
                "$shop · ${if (smsReady && configured) "SMS Active" else "Setup Needed"}"
        }
    }

    private fun handleApiError(ex: Exception) {
        if (ex is ApiException && ex.statusCode == 401) {
            BridgeConfig.clearSession(this)
            showAuthScreen()
            showAuthError("Session expired. Please sign in again.")
        } else {
            Toast.makeText(this, ex.message ?: "Network error", Toast.LENGTH_LONG).show()
        }
    }

    private fun makeEmptyNote(textValue: String): TextView = TextView(this).apply {
        text = textValue
        textSize = 13f
        setTextColor(ContextCompat.getColor(context, R.color.text_slate_500))
        setPadding(8, 16, 8, 16)
    }

    private fun makeEmptyCard(textValue: String): TextView {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            text = textValue
            textSize = 13f
            background = ContextCompat.getDrawable(context, R.drawable.bg_card_surface)
            setTextColor(ContextCompat.getColor(context, R.color.text_slate_500))
            setPadding((16 * density).toInt(), (18 * density).toInt(), (16 * density).toInt(), (18 * density).toInt())
        }
    }

    private fun hasReceiveSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasReadSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun isBatteryUnrestricted(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestRequiredPermissions() {
        val needed = mutableListOf(
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(needed.toTypedArray())
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        if (isBatteryUnrestricted()) {
            Toast.makeText(this, "Battery is already unrestricted.", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun enqueueTestForward() {
        if (!BridgeConfig.isConfigured(this)) {
            Toast.makeText(this, "Sign in first to link your webhook key.", Toast.LENGTH_SHORT).show()
            return
        }
        val now = nowIsoString()
        val input = Data.Builder()
            .putString(SmsForwardWorker.KEY_SENDER, "AndroidBridgeTest")
            .putString(
                SmsForwardWorker.KEY_MESSAGE,
                "Standalone Android SMS bridge test ($now)"
            )
            .putString(SmsForwardWorker.KEY_TIMESTAMP, now)
            .build()

        val request = OneTimeWorkRequestBuilder<SmsForwardWorker>()
            .setInputData(input)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
        WorkManager.getInstance(applicationContext).enqueue(request)
        Toast.makeText(this, "Queued test webhook from Android.", Toast.LENGTH_SHORT).show()
    }
}
