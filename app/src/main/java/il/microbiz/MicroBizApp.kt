package il.microbiz

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import il.microbiz.data.AppDatabase
import il.microbiz.data.Repository
import il.microbiz.ui.AppRoot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MicroBizApp : Application() {
    lateinit var repository: Repository
        private set
    lateinit var backup: BackupController
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val dbFile = getDatabasePath(AppDatabase.NAME)
        backup = BackupController(this, { repository }, scope, dbFile)
        repository = Repository(AppDatabase.build(this), filesDir, cacheDir, dbFile, onDataChanged = { backup.markDirty() })
    }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as MicroBizApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppRoot(app.repository, app.backup) }
    }

    /** כשהאפליקציה יוצאת לרקע: גיבוי אוטומטי אם היו שינויים או שעברו 24 שעות. */
    override fun onStop() {
        super.onStop()
        app.backup.autoIfNeeded()
    }
}
