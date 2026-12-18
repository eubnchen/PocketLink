package com.pocketlink.host.ui

import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** Only fill the form. The user must be able to check the destination before connecting. */
@Composable
fun WorkerConfigImport(onImport: (String, String) -> Unit) {
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }

    fun importConfig(text: String) {
        val config = WorkerConfigPayload.parse(text)
        if (config == null) {
            error = if (text.trimStart().startsWith("pocketlink://pair")) {
                "这是给 iPhone 扫的设备配对码。请使用部署信令服务时生成的配置码。"
            } else {
                "未识别到 PocketLink 配置。请扫描 Worker 配置码，或粘贴完整的配置链接。"
            }
            return
        }
        error = null
        onImport(config.url, config.passcode)
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        if (result.originalIntent?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true) {
            error = "请在系统设置中允许 PocketLink 使用相机，或点「粘贴配置」。"
        } else {
            result.contents?.let { importConfig(it) }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    error = null
                    scanner.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("请对准 PocketLink 的 Worker 配置码")
                            .setBeepEnabled(false)
                            .setBarcodeImageEnabled(false)
                            .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false)
                    )
                },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                Text(" 扫码导入")
            }
            TextButton(onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                if (text.isNullOrBlank()) {
                    error = "请先复制 PocketLink 配置链接，再点「粘贴配置」。"
                } else {
                    importConfig(text.toString())
                }
            }) {
                Text("粘贴配置")
            }
        }
        Text(
            text = error ?: "自动填入网址和访问口令，核对后再继续。",
            style = MaterialTheme.typography.bodySmall,
            color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
        )
    }
}
