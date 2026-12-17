package app.linklens.android.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linklens.android.BuildConfig
import app.linklens.android.R
import app.linklens.android.StreamController
import app.linklens.android.ads.Ads
import app.linklens.android.ui.ListRow
import app.linklens.android.ui.SectionCard

@Composable
fun SettingsScreen(activity: Activity, onBack: () -> Unit) {
    val prefs = StreamController.prefs
    var keepOn by remember { mutableStateOf(prefs.keepScreenOn) }
    var autoRe by remember { mutableStateOf(prefs.autoReconnect) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), tint = MaterialTheme.colorScheme.onBackground) }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            SectionCard {
                ListRow(Icons.Rounded.LightMode, stringResource(R.string.keep_screen_on)) {
                    Switch(keepOn, { keepOn = it; prefs.keepScreenOn = it })
                }
                ListRow(Icons.Rounded.Sync, stringResource(R.string.auto_reconnect)) {
                    Switch(autoRe, { autoRe = it; prefs.autoReconnect = it })
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    ListRow(Icons.Rounded.Language, stringResource(R.string.language), onClick = {
                        activity.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${activity.packageName}")))
                    })
                }
                ListRow(Icons.Rounded.DeleteSweep, stringResource(R.string.forget_pcs), onClick = { prefs.recent = emptyList() })
            }
            Spacer(Modifier.height(12.dp))
            SectionCard {
                ListRow(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.get_pc_app), BuildConfig.DOWNLOAD_URL, onClick = {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.DOWNLOAD_URL)))
                })
                if (Ads.privacyOptionsRequired) {
                    ListRow(Icons.Rounded.PrivacyTip, stringResource(R.string.privacy_options), onClick = { Ads.showPrivacyOptions(activity) })
                }
                ListRow(Icons.Rounded.Info, stringResource(R.string.about), stringResource(R.string.version, BuildConfig.VERSION_NAME))
            }
        }
    }
}
