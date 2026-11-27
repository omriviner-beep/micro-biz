package il.microbiz.ui

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import il.microbiz.AppLock
import il.microbiz.MainActivity

/** מסך נעילה אטום. בקשת האימות נפתחת מיד, ואפשר לנסות שוב בכפתור. */
@Composable
fun LockScreen(onUnlock: () -> Unit) {
    LaunchedEffect(Unit) { onUnlock() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Micro-Biz נעול", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("כדי לפתוח, יש לאמת עם טביעת אצבע או קוד הנעילה של הטלפון", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onUnlock) { Text("פתיחה") }
        }
    }
}

/** הגדרת הנעילה במסך "עוד". */
@Composable
fun SecuritySection(lock: AppLock?) {
    if (lock == null) return
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(lock.enabled) }
    var error by remember { mutableStateOf<String?>(null) }
    Section("אבטחה") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("נעילה בטביעת אצבע או בקוד הטלפון", Modifier.weight(1f))
            Switch(enabled, { on ->
                error = null
                val can = BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
                if (on && can != BiometricManager.BIOMETRIC_SUCCESS) {
                    error = "כדי להפעיל נעילה צריך קודם להגדיר נעילת מסך (קוד, תבנית או טביעת אצבע) בהגדרות הטלפון."
                    return@Switch
                }
                lock.setEnabled(on); enabled = on
                (context as? MainActivity)?.applySecureFlag(on)
            })
        }
        Note("האפליקציה ננעלת כשפותחים אותה, ושוב אחרי דקה ברקע. כשהנעילה פעילה, התוכן לא מוצג במסך האפליקציות האחרונות ולא ניתן לצלם מסך.")
        error?.let { Banner(it) }
    }
}
