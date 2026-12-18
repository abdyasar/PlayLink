package com.abdyasar.playlink

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Build
import android.content.ContentValues
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class InstalledApp(
    val label: String,
    val packageName: String,
    val icon: Bitmap?,
    val isSystem: Boolean,
    val firstInstall: Long,
    val lastUpdate: Long,
    val installedVersion: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PlayLinkScreen() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayLinkScreen() {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("Alfabetik") }
    var menuExpanded by remember { mutableStateOf(false) }
    var hideNotOnPlayStore by remember { mutableStateOf(false) }
    var checkingPlayStore by remember { mutableStateOf(false) }
    var rescanRequest by remember { mutableIntStateOf(0) }
    var handledRescanRequest by remember { mutableIntStateOf(0) }
    val playStorePrefs = remember { context.getSharedPreferences("play_store_cache", android.content.Context.MODE_PRIVATE) }
    var playStoreStatus by remember {
        mutableStateOf<Map<String, Boolean?>>(playStorePrefs.all.mapNotNull { (key, value) ->
            when (value) {
                is Boolean -> key to value
                "listed" -> key to true
                "not_listed" -> key to false
                "unknown" -> key to null
                else -> null
            }
        }.toMap())
    }

    LaunchedEffect(Unit) {
        val pm = context.packageManager
        apps = pm.getInstalledApplications(0).mapNotNull { info ->
            try {
                val label = pm.getApplicationLabel(info).toString()
                val drawable = pm.getApplicationIcon(info)
                val bitmap = Bitmap.createBitmap(
                    drawable.intrinsicWidth.coerceAtLeast(1),
                    drawable.intrinsicHeight.coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                val pi = pm.getPackageInfo(info.packageName, 0)
                InstalledApp(
                    label, info.packageName, bitmap,
                    (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                        (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                    pi.firstInstallTime, pi.lastUpdateTime, pi.versionName ?: "?"
                )
            } catch (_: Exception) { null }
        }
        loading = false
    }

    val visibleApps = remember(apps, selectedTab, query, sort, hideNotOnPlayStore, playStoreStatus) {
        val filtered = apps.filter {
            it.isSystem == (selectedTab == 0) &&
                (it.label.contains(query, true) || it.packageName.contains(query, true)) &&
                !(hideNotOnPlayStore && playStoreStatus[it.packageName] == false)
        }
        when (sort) {
            "Son güncellenen" -> filtered.sortedByDescending { it.lastUpdate }
            "Son yüklenen" -> filtered.sortedByDescending { it.firstInstall }
            else -> filtered.sortedBy { it.label.lowercase() }
        }
    }

    LaunchedEffect(hideNotOnPlayStore, selectedTab, apps, rescanRequest) {
        if (hideNotOnPlayStore) {
            checkingPlayStore = true
            val forceRescan = rescanRequest != handledRescanRequest
            handledRescanRequest = rescanRequest
            val selectedApps = apps.filter {
                it.isSystem == (selectedTab == 0) &&
                    (forceRescan || !playStoreStatus.containsKey(it.packageName))
            }
            for (app in selectedApps) {
                val result = withContext(Dispatchers.IO) {
                    checkPlayStoreListing(app.packageName)
                }
                val cachedValue = when (result) {
                    true -> "listed"
                    false -> "not_listed"
                    null -> "unknown"
                }
                playStorePrefs.edit().putString(app.packageName, cachedValue).apply()
                playStoreStatus = playStoreStatus + (app.packageName to result)
            }
            checkingPlayStore = false
        } else {
            checkingPlayStore = false
        }
    }

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text("PlayLink", style = MaterialTheme.typography.headlineSmall) })
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                Button(
                    onClick = {
                        val updatesIntent = Intent(
                            Intent.ACTION_VIEW,
                            android.net.Uri.parse("market://my-apps")
                        ).setPackage("com.android.vending")
                        try {
                            context.startActivity(updatesIntent)
                        } catch (_: Exception) {
                            val playStoreIntent = context.packageManager
                                .getLaunchIntentForPackage("com.android.vending")
                            if (playStoreIntent != null) {
                                context.startActivity(playStoreIntent)
                            } else {
                                val webIntent = Intent(
                                    Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://play.google.com/store/apps")
                                )
                                context.startActivity(webIntent)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Play Store'da Güncellemeleri Kontrol Et")
                }
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Uygulama ara") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                Spacer(Modifier.height(12.dp))
                TabRow(selectedTabIndex = selectedTab) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Sistem") })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Kullanıcı") })
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = hideNotOnPlayStore,
                        onCheckedChange = { hideNotOnPlayStore = it }
                    )
                    Column(Modifier.weight(1f)) {
                        Text("Play Store'da olmayanları gizle", style = MaterialTheme.typography.bodyMedium)
                        if (checkingPlayStore) {
                            Text("Uygulamalar kontrol ediliyor…", style = MaterialTheme.typography.labelSmall)
                        } else {
                            Text("Kontrol sonuçları cihazda saklanır.", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    TextButton(
                        onClick = { rescanRequest++ },
                        enabled = hideNotOnPlayStore && !checkingPlayStore
                    ) { Text("Yeniden Tara") }
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("${visibleApps.size} uygulama", style = MaterialTheme.typography.labelLarge)
                    Box {
                        TextButton(onClick = { menuExpanded = true }) { Text("Sırala: $sort") }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            listOf("Alfabetik", "Son güncellenen", "Son yüklenen").forEach {
                                DropdownMenuItem(text = { Text(it) }, onClick = {
                                    sort = it
                                    menuExpanded = false
                                })
                            }
                        }
                    }
                }
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    visibleApps.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Uygulama bulunamadı.")
                    }
                    else -> LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 20.dp)
                    ) {
                        items(visibleApps, key = { it.packageName }) { app ->
                            AppRow(
                                app = app,
                                onSettingsClick = {
                                    val settingsIntent = Intent(
                                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.parse("package:${app.packageName}")
                                    )
                                    context.startActivity(settingsIntent)
                                },
                                onStoreClick = {
                                    val market = Intent(Intent.ACTION_VIEW,
                                        android.net.Uri.parse("market://details?id=${app.packageName}"))
                                    try {
                                        context.startActivity(market)
                                    } catch (_: Exception) {
                                        val web = Intent(Intent.ACTION_VIEW,
                                            android.net.Uri.parse("https://play.google.com/store/apps/details?id=${app.packageName}"))
                                        context.startActivity(web)
                                    }
                                },
                                onBackupClick = {
                                    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
                                        val message = withContext(Dispatchers.IO) {
                                            exportInstalledApp(context, app.packageName, app.label)
                                        }
                                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRow(
    app: InstalledApp,
    onSettingsClick: () -> Unit,
    onStoreClick: () -> Unit,
    onBackupClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (app.icon != null) {
                Image(
                    bitmap = app.icon.asImageBitmap(),
                    contentDescription = "Uygulama ayarlarını aç",
                    modifier = Modifier
                        .size(44.dp)
                        .clickable(onClick = onSettingsClick)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(app.label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(app.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Text("Yüklü sürüm: ${app.installedVersion}", style = MaterialTheme.typography.labelSmall)
                Text("Yüklenme: ${DateFormat.getDateInstance().format(Date(app.firstInstall))}",
                    style = MaterialTheme.typography.labelSmall)
                Text("Güncelleme: ${DateFormat.getDateInstance().format(Date(app.lastUpdate))}",
                    style = MaterialTheme.typography.labelSmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = onStoreClick) { Text("Play Store", fontSize = 12.sp) }
                TextButton(onClick = onBackupClick) { Text("APK Kaydet", fontSize = 12.sp) }
            }
        }
    }
}


/**
 * Returns true when a Play Store listing is detected, false when the page
 * clearly indicates that the listing does not exist, and null when the
 * response is inconclusive (those apps remain visible).
 */
private fun checkPlayStoreListing(packageName: String): Boolean? {
    val connection = try {
        (URL("https://play.google.com/store/apps/details?id=${URLEncoder.encode(packageName, "UTF-8")}&hl=tr&gl=TR")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 7000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/130.0.0.0 Mobile Safari/537.36")
            setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en;q=0.8")
        }
    } catch (_: Exception) {
        return null
    }

    return try {
        val code = connection.responseCode
        if (code == 404 || code == 410) return false
        if (code !in 200..299) return null
        val html = connection.inputStream.bufferedReader().use { it.readText().take(1500000) }
        val notFoundMarkers = listOf(
            "We're sorry, the requested URL was not found",
            "İstenen URL bu sunucuda bulunamadı",
            "Item not found",
            "Uygulama bulunamadı"
        )
        if (notFoundMarkers.any { html.contains(it, ignoreCase = true) }) return false
        val hasListingMetadata =
            html.contains("og:title", ignoreCase = true) ||
            html.contains("application-name", ignoreCase = true) ||
            html.contains(packageName, ignoreCase = true)
        if (hasListingMetadata) true else null
    } catch (_: Exception) {
        null
    } finally {
        connection.disconnect()
    }
}


private fun exportInstalledApp(context: android.content.Context, packageName: String, appLabel: String): String {
    return try {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        val baseApk = File(info.sourceDir)
        val splitApks = info.splitSourceDirs?.map { File(it) } ?: emptyList()
        val safeName = appLabel.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { packageName }
        val isSplit = splitApks.isNotEmpty()
        val fileName = if (isSplit) safeName + ".apks" else safeName + ".apk"
        val mime = if (isSplit) "application/zip" else "application/vnd.android.package-archive"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/PlayLink")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return "Dosya oluşturulamadı."
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    if (isSplit) {
                        ZipOutputStream(output).use { zip ->
                            (listOf(baseApk) + splitApks).forEach { file ->
                                zip.putNextEntry(ZipEntry(file.name))
                                FileInputStream(file).use { it.copyTo(zip) }
                                zip.closeEntry()
                            }
                        }
                    } else FileInputStream(baseApk).use { it.copyTo(output) }
                } ?: return "Dosya yazılamadı."
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                "Kaydedildi: Download/PlayLink/" + fileName
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val dir = File(context.getExternalFilesDir(null), "PlayLink")
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, fileName)
            target.outputStream().use { output ->
                if (isSplit) ZipOutputStream(output).use { zip ->
                    (listOf(baseApk) + splitApks).forEach { file ->
                        zip.putNextEntry(ZipEntry(file.name))
                        FileInputStream(file).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                } else FileInputStream(baseApk).use { it.copyTo(output) }
            }
            "Kaydedildi: " + target.absolutePath
        }
    } catch (e: Exception) { "APK kaydedilemedi: " + (e.message ?: "Bilinmeyen hata") }
}
