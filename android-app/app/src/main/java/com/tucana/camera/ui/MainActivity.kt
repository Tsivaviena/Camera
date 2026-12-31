package com.tucana.camera.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.tucana.camera.core.CameraMode
import com.tucana.camera.core.TucanaCameraController
import com.tucana.camera.core.TucanaLogger

class MainActivity : ComponentActivity() {

    private lateinit var controller: TucanaCameraController
    private var hasCameraPermission by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasCameraPermission = grants[Manifest.permission.CAMERA] == true
        TucanaLogger.info("PERMS", "Permission result", grants.entries.joinToString { "${it.key.substringAfterLast('.')}=${it.value}" })
        if (hasCameraPermission) {
            controller.startThread()
            controller.openCameraForCurrentState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TucanaLogger.installCrashHandler(applicationContext)
        TucanaLogger.info("LIFECYCLE", "MainActivity onCreate")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controller = TucanaCameraController(applicationContext)

        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCameraPermission) {
            controller.startThread()
        } else {
            requestCameraPermissions()
        }

        setContent {
            TucanaTheme {
                if (hasCameraPermission) {
                    val state by controller.state.collectAsState()
                    CameraScreen(state = state, controller = controller)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(TucanaColors.Bg)
                            .padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Autorisation caméra requise",
                            color = TucanaColors.TextPrimary,
                            fontSize = 18.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "TucanaCam a besoin de l'accès caméra et micro pour fonctionner.",
                            color = TucanaColors.TextSecondary,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = ::requestCameraPermissions,
                            colors = ButtonDefaults.buttonColors(containerColor = TucanaColors.Brass)
                        ) {
                            Text("Autoriser", color = TucanaColors.Bg)
                        }
                    }
                }
            }
        }
    }

    private fun requestCameraPermissions() {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        )
    }

    override fun onResume() {
        super.onResume()
        TucanaLogger.info("LIFECYCLE", "MainActivity onResume")
        if (hasCameraPermission) {
            controller.startThread()
            controller.openCameraForCurrentState()
        }
    }

    override fun onPause() {
        TucanaLogger.info("LIFECYCLE", "MainActivity onPause")
        if (::controller.isInitialized) {
            controller.onPause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        TucanaLogger.info("LIFECYCLE", "MainActivity onDestroy")
        if (::controller.isInitialized) {
            controller.shutdown()
        }
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (hasCameraPermission && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (controller.state.value.mode == CameraMode.VIDEO) {
                controller.toggleVideoRecording()
            } else {
                controller.capturePhoto()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}
