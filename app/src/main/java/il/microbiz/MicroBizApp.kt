package il.microbiz

import android.app.Application
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import il.microbiz.data.AppDatabase
import il.microbiz.data.Repository
import il.microbiz.ui.AppRoot
import il.microbiz.ui.LockScreen
import il.microbiz.ui.MicroBizTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MicroBizApp : Application() {
    lateinit var repository: Repository
        private set
    lateinit var backup: BackupController
        private set
    lateinit var lock: AppLock
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val dbFile = getDatabasePath(AppDatabase.NAME)
        backup = BackupController(this, { repository }, scope, dbFile)
        repository = Repository(AppDatabase.build(this), filesDir, cacheDir, dbFile, onDataChanged = { backup.markDirty() })
        lock = AppLock(SharedLockPrefs(this))
    }
}

class MainActivity : FragmentActivity() {
    private val app get() = application as MicroBizApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applySecureFlag(app.lock.enabled)
        setContent {
            val locked by app.lock.locked.collectAsState()
            Box {
                AppRoot(app.repository, app.backup, app.lock)
                if (locked) MicroBizTheme { LockScreen(onUnlock = ::authenticate) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.lock.onStart(System.currentTimeMillis())
    }

    /** כשהאפליקציה יוצאת לרקע: גיבוי אוטומטי אם היו שינויים או שעברו 24 שעות. */
    override fun onStop() {
        super.onStop()
        app.lock.onStop(System.currentTimeMillis())
        app.backup.autoIfNeeded()
    }

    /** כשהנעילה פעילה, תוכן האפליקציה לא מוצג במסך האפליקציות האחרונות. */
    fun applySecureFlag(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** טביעת אצבע, זיהוי פנים או קוד/תבנית הנעילה של הטלפון. */
    fun authenticate() {
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = app.lock.unlock()
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Micro-Biz נעול")
                .setSubtitle("אימות כדי לפתוח את הספרים")
                .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
                .build(),
        )
    }
}
