package com.voxentra.core.storage

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.voxentra.core.language.PhoneParse
import com.voxentra.core.language.PhoneParser
import com.voxentra.core.model.ContactDirectory
import com.voxentra.core.model.ContactMatch
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Opt-in, on-device contact lookup (spec §8). Queried only when the user enabled it in Settings
 * AND granted READ_CONTACTS. Nothing is cached or uploaded. Only Kenyan mobile numbers are returned.
 */
@Singleton
class AndroidContactDirectory @Inject constructor(
    @ApplicationContext private val context: Context,
) : ContactDirectory {

    /** Mirrors the user's Settings toggle; kept in sync by the assistant coordinator. */
    @Volatile var userEnabled: Boolean = false

    val permissionGranted: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    override val isEnabled: Boolean get() = userEnabled && permissionGranted

    override suspend fun find(spokenName: String): List<ContactMatch> = withContext(Dispatchers.IO) {
        if (!isEnabled) return@withContext emptyList()
        val q = spokenName.trim()
        if (q.length < 2) return@withContext emptyList()
        val out = mutableListOf<Pair<ContactMatch, Int>>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} LIKE ?", arrayOf("%${q.replace("%", "")}%"), null,
        )?.use { c ->
            while (c.moveToNext() && out.size < 50) {
                val name = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                val p = PhoneParser.normalize(num.filter { it.isDigit() || it == '+' }) as? PhoneParse.Valid ?: continue
                val score = NameMatch.score(q, name)
                if (score > 0) out += ContactMatch(name, p.phone) to score
            }
        }
        val best = out.maxOfOrNull { it.second } ?: return@withContext emptyList()
        out.filter { it.second == best }.map { it.first }.distinctBy { it.phone }
    }
}

/** Deterministic name matching: whole-word matches beat prefix matches; never fuzzy beyond that. */
object NameMatch {
    fun score(spoken: String, display: String): Int {
        val s = spoken.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        val d = display.lowercase().split(Regex("[\\s.,-]+")).filter { it.isNotBlank() }
        if (s.isEmpty()) return 0
        if (s == d) return 100
        val whole = s.count { it in d }
        if (whole == s.size) return 50 + whole
        if (s.all { w -> d.any { it.startsWith(w) && w.length >= 3 } }) return 10
        return 0
    }
}
