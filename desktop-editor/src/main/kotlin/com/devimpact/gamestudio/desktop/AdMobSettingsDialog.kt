package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Properties

private data class AdMobEditorSettings(
    val enabled: Boolean = false, val testMode: Boolean = true, val appId: String = "",
    val bannerEnabled: Boolean = false, val bannerId: String = "",
    val interstitialEnabled: Boolean = false, val interstitialId: String = "",
    val rewardedEnabled: Boolean = false, val rewardedId: String = "",
    val rewardedInterstitialEnabled: Boolean = false, val rewardedInterstitialId: String = "",
    val nativeEnabled: Boolean = false, val nativeId: String = "",
    val appOpenEnabled: Boolean = false, val appOpenId: String = "",
    val iosEnabled: Boolean = false, val iosAppId: String = "",
    val iosBannerEnabled: Boolean = false, val iosBannerId: String = "",
    val iosInterstitialEnabled: Boolean = false, val iosInterstitialId: String = "",
    val iosRewardedEnabled: Boolean = false, val iosRewardedId: String = "",
    val iosRewardedInterstitialEnabled: Boolean = false, val iosRewardedInterstitialId: String = "",
    val iosAppOpenEnabled: Boolean = false, val iosAppOpenId: String = "",
    val iosNativeEnabled: Boolean = false, val iosNativeId: String = ""
)

private object AdMobEditorSettingsStore {
    fun load(project: File?): AdMobEditorSettings {
        val file = project?.let { File(it, ".devimpact/settings.properties") }
        val p = Properties()
        if (file?.isFile == true) file.inputStream().use(p::load)
        fun b(k: String, d: Boolean = false) = p.getProperty(k, d.toString()).toBoolean()
        fun s(k: String) = p.getProperty(k, "")
        return AdMobEditorSettings(
            b("admob.enabled"), b("admob.testMode", true), s("admob.appId"),
            b("admob.banner.enabled"), s("admob.banner.unitId"),
            b("admob.interstitial.enabled"), s("admob.interstitial.unitId"),
            b("admob.rewarded.enabled"), s("admob.rewarded.unitId"),
            b("admob.rewardedInterstitial.enabled"), s("admob.rewardedInterstitial.unitId"),
            b("admob.native.enabled"), s("admob.native.unitId"),
            b("admob.appOpen.enabled"), s("admob.appOpen.unitId"),
            b("admob.ios.enabled"), s("admob.ios.appId"),
            b("admob.ios.banner.enabled"), s("admob.ios.banner.unitId"),
            b("admob.ios.interstitial.enabled"), s("admob.ios.interstitial.unitId"),
            b("admob.ios.rewarded.enabled"), s("admob.ios.rewarded.unitId"),
            b("admob.ios.rewardedInterstitial.enabled"), s("admob.ios.rewardedInterstitial.unitId"),
            b("admob.ios.appOpen.enabled"), s("admob.ios.appOpen.unitId"),
            b("admob.ios.native.enabled"), s("admob.ios.native.unitId")
        )
    }

    fun save(project: File, value: AdMobEditorSettings) {
        val file = File(project, ".devimpact/settings.properties")
        val p = Properties()
        if (file.isFile) file.inputStream().use(p::load)
        p.setProperty("admob.enabled", value.enabled.toString())
        p.setProperty("admob.testMode", value.testMode.toString())
        p.setProperty("admob.appId", value.appId.trim())
        p.setProperty("admob.banner.enabled", value.bannerEnabled.toString()); p.setProperty("admob.banner.unitId", value.bannerId.trim())
        p.setProperty("admob.interstitial.enabled", value.interstitialEnabled.toString()); p.setProperty("admob.interstitial.unitId", value.interstitialId.trim())
        p.setProperty("admob.rewarded.enabled", value.rewardedEnabled.toString()); p.setProperty("admob.rewarded.unitId", value.rewardedId.trim())
        p.setProperty("admob.rewardedInterstitial.enabled", value.rewardedInterstitialEnabled.toString()); p.setProperty("admob.rewardedInterstitial.unitId", value.rewardedInterstitialId.trim())
        p.setProperty("admob.native.enabled", value.nativeEnabled.toString()); p.setProperty("admob.native.unitId", value.nativeId.trim())
        p.setProperty("admob.appOpen.enabled", value.appOpenEnabled.toString()); p.setProperty("admob.appOpen.unitId", value.appOpenId.trim())
        p.setProperty("admob.ios.enabled", value.iosEnabled.toString()); p.setProperty("admob.ios.appId", value.iosAppId.trim())
        p.setProperty("admob.ios.banner.enabled", value.iosBannerEnabled.toString()); p.setProperty("admob.ios.banner.unitId", value.iosBannerId.trim())
        p.setProperty("admob.ios.interstitial.enabled", value.iosInterstitialEnabled.toString()); p.setProperty("admob.ios.interstitial.unitId", value.iosInterstitialId.trim())
        p.setProperty("admob.ios.rewarded.enabled", value.iosRewardedEnabled.toString()); p.setProperty("admob.ios.rewarded.unitId", value.iosRewardedId.trim())
        p.setProperty("admob.ios.rewardedInterstitial.enabled", value.iosRewardedInterstitialEnabled.toString()); p.setProperty("admob.ios.rewardedInterstitial.unitId", value.iosRewardedInterstitialId.trim())
        p.setProperty("admob.ios.appOpen.enabled", value.iosAppOpenEnabled.toString()); p.setProperty("admob.ios.appOpen.unitId", value.iosAppOpenId.trim())
        p.setProperty("admob.ios.native.enabled", value.iosNativeEnabled.toString()); p.setProperty("admob.ios.native.unitId", value.iosNativeId.trim())
        require(file.parentFile.exists() || file.parentFile.mkdirs()) { "Could not create project settings folder." }
        p.store(file.outputStream(), "GPlatform AdMob configuration")
    }
}

@Composable
internal fun AdMobSettingsDialog(projectDirectory: File?, onDismiss: () -> Unit, onSaved: (String) -> Unit) {
    var settings by remember(projectDirectory) { mutableStateOf(AdMobEditorSettingsStore.load(projectDirectory)) }
    var error by remember { mutableStateOf<String?>(null) }
    fun update(block: (AdMobEditorSettings) -> AdMobEditorSettings) { settings = block(settings) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AdMob settings") },
        text = {
            Column(Modifier.widthIn(min = 560.dp, max = 760.dp).heightIn(max = 620.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Configure Android and iOS AdMob separately for this game project. Both platforms are disabled by default.")
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(settings.enabled, { update { s -> s.copy(enabled = it) } }); Text("Enable AdMob integration")
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(settings.testMode, { update { s -> s.copy(testMode = it) } }); Text("Test mode — use Google's official test ad unit IDs")
                }
                OutlinedTextField(settings.appId, { update { s -> s.copy(appId = it) } }, Modifier.fillMaxWidth(), label = { Text("AdMob App ID") }, placeholder = { Text("ca-app-pub-...~...") }, singleLine = true)
                HorizontalDivider()
                @Composable fun adRow(label: String, enabled: Boolean, id: String, onEnabled: (Boolean) -> Unit, onId: (String) -> Unit) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(enabled, onEnabled); Text(label, modifier = Modifier.width(190.dp))
                        OutlinedTextField(id, onId, Modifier.weight(1f), label = { Text("Ad unit ID") }, singleLine = true)
                    }
                }
                adRow("Banner / adaptive banner", settings.bannerEnabled, settings.bannerId, { v -> update { it.copy(bannerEnabled = v) } }, { v -> update { it.copy(bannerId = v) } })
                adRow("Interstitial", settings.interstitialEnabled, settings.interstitialId, { v -> update { it.copy(interstitialEnabled = v) } }, { v -> update { it.copy(interstitialId = v) } })
                adRow("Rewarded", settings.rewardedEnabled, settings.rewardedId, { v -> update { it.copy(rewardedEnabled = v) } }, { v -> update { it.copy(rewardedId = v) } })
                adRow("Rewarded interstitial", settings.rewardedInterstitialEnabled, settings.rewardedInterstitialId, { v -> update { it.copy(rewardedInterstitialEnabled = v) } }, { v -> update { it.copy(rewardedInterstitialId = v) } })
                adRow("Native", settings.nativeEnabled, settings.nativeId, { v -> update { it.copy(nativeEnabled = v) } }, { v -> update { it.copy(nativeId = v) } })
                adRow("App open", settings.appOpenEnabled, settings.appOpenId, { v -> update { it.copy(appOpenEnabled = v) } }, { v -> update { it.copy(appOpenId = v) } })
                HorizontalDivider()
                Text("iOS — native Google Mobile Ads SDK + UMP", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(settings.iosEnabled, { update { s -> s.copy(iosEnabled = it) } }); Text("Enable AdMob on iOS")
                }
                OutlinedTextField(settings.iosAppId, { update { s -> s.copy(iosAppId = it) } }, Modifier.fillMaxWidth(), label = { Text("iOS AdMob App ID") }, placeholder = { Text("ca-app-pub-...~...") }, singleLine = true)
                adRow("iOS Banner / adaptive", settings.iosBannerEnabled, settings.iosBannerId, { v -> update { it.copy(iosBannerEnabled = v) } }, { v -> update { it.copy(iosBannerId = v) } })
                adRow("iOS Interstitial", settings.iosInterstitialEnabled, settings.iosInterstitialId, { v -> update { it.copy(iosInterstitialEnabled = v) } }, { v -> update { it.copy(iosInterstitialId = v) } })
                adRow("iOS Rewarded", settings.iosRewardedEnabled, settings.iosRewardedId, { v -> update { it.copy(iosRewardedEnabled = v) } }, { v -> update { it.copy(iosRewardedId = v) } })
                adRow("iOS Rewarded interstitial", settings.iosRewardedInterstitialEnabled, settings.iosRewardedInterstitialId, { v -> update { it.copy(iosRewardedInterstitialEnabled = v) } }, { v -> update { it.copy(iosRewardedInterstitialId = v) } })
                adRow("iOS App open", settings.iosAppOpenEnabled, settings.iosAppOpenId, { v -> update { it.copy(iosAppOpenEnabled = v) } }, { v -> update { it.copy(iosAppOpenId = v) } })
                adRow("iOS Native", settings.iosNativeEnabled, settings.iosNativeId, { v -> update { it.copy(iosNativeEnabled = v) } }, { v -> update { it.copy(iosNativeId = v) } })
                Text("Both native runtimes use Google's UMP consent flow. iOS export adds Google Mobile Ads and UMP through Swift Package Manager; iOS supports banner, interstitial, rewarded, rewarded interstitial, app-open and native placements in this release.", style = MaterialTheme.typography.bodySmall)
                Text("You must still configure audience/child-directed settings in AdMob and the relevant stores, publish a privacy policy, complete Data safety / App Privacy accurately, configure messages under AdMob Privacy & messaging, and verify country-specific requirements. This editor cannot certify legal compliance.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Text("You must still configure audience/child-directed settings in AdMob and Play Console, publish a privacy policy, complete Data safety accurately, and verify country-specific requirements. This editor cannot certify legal compliance.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (projectDirectory == null) Text("Open or save a game project before saving these settings.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = projectDirectory != null, onClick = {
                try {
                    val s = settings
                    require(s.appId.isBlank() || s.appId.matches(Regex("ca-app-pub-[0-9]{16}~[0-9]{10}"))) { "AdMob App ID format is invalid." }
                    require(!s.enabled || s.testMode || s.appId.matches(Regex("ca-app-pub-[0-9]{16}~[0-9]{10}"))) { "Enter a valid AdMob App ID before enabling production ads." }
                    val units = listOf(s.bannerEnabled to s.bannerId, s.interstitialEnabled to s.interstitialId, s.rewardedEnabled to s.rewardedId, s.rewardedInterstitialEnabled to s.rewardedInterstitialId, s.nativeEnabled to s.nativeId, s.appOpenEnabled to s.appOpenId)
                    require(!s.enabled || s.testMode || units.all { !it.first || it.second.matches(Regex("ca-app-pub-[0-9]{16}/[0-9]{10}")) }) { "Every enabled Android production format needs a valid AdMob ad unit ID." }
                    require(s.iosAppId.isBlank() || s.iosAppId.matches(Regex("ca-app-pub-[0-9]{16}~[0-9]{10}"))) { "iOS AdMob App ID format is invalid." }
                    require(!s.iosEnabled || s.testMode || s.iosAppId.matches(Regex("ca-app-pub-[0-9]{16}~[0-9]{10}"))) { "Enter a valid iOS AdMob App ID before enabling production iOS ads." }
                    val iosUnits = listOf(s.iosBannerEnabled to s.iosBannerId, s.iosInterstitialEnabled to s.iosInterstitialId, s.iosRewardedEnabled to s.iosRewardedId, s.iosRewardedInterstitialEnabled to s.iosRewardedInterstitialId, s.iosAppOpenEnabled to s.iosAppOpenId, s.iosNativeEnabled to s.iosNativeId)
                    require(!s.iosEnabled || s.testMode || iosUnits.all { !it.first || it.second.matches(Regex("ca-app-pub-[0-9]{16}/[0-9]{10}")) }) { "Every enabled iOS production format needs a valid AdMob ad unit ID." }
                    AdMobEditorSettingsStore.save(requireNotNull(projectDirectory), s)
                    onSaved("AdMob settings saved. Android Build and iOS Xcode Export will apply their platform-specific configuration.")
                    onDismiss()
                } catch (e: Exception) { error = e.message ?: "Could not save AdMob settings." }
            }) { Text("Save settings") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
