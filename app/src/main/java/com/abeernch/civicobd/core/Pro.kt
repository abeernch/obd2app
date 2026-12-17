package com.abeernch.civicobd.core

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Who has Pro, and why: the owner's copy (it holds the owner's private key), a phone unlocked with a code,
 * or the first 7 days after installing. Kept in its own preferences file, so backups never carry it: a code
 * belongs to one phone and the owner key must not travel in a backup file.
 */
object Pro {

    const val TRIAL_DAYS = 7
    private const val DAY_MS = 86_400_000L

    /** Free users see this many days of drives in Trips and Stats. */
    const val FREE_HISTORY_DAYS = 30
    /** Free users can keep this many maintenance diary entries. */
    const val FREE_DIARY_ENTRIES = 5

    enum class Why { Owner, Code, Trial, None }

    /** Read by the screens: they redraw when it changes. */
    var why by mutableStateOf(Why.None)
        private set
    var trialDaysLeft by mutableStateOf(0)
        private set

    val active: Boolean get() = why != Why.None
    val owner: Boolean get() = why == Why.Owner

    private fun prefs(context: Context) = context.getSharedPreferences("pro", Context.MODE_PRIVATE)

    /** This phone's ID for codes: Android's ID for this app on this phone, which survives reinstalls. */
    @SuppressLint("HardwareIds")
    fun phoneId(context: Context): String {
        // Test builds only: a fixed ID, so the walkthrough can enter a code made for it in advance.
        if (com.abeernch.civicobd.BuildConfig.TEST_HOOKS) prefs(context).getString("test_phone_id", null)?.let { return License.normalId(it) }
        return License.normalId(Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "0")
    }

    /** Test builds only: fixes the phone ID. */
    fun testPhoneId(context: Context, id: String) {
        if (com.abeernch.civicobd.BuildConfig.TEST_HOOKS) prefs(context).edit().putString("test_phone_id", id).commit()
    }

    /** Works out the current state. The trial clock starts the first time the app runs. */
    fun refresh(context: Context, now: Long = System.currentTimeMillis()) {
        val p = prefs(context)
        if (!p.contains("trial_start")) p.edit().putLong("trial_start", now).apply()
        val start = p.getLong("trial_start", now)
        val left = start + TRIAL_DAYS * DAY_MS - now
        trialDaysLeft = if (left > 0) ((left + DAY_MS - 1) / DAY_MS).toInt() else 0
        why = when {
            ownerKey(context) != null -> Why.Owner
            com.abeernch.civicobd.BuildConfig.TEST_HOOKS && p.getString("forced", null) == "pro" -> Why.Code
            p.getString("code", null)?.let { License.verify(phoneId(context), it) } == true -> Why.Code
            left > 0 -> Why.Trial
            else -> Why.None
        }
    }

    /** Saves the code if it unlocks this phone. */
    fun enterCode(context: Context, code: String): Boolean {
        val ok = License.verify(phoneId(context), code)
        if (ok) prefs(context).edit().putString("code", code.filter { it.isLetterOrDigit() }.uppercase()).apply()
        refresh(context)
        return ok
    }

    /** Takes the owner key file's text. Saved only if it is the owner's key. */
    fun importOwnerKey(context: Context, text: String): Boolean {
        val b64 = text.lines().filterNot { it.startsWith("#") || it.startsWith("-----") }.joinToString("").trim()
        val ok = try { License.isOwnerKey(License.privateKey(b64)) } catch (e: Exception) { false }
        if (ok) prefs(context).edit().putString("owner_key", b64).apply()
        refresh(context)
        return ok
    }

    private fun ownerKey(context: Context) = prefs(context).getString("owner_key", null)?.let {
        try { License.privateKey(it) } catch (e: Exception) { null }
    }

    /** The owner's copy only: the unlock code for another phone. */
    fun issue(context: Context, phoneId: String): String? =
        ownerKey(context)?.let { License.codeFor(it, phoneId) }

    /** Test builds only: puts the app in a given state ("free" = trial over, no code; "trial"; "pro"). */
    fun force(context: Context, state: String) {
        val p = prefs(context).edit().remove("code").remove("owner_key").remove("forced")
        val now = System.currentTimeMillis()
        when (state) {
            "free" -> p.putLong("trial_start", now - (TRIAL_DAYS + 1) * DAY_MS)
            "trial" -> p.putLong("trial_start", now - 2 * DAY_MS)
            "pro" -> p.putLong("trial_start", now - (TRIAL_DAYS + 1) * DAY_MS).putString("forced", "pro")
        }
        p.commit()
        refresh(context)
    }
}
