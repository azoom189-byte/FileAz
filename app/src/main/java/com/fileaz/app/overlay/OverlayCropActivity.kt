package com.fileaz.app.overlay

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.fileaz.app.engine.FileEngine
import com.fileaz.app.engine.SharedFileStore
import com.fileaz.app.ui.FileAzTheme
import com.fileaz.app.ui.InteractiveCropDialog
import kotlinx.coroutines.launch

class OverlayCropActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val img = SharedFileStore.selectedFiles.firstOrNull { it.isImage }
        if (img == null) {
            Toast.makeText(this, "اختر صورة لقصها", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            FileAzTheme {
                InteractiveCropDialog(
                    file = img,
                    onDismiss = {
                        FloatingWheelService.sendAction(this, FloatingWheelService.ACTION_EXPAND)
                        finish()
                    },
                    onConfirmCrop = { l, t, r, b ->
                        lifecycleScope.launch {
                            try {
                                val res = FileEngine.cropImageNormalized(
                                    this@OverlayCropActivity, img, l, t, r, b
                                ) {}
                                SharedFileStore.recordResult(res)
                                Toast.makeText(this@OverlayCropActivity, res.summary, Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(this@OverlayCropActivity, e.message ?: "خطأ في القص", Toast.LENGTH_LONG).show()
                            } finally {
                                FloatingWheelService.sendAction(this@OverlayCropActivity, FloatingWheelService.ACTION_EXPAND)
                                finish()
                            }
                        }
                    }
                )
            }
        }
    }
}
