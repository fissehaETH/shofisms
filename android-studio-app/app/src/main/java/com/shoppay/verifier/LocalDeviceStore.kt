package com.shoppay.verifier

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class LocalSyncMeta(
    val pendingSync: Boolean,
    val lastSyncedAt: String,
    val statusMessage: String
)

object LocalDeviceStore {

    private const val PREFS_NAME = "shoppay_local_device_db"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun scopedKey(ownerId: String, suffix: String): String {
        val safeOwner = ownerId.trim().ifEmpty { "default" }
        return "owner_${safeOwner}_$suffix"
    }

    // -------------------------------------------------------------------------
    // Salespeople (Local Storage + Pending Google Sheets Sync)
    // -------------------------------------------------------------------------
    fun hasSavedSalespeople(context: Context, ownerId: String): Boolean =
        prefs(context).contains(scopedKey(ownerId, "salespeople"))

    fun loadSalespeople(context: Context, ownerId: String): List<SalespersonItem> {
        val raw = prefs(context).getString(scopedKey(ownerId, "salespeople"), null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<SalespersonItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    SalespersonItem(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        phoneNote = o.optString("phoneNote"),
                        telegramChatId = o.optString("telegramChatId"),
                        isOnDuty = o.optBoolean("isOnDuty", false),
                        createdAt = o.optString("createdAt")
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveSalespeople(
        context: Context,
        ownerId: String,
        list: List<SalespersonItem>,
        pendingSync: Boolean,
        statusMessage: String,
        syncedAt: String? = null
    ) {
        val arr = JSONArray()
        for (sp in list) {
            arr.put(
                JSONObject()
                    .put("id", sp.id)
                    .put("name", sp.name)
                    .put("phoneNote", sp.phoneNote)
                    .put("telegramChatId", sp.telegramChatId)
                    .put("isOnDuty", sp.isOnDuty)
                    .put("createdAt", sp.createdAt)
            )
        }
        val editor = prefs(context).edit()
            .putString(scopedKey(ownerId, "salespeople"), arr.toString())
            .putBoolean(scopedKey(ownerId, "staff_pending"), pendingSync)
            .putString(scopedKey(ownerId, "staff_status"), statusMessage)
        if (syncedAt != null) {
            editor.putString(scopedKey(ownerId, "staff_synced_at"), syncedAt)
        }
        editor.apply()
    }

    fun getStaffSyncMeta(context: Context, ownerId: String): LocalSyncMeta = LocalSyncMeta(
        pendingSync = prefs(context).getBoolean(scopedKey(ownerId, "staff_pending"), false),
        lastSyncedAt = prefs(context).getString(scopedKey(ownerId, "staff_synced_at"), "") ?: "",
        statusMessage = prefs(context).getString(
            scopedKey(ownerId, "staff_status"),
            "Stored locally on this device"
        ) ?: "Stored locally on this device"
    )

    // -------------------------------------------------------------------------
    // Settings & Bank Whitelist (Local Storage + Pending Google Sheets Sync)
    // -------------------------------------------------------------------------
    fun loadSettings(context: Context, ownerId: String): OwnerSettings? {
        val raw = prefs(context).getString(scopedKey(ownerId, "settings"), null) ?: return null
        return try {
            val s = JSONObject(raw)
            val wlArr = s.optJSONArray("bankWhitelist") ?: JSONArray()
            val wl = ArrayList<String>(wlArr.length())
            for (i in 0 until wlArr.length()) {
                val item = wlArr.optString(i).trim()
                if (item.isNotEmpty()) wl.add(item)
            }
            OwnerSettings(
                bankWhitelist = wl,
                hideAccountBalance = s.optBoolean("hideAccountBalance", false),
                ignoreDebitsAndOtps = s.optBoolean("ignoreDebitsAndOtps", false),
                webhookApiKey = s.optString("webhookApiKey", ""),
                hasBotToken = s.optBoolean("hasBotToken", false),
                botTokenMasked = s.optString("botTokenMasked", ""),
                botUsername = s.optString("botUsername", "").takeIf { it.isNotBlank() },
                botTokenLockedByEnv = s.optBoolean("botTokenLockedByEnv", false)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun saveSettings(
        context: Context,
        ownerId: String,
        settings: OwnerSettings,
        pendingSync: Boolean,
        statusMessage: String,
        syncedAt: String? = null
    ) {
        val wlArr = JSONArray()
        settings.bankWhitelist.forEach { wlArr.put(it) }
        val json = JSONObject()
            .put("bankWhitelist", wlArr)
            .put("hideAccountBalance", settings.hideAccountBalance)
            .put("ignoreDebitsAndOtps", settings.ignoreDebitsAndOtps)
            .put("webhookApiKey", settings.webhookApiKey)
            .put("hasBotToken", settings.hasBotToken)
            .put("botTokenMasked", settings.botTokenMasked)
            .put("botUsername", settings.botUsername ?: "")
            .put("botTokenLockedByEnv", settings.botTokenLockedByEnv)

        val editor = prefs(context).edit()
            .putString(scopedKey(ownerId, "settings"), json.toString())
            .putBoolean(scopedKey(ownerId, "rules_pending"), pendingSync)
            .putString(scopedKey(ownerId, "rules_status"), statusMessage)
        if (syncedAt != null) {
            editor.putString(scopedKey(ownerId, "rules_synced_at"), syncedAt)
        }
        editor.apply()
    }

    fun getRulesSyncMeta(context: Context, ownerId: String): LocalSyncMeta = LocalSyncMeta(
        pendingSync = prefs(context).getBoolean(scopedKey(ownerId, "rules_pending"), false),
        lastSyncedAt = prefs(context).getString(scopedKey(ownerId, "rules_synced_at"), "") ?: "",
        statusMessage = prefs(context).getString(
            scopedKey(ownerId, "rules_status"),
            "Stored locally on this device"
        ) ?: "Stored locally on this device"
    )

    // -------------------------------------------------------------------------
    // Transactions Cache (Local Offline Viewing)
    // -------------------------------------------------------------------------
    fun loadTransactions(context: Context, ownerId: String): TransactionsPayload? {
        val raw = prefs(context).getString(scopedKey(ownerId, "transactions"), null) ?: return null
        return try {
            val root = JSONObject(raw)
            val txArr = root.optJSONArray("transactions") ?: JSONArray()
            val list = ArrayList<TransactionItem>(txArr.length())
            for (i in 0 until txArr.length()) {
                val t = txArr.getJSONObject(i)
                list.add(
                    TransactionItem(
                        id = t.getString("id"),
                        bankSenderId = t.optString("bankSenderId", ""),
                        bankName = t.optString("bankName", ""),
                        amountFormatted = t.optString("amountFormatted", "—"),
                        customerSender = t.optString("customerSender", "—"),
                        referenceId = t.optString("referenceId", "—"),
                        status = t.optString("status", ""),
                        statusReason = t.optString("statusReason", ""),
                        assignedSalespersonName = t.optString("assignedSalespersonName", "Unassigned"),
                        source = t.optString("source", ""),
                        timestamp = t.optString("timestamp", "")
                    )
                )
            }
            val s = root.getJSONObject("stats")
            val staffArr = s.optJSONArray("activeStaffNames") ?: JSONArray()
            val names = ArrayList<String>(staffArr.length())
            for (i in 0 until staffArr.length()) {
                names.add(staffArr.getString(i))
            }
            TransactionsPayload(
                transactions = list,
                stats = DashboardStats(
                    totalVerifiedToday = s.optDouble("totalVerifiedToday", 0.0),
                    verifiedCountToday = s.optInt("verifiedCountToday", 0),
                    sentCount = s.optInt("sentCount", 0),
                    ignoredCount = s.optInt("ignoredCount", 0),
                    failedCount = s.optInt("failedCount", 0),
                    activeStaffNames = names
                )
            )
        } catch (_: Exception) {
            null
        }
    }

    fun saveTransactions(context: Context, ownerId: String, payload: TransactionsPayload) {
        val txArr = JSONArray()
        for (tx in payload.transactions.take(60)) {
            txArr.put(
                JSONObject()
                    .put("id", tx.id)
                    .put("bankSenderId", tx.bankSenderId)
                    .put("bankName", tx.bankName)
                    .put("amountFormatted", tx.amountFormatted)
                    .put("customerSender", tx.customerSender)
                    .put("referenceId", tx.referenceId)
                    .put("status", tx.status)
                    .put("statusReason", tx.statusReason)
                    .put("assignedSalespersonName", tx.assignedSalespersonName)
                    .put("source", tx.source)
                    .put("timestamp", tx.timestamp)
            )
        }
        val namesArr = JSONArray()
        payload.stats.activeStaffNames.forEach { namesArr.put(it) }
        val statsObj = JSONObject()
            .put("totalVerifiedToday", payload.stats.totalVerifiedToday)
            .put("verifiedCountToday", payload.stats.verifiedCountToday)
            .put("sentCount", payload.stats.sentCount)
            .put("ignoredCount", payload.stats.ignoredCount)
            .put("failedCount", payload.stats.failedCount)
            .put("activeStaffNames", namesArr)

        val root = JSONObject()
            .put("transactions", txArr)
            .put("stats", statsObj)

        prefs(context).edit()
            .putString(scopedKey(ownerId, "transactions"), root.toString())
            .apply()
    }
}
