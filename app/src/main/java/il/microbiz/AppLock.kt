package il.microbiz

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * נעילת האפליקציה: ננעלת בהפעלה, ושוב אם הייתה ברקע יותר מ-[timeoutMs].
 * כך אפשר לעבור לרגע לוואטסאפ כדי לשלוח חשבונית בלי לפתוח מחדש.
 */
class AppLock(private val prefs: LockPrefs, private val timeoutMs: Long = 60_000) {
    private val _locked = MutableStateFlow(prefs.enabled)
    val locked: StateFlow<Boolean> = _locked
    private var backgroundAt: Long? = null

    val enabled get() = prefs.enabled

    fun setEnabled(on: Boolean) {
        prefs.enabled = on
        if (!on) _locked.value = false
    }

    fun onStop(now: Long) { backgroundAt = now }

    fun onStart(now: Long) {
        if (!prefs.enabled) { _locked.value = false; return }
        val away = backgroundAt?.let { now - it }
        if (away == null || away >= timeoutMs) _locked.value = true
    }

    fun unlock() { _locked.value = false }
}

interface LockPrefs { var enabled: Boolean }

class SharedLockPrefs(context: Context) : LockPrefs {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    override var enabled: Boolean
        get() = prefs.getBoolean("lockEnabled", false)
        set(v) { prefs.edit().putBoolean("lockEnabled", v).apply() }
}
