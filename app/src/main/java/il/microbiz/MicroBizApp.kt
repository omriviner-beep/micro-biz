package il.microbiz

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import il.microbiz.data.AppDatabase
import il.microbiz.data.Repository
import il.microbiz.ui.AppRoot

class MicroBizApp : Application() {
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        val db = AppDatabase.build(this)
        repository = Repository(db, filesDir, cacheDir, getDatabasePath(AppDatabase.NAME))
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as MicroBizApp).repository
        setContent { AppRoot(repo) }
    }
}
