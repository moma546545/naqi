package com.naqistudio.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naqistudio.app.BuildConfig
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.MasterTarget
import com.naqistudio.app.data.AppAccent
import com.naqistudio.app.data.AppLanguage
import com.naqistudio.app.data.AppSettings
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudKeepMode
import com.naqistudio.app.ml.cloud.CloudOutputFormat
import com.naqistudio.app.ml.cloud.CloudPreset
import com.naqistudio.app.ml.cloud.CloudQuality
import com.naqistudio.app.ml.offline.OfflineAccelMode
import com.naqistudio.app.ml.offline.OfflineModelCatalog
import com.naqistudio.app.ui.NaqiViewModel
import com.naqistudio.app.ui.theme.GapCrimson
import com.naqistudio.app.ui.theme.GlassSheet
import com.naqistudio.app.ui.theme.GlassSoft
import com.naqistudio.app.ui.theme.GlassStroke
import com.naqistudio.app.ui.theme.InkMuted
import com.naqistudio.app.ui.theme.InkPrimary
import com.naqistudio.app.ui.theme.LedIndicator
import com.naqistudio.app.ui.theme.LocalAppStrings
import com.naqistudio.app.ui.theme.LocalNaqiAccent
import com.naqistudio.app.ui.theme.LocalNaqiAmoled
import com.naqistudio.app.ui.theme.LocalNaqiGlow
import com.naqistudio.app.ui.theme.LocalNaqiStageBg
import com.naqistudio.app.ui.theme.MonoReadoutBrightStyle
import com.naqistudio.app.ui.theme.MonoReadoutStyle
import com.naqistudio.app.ui.theme.StageBlack
import com.naqistudio.app.ui.theme.StemDrums
import com.naqistudio.app.ui.theme.StemVocals

@Composable
fun SettingsScreen(
    vm: NaqiViewModel,
    onBack: () -> Unit,
    onScanQr: () -> Unit
) {
    val s = LocalAppStrings.current
    val accent = LocalNaqiAccent.current
    val glow = LocalNaqiGlow.current
    val stageBg = LocalNaqiStageBg.current
    val amoled = LocalNaqiAmoled.current

    val settings = vm.appSettings
    val cfg = vm.cloudConfig
    var url by remember(cfg.serverUrl) { mutableStateOf(cfg.serverUrl) }
    var token by remember(cfg.apiToken) { mutableStateOf(cfg.apiToken) }
    val isPlainHttp = url.trim().startsWith("http://", ignoreCase = true)
    val totalProjectsBytes = vm.projectSizes.values.sum()

    Box(modifier = Modifier.fillMaxSize().background(stageBg)) {
        if (!amoled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = 0.28f), Color.Transparent),
                        center = Offset(size.width * 0.5f, 0f),
                        radius = size.width * 1.05f
                    )
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(GlassSoft)
                        .border(1.dp, GlassStroke, CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (s.isEn) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = InkPrimary
                    )
                }
                Text(s.settingsTitle, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp))
                Spacer(Modifier.weight(1f))
                Text("v${BuildConfig.VERSION_NAME}", style = MonoReadoutStyle.copy(color = accent))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 1. Language & Appearance
                SettingsCard(title = s.secAppearance, icon = Icons.Outlined.Palette, accent = accent) {
                    Text(s.langLabel, style = MaterialTheme.typography.bodySmall)
                    Row(
                        modifier = Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(14.dp)).background(GlassSoft).padding(3.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            val sel = settings.language == lang
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (sel) InkPrimary else Color.Transparent)
                                    .clickable { vm.updateAppSettings(settings.copy(languageId = lang.id)) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (s.isEn) lang.labelEn else lang.labelAr,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (sel) StageBlack else InkMuted,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(2.dp))
                    Text(s.accentLabel, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        AppAccent.entries.forEach { a ->
                            val sel = settings.accent == a
                            val col = Color(a.primaryHex)
                            Surface(
                                onClick = { vm.updateAppSettings(settings.copy(accentId = a.id)) },
                                modifier = Modifier.weight(1f),
                                color = if (sel) col.copy(alpha = 0.22f) else GlassSoft,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, if (sel) col else GlassStroke)
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.size(18.dp).clip(CircleShape).background(col),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (sel) Icon(Icons.Outlined.Check, null, tint = StageBlack, modifier = Modifier.size(12.dp))
                                    }
                                    Text(if (s.isEn) a.labelEn else a.labelAr, style = MaterialTheme.typography.labelMedium, color = if (sel) InkPrimary else InkMuted, maxLines = 1)
                                }
                            }
                        }
                    }

                    SettingsToggleRow(s.amoledLabel, s.amoledHint, settings.amoledBlack, accent) {
                        vm.updateAppSettings(settings.copy(amoledBlack = it))
                    }
                    SettingsToggleRow(s.compactLabel, s.compactHint, settings.compactLibrary, accent) {
                        vm.updateAppSettings(settings.copy(compactLibrary = it))
                    }
                    SettingsToggleRow(s.hapticsLabel, null, settings.hapticsEnabled, accent) {
                        vm.updateAppSettings(settings.copy(hapticsEnabled = it))
                    }
                }

                // 2. Cloud Server & QR Pairing
                SettingsCard(title = s.secServer, icon = Icons.Outlined.Cloud, accent = accent) {
                    Button(
                        onClick = onScanQr,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)
                    ) {
                        Icon(Icons.Outlined.QrCodeScanner, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(s.scanQrBtn, fontWeight = FontWeight.Bold)
                    }
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; vm.updateCloudConfig(cfg.copy(serverUrl = it, apiToken = token)) },
                        label = { Text("Server URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (isPlainHttp) {
                        Text(
                            if (s.isEn) "Android 9+ blocks public http:// URLs — use https://." else "Android 9+ يمنع روابط http:// العامة — استخدم https://.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StemDrums
                        )
                    }
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it; vm.updateCloudConfig(cfg.copy(serverUrl = url, apiToken = it)) },
                        label = { Text("API Token") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = vm::testCloudHealth,
                            enabled = !vm.isTestingHealth,
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, GlassStroke)
                        ) {
                            if (vm.isTestingHealth) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = InkPrimary)
                            else Text(s.testBtn, color = InkPrimary)
                        }
                        Button(
                            onClick = { vm.updateCloudConfig(cfg.copy(serverUrl = url, apiToken = token)) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = StageBlack)
                        ) { Text(s.saveBtn, fontWeight = FontWeight.Bold) }
                    }
                    vm.cloudTestMessage?.let { msg ->
                        val ok = msg.startsWith("متصل") || msg.startsWith("Connected")
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            LedIndicator(active = true, activeColor = if (ok) StemVocals else GapCrimson)
                            Text(msg, style = MaterialTheme.typography.bodySmall, color = if (ok) StemVocals else GapCrimson)
                        }
                    }
                }

                // 3. Separation Defaults
                SettingsCard(title = s.secDefaults, icon = Icons.Outlined.Tune, accent = accent) {
                    Text(s.defaultPreset, style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CloudPreset.entries) { p ->
                            val sel = cfg.selectedPresetId == p.id
                            Surface(
                                onClick = { vm.updateCloudConfig(cfg.copy(selectedPresetId = p.id)) },
                                color = if (sel) accent else GlassSoft,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    p.displayLabel(s.isEn),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (sel) StageBlack else InkMuted,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    Text(s.defaultModel, style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CloudConfig.supportedModels) { m ->
                            val sel = cfg.selectedModelId == m.id
                            Surface(
                                onClick = { vm.updateCloudConfig(cfg.copy(selectedModelId = m.id)) },
                                color = if (sel) InkPrimary else GlassSoft,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(m.label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }

                    Text(s.defaultFormat, style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CloudOutputFormat.entries) { fmt ->
                            val sel = cfg.selectedOutputFormatId == fmt.id
                            Surface(
                                onClick = { vm.updateCloudConfig(cfg.copy(selectedOutputFormatId = fmt.id)) },
                                color = if (sel) InkPrimary else GlassSoft,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(fmt.label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), style = MonoReadoutBrightStyle, color = if (sel) StageBlack else InkPrimary)
                            }
                        }
                    }

                    Text(s.defaultQuality, style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(14.dp)).background(GlassSoft).padding(3.dp)) {
                        CloudQuality.entries.forEach { q ->
                            val sel = cfg.selectedQualityId == q.id
                            Box(
                                modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(if (sel) accent else Color.Transparent).clickable { vm.updateCloudConfig(cfg.copy(selectedQualityId = q.id)) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(q.displayLabel(s.isEn), style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }

                    SettingsToggleRow(s.dereverbDefault, null, cfg.applyDereverb, accent) {
                        vm.updateCloudConfig(cfg.copy(applyDereverb = it))
                    }

                    Text(if (s.isEn) "Keep stems" else "الاحتفاظ بالمسارات", style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(14.dp)).background(GlassSoft).padding(3.dp)) {
                        CloudKeepMode.entries.forEach { km ->
                            val sel = cfg.selectedKeepModeId == km.id
                            Box(
                                modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(if (sel) accent else Color.Transparent).clickable { vm.updateCloudConfig(cfg.copy(selectedKeepModeId = km.id)) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    km.displayLabel(s.isEn),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (sel) StageBlack else InkMuted,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    SettingsToggleRow(
                        if (s.isEn) "Auto-save to Music/NaqiStudio" else "حفظ تلقائي في Music/NaqiStudio",
                        if (s.isEn) "Saves single & batch results directly when done" else "يحفظ كل الأغاني تلقائياً في مجلد Music مع إشعار",
                        cfg.autoSaveToDevice,
                        accent
                    ) {
                        vm.updateCloudConfig(cfg.copy(autoSaveToDevice = it))
                    }
                }

                // 4. Offline Engine & On-Device Models
                SettingsCard(
                    title = if (s.isEn) "Offline Engine & Models" else "الفصل الأوفلاين والموديلات",
                    icon = Icons.Outlined.Storage,
                    accent = accent
                ) {
                    val oCfg = vm.offlineConfig
                    Text(
                        if (s.isEn) "Runs 100% locally via ONNX Runtime ARM64 (XNNPACK). Models are downloaded once."
                        else "يعمل على الجهاز 100% بدون نت (ONNX Runtime ARM64 + XNNPACK). الموديل يتحمل مرة واحدة فقط.",
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted
                    )
                    OfflineModelCatalog.models.forEach { om ->
                        val ready = om.id in vm.offlineDownloadedIds
                        val isDl = vm.offlineDownloadModelId == om.id
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(GlassSoft)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(om.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(om.displayDesc(s.isEn), style = MaterialTheme.typography.bodySmall, color = InkMuted)
                                }
                                when {
                                    isDl -> TextButton(onClick = vm::cancelOfflineModelDownload) {
                                        Text(if (s.isEn) "Cancel" else "إلغاء", color = GapCrimson)
                                    }
                                    ready -> TextButton(onClick = { vm.deleteOfflineModel(om) }) {
                                        Text(if (s.isEn) "Delete" else "حذف", color = StemDrums)
                                    }
                                    else -> TextButton(onClick = { vm.downloadOfflineModel(om) }) {
                                        Text(if (s.isEn) "Download" else "تحميل", color = accent, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            if (isDl) {
                                LinearProgressIndicator(
                                    progress = { vm.offlineDownloadProgress.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                                    color = StemVocals,
                                    trackColor = Color.White.copy(alpha = 0.1f)
                                )
                                vm.offlineDownloadStatus?.let { st -> Text(st, style = MonoReadoutStyle) }
                            }
                        }
                    }

                    Text(if (s.isEn) "Hardware acceleration" else "تسريع المعالج", style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(12.dp)).background(GlassSoft).padding(3.dp)) {
                        OfflineAccelMode.entries.forEach { am ->
                            val sel = oCfg.accelModeId == am.id
                            Box(
                                modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(if (sel) accent else Color.Transparent).clickable { vm.updateOfflineConfig(oCfg.copy(accelModeId = am.id)) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(am.displayLabel(s.isEn), style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                            }
                        }
                    }

                    Text(if (s.isEn) "CPU threads (${oCfg.resolvedThreads()} active)" else "أنوية المعالج (${oCfg.resolvedThreads()} نشطة)", style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(12.dp)).background(GlassSoft).padding(3.dp)) {
                        listOf(0 to (if (s.isEn) "Auto" else "تلقائي"), 2 to "2", 4 to "4", 6 to "6").forEach { (tc, lbl) ->
                            val sel = oCfg.cpuThreads == tc
                            Box(
                                modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(if (sel) InkPrimary else Color.Transparent).clickable { vm.updateOfflineConfig(oCfg.copy(cpuThreads = tc)) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(lbl, style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }

                    if (vm.offlineModelsBytes > 0L) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (s.isEn) "Downloaded models" else "مساحة الموديلات", style = MaterialTheme.typography.bodySmall)
                            Text(AudioGainUtils.formatSizeMb(vm.offlineModelsBytes), style = MonoReadoutBrightStyle)
                        }
                    }
                }

                // 5. Studio & Playback Defaults
                SettingsCard(title = s.secStudio, icon = Icons.Outlined.VolumeUp, accent = accent) {
                    SettingsToggleRow(s.skipGapsDefault, null, vm.skipGapsLive, accent) {
                        if (it != vm.skipGapsLive) vm.toggleSkipGapsLive()
                    }
                    SettingsToggleRow(s.autoDuckDefault, null, vm.autoDuckEnabled, accent) {
                        vm.toggleAutoDuck(it)
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(MasterTarget.entries) { t ->
                            val sel = vm.masterTarget == t
                            Surface(
                                onClick = { vm.updateMasterTarget(t) },
                                color = if (sel) StemVocals else GlassSoft,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    t.displayLabel(s.isEn),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (sel) StageBlack else InkMuted,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                // 5. Storage & Cache
                SettingsCard(title = s.secStorage, icon = Icons.Outlined.Storage, accent = accent) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(s.projectsSizeLabel, style = MaterialTheme.typography.bodyMedium)
                        Text(AudioGainUtils.formatSizeMb(totalProjectsBytes), style = MonoReadoutBrightStyle)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(s.cacheSizeLabel, style = MaterialTheme.typography.bodyMedium)
                            Text(vm.cacheMessage ?: AudioGainUtils.formatSizeMb(vm.cacheSizeBytes), style = MonoReadoutStyle)
                        }
                        TextButton(onClick = vm::clearAppCache) {
                            Icon(Icons.Outlined.CleaningServices, null, modifier = Modifier.size(16.dp), tint = StemDrums)
                            Spacer(Modifier.width(4.dp))
                            Text(s.clearCacheBtn, color = StemDrums, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // 6. Updates & About
                SettingsCard(title = s.secUpdates, icon = Icons.Outlined.SystemUpdate, accent = accent) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("${s.appName} v${BuildConfig.VERSION_NAME} (#${BuildConfig.CI_BUILD_NUMBER})", style = MaterialTheme.typography.titleMedium)
                            Text(
                                vm.updateStatusText ?: BuildConfig.GITHUB_REPO,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (vm.availableUpdate != null) StemVocals else InkMuted
                            )
                        }
                        if (vm.availableUpdate != null) {
                            Button(
                                onClick = vm::installAvailableUpdate,
                                enabled = !vm.isDownloadingUpdate,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = StemVocals, contentColor = StageBlack)
                            ) { Text(if (vm.isDownloadingUpdate) s.downloading else s.updateNow, fontWeight = FontWeight.Bold) }
                        } else {
                            OutlinedButton(
                                onClick = { vm.checkForAppUpdate(silent = false) },
                                enabled = !vm.isCheckingUpdate,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
                            ) { Text(if (vm.isCheckingUpdate) s.checking else s.checkUpdates, color = accent) }
                        }
                    }
                    if (vm.isDownloadingUpdate) {
                        LinearProgressIndicator(
                            progress = { vm.updateDownloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                            color = StemVocals,
                            trackColor = Color.White.copy(alpha = 0.1f)
                        )
                    }
                    Text(s.aboutFooter, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(GlassSheet.copy(alpha = 0.85f))
            .border(1.dp, GlassStroke, RoundedCornerShape(22.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) { Icon(icon, null, tint = accent, modifier = Modifier.size(17.dp)) }
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        content()
    }
}

@Composable
private fun SettingsToggleRow(
    label: String,
    hint: String?,
    checked: Boolean,
    accent: Color,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (!hint.isNullOrBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = InkPrimary, checkedTrackColor = accent)
        )
    }
}
