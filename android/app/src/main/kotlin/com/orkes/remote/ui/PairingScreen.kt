package com.orkes.remote.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.orkes.remote.viewmodels.PairingState
import com.orkes.remote.viewmodels.PairingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingScreen(model: PairingViewModel, onClose: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pair a Desktop") },
                actions = { TextButton(onClick = onClose) { Text("Cancel") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val current = state) {
                PairingState.Scanning -> Camera(onCode = model::onScanned)
                PairingState.Connecting -> Empty(title = "Connecting…", text = "") { CircularProgressIndicator() }
                is PairingState.AwaitingApproval -> Empty(
                    title = "Allow This Phone",
                    text = "Choose Allow in Orkes on ${current.desktop}.",
                ) { CircularProgressIndicator() }
                is PairingState.Paired -> Empty(
                    title = "Paired",
                    text = "${current.desktop} is paired with this phone.",
                ) { Button(onClick = onClose) { Text("Done") } }
                is PairingState.Failed -> Empty(title = "Not Paired", text = current.message) {
                    TextButton(onClick = model::scanAgain) { Text("Scan Again") }
                }
            }
        }
    }
}

@Composable
private fun Camera(onCode: (String) -> Unit) {
    val context = LocalContext.current
    var allowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        asked = true
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    when {
        allowed -> Box(Modifier.fillMaxSize()) {
            QrScanner(onCode = onCode, modifier = Modifier.fillMaxSize())
            Surface(
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 3.dp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            ) {
                Text("Scan the QR code Orkes shows in Orchestrator Settings.", modifier = Modifier.padding(16.dp))
            }
        }
        asked -> Empty(title = "Camera Not Allowed", text = "Allow Orkes to use the camera in Settings to scan a desktop's code.")
        else -> Unit
    }
}
