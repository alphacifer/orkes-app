package com.orkes.remote.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orkes.remote.push.Push
import com.orkes.remote.store.PhoneIdentity
import com.orkes.remote.store.SecretDesktopStore
import com.orkes.remote.store.SecretFile
import com.orkes.remote.tunnel.OkHttpSocketOpener
import com.orkes.remote.tunnel.RemoteClient
import com.orkes.remote.viewmodels.DesktopsViewModel

class MainActivity : ComponentActivity() {
    private val opened = mutableStateOf<Pair<String, String>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Push.start(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        open(intent)
        val client = RemoteClient(
            OkHttpSocketOpener(),
            PhoneIdentity.load(SecretFile(this, "identity")),
            deviceName(),
            pushToken = Push::token,
        )
        val store = SecretDesktopStore(SecretFile(this, "desktops"))
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                DesktopsScreen(
                    model = viewModel { DesktopsViewModel(client, store) },
                    link = client,
                    opened = opened.value,
                    onOpened = { opened.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent?) {
        val desktop = intent?.getStringExtra(Push.DESKTOP) ?: return
        val chat = intent.getStringExtra(Push.CHAT) ?: return
        opened.value = desktop to chat
    }

    private fun deviceName(): String = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL
}
