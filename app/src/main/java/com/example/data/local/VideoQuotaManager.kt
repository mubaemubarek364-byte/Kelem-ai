package com.example.data.local

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VideoQuotaManager(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun remainingToday(): Int {
        resetIfNewDay()
        val used = prefs.getInt(KEY_USED_COUNT, 0)
        return (MAX_DAILY_VIDEOS - used).coerceAtLeast(0)
    }

    fun usedToday(): Int {
        resetIfNewDay()
        return prefs.getInt(KEY_USED_COUNT, 0).coerceIn(0, MAX_DAILY_VIDEOS)
    }

    fun canGenerate(): Boolean = remainingToday() > 0

    fun recordSuccessfulGeneration(): Int {
        resetIfNewDay()
        val next = (prefs.getInt(KEY_USED_COUNT, 0) + 1).coerceAtMost(MAX_DAILY_VIDEOS)
        prefs.edit().putInt(KEY_USED_COUNT, next).apply()
        return (MAX_DAILY_VIDEOS - next).coerceAtLeast(0)
    }

    fun getHfToken(): String? =
        prefs.getString(KEY_HF_TOKEN, null)?.takeIf { it.isNotBlank() }

    fun saveHfToken(token: String?) {
        val clean = token?.trim().orEmpty()
        prefs.edit().apply {
            if (clean.isEmpty()) remove(KEY_HF_TOKEN) else putString(KEY_HF_TOKEN, clean)
        }.apply()
    }

    fun getPollinationsKey(): String? =
        prefs.getString(KEY_POLLINATIONS_KEY, null)?.takeIf { it.isNotBlank() }

    fun savePollinationsKey(key: String?) {
        val clean = key?.trim().orEmpty()
        prefs.edit().apply {
            if (clean.isEmpty()) remove(KEY_POLLINATIONS_KEY) else putString(KEY_POLLINATIONS_KEY, clean)
        }.apply()
    }

    private fun resetIfNewDay() {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val savedDate = prefs.getString(KEY_QUOTA_DATE, "")
        if (savedDate != today) {
            prefs.edit()
                .putString(KEY_QUOTA_DATE, today)
                .putInt(KEY_USED_COUNT, 0)
                .apply()
        }
    }

    companion object {
        const val MAX_DAILY_VIDEOS = 4
        const val MAX_VIDEO_DURATION_SECONDS = 10
        private const val PREFS_NAME = "qelem_video_quota_prefs"
        private const val KEY_QUOTA_DATE = "quota_date"
        private const val KEY_USED_COUNT = "used_count"
        private const val KEY_HF_TOKEN = "hf_token"
        private const val KEY_POLLINATIONS_KEY = "pollinations_key"
    }
}
