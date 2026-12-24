package com.phonedeck.app.data.transport

import com.phonedeck.app.data.protocol.DeckAction
import com.phonedeck.app.data.protocol.DeckProfile
import com.phonedeck.app.data.protocol.ListeningPort
import com.phonedeck.app.data.protocol.TelemetryPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs offline demo telemetry and simulated deck actions without bloating transport logic.
 */
class DemoSessionController(private val scope: CoroutineScope) {
    private var demoJob: Job? = null

    fun startTelemetry(onSample: (TelemetryPayload) -> Unit) {
        stop()
        demoJob = scope.launch {
            var tick = 0
            while (isActive) {
                tick++
                onSample(synthesizeSample(tick))
                delay(250)
            }
        }
    }

    fun stop() {
        demoJob?.cancel()
        demoJob = null
    }

    fun samplePorts(): List<ListeningPort> = listOf(
        ListeningPort(41820, "node", 3000, "127.0.0.1"),
        ListeningPort(42910, "vite", 5173, "::1"),
        ListeningPort(44102, "python3", 8000, "127.0.0.1")
    )

    private fun synthesizeSample(tick: Int): TelemetryPayload {
        val wave = kotlin.math.sin(tick * 0.25)
        val cpu = (26.0 + wave * 18.0).coerceIn(5.0, 95.0)
        val gpu = (18.0 + kotlin.math.cos(tick * 0.2) * 14.0).coerceIn(2.0, 92.0)
        return TelemetryPayload(
            cpuTotalPct = cpu,
            pCoreLoads = List(5) { i -> (cpu + (i - 2) * 7.5).coerceIn(4.0, 98.0) },
            eCoreLoads = List(6) { i -> (cpu * 0.75 + (i - 2) * 5.0).coerceIn(6.0, 90.0) },
            ramUsedBytes = ((11.2 + wave * 0.4) * 1024 * 1024 * 1024).toLong(),
            ramTotalBytes = 19_327_352_832L,
            ramPressure = if (cpu > 75) "warn" else "normal",
            gpuUtilPct = gpu,
            batteryPct = 84,
            batteryCharging = false,
            batteryWatts = (12.4 + wave * 4.2).coerceAtLeast(5.0),
            batteryMinutesLeft = 172,
            thermalState = "nominal",
            tsMs = System.currentTimeMillis()
        )
    }
}

object DefaultDemoProfiles {
    val ideProfile = DeckProfile(
        id = "ide_code",
        name = "Antigravity / Code",
        accentHex = "#38BDF8",
        bundleIds = listOf("com.google.antigravity", "com.apple.dt.Xcode", "com.microsoft.VSCode"),
        columns = 4,
        actions = listOf(
            DeckAction("code.run", "Run", "⌘R / F5", "play", "#22C55E", "keystroke"),
            DeckAction("code.test", "Test", "⌘U", "flask", "#A855F7", "keystroke"),
            DeckAction("code.git_diff", "Git Diff", "⌃⇧G", "git_diff", "#F59E0B", "keystroke"),
            DeckAction("dev.kill_port", "Kill Port", "lsof", "skull", "#EF4444", "kill_port_picker"),
            DeckAction("dev.toggle_sim", "Simulator", "iOS", "smartphone", "#06B6D4", "toggle_simulator", isToggle = true),
            DeckAction("code.terminal", "Terminal", "⌃`", "terminal", "#10B981", "keystroke"),
            DeckAction("code.palette", "Commands", "⌘⇧P", "command", "#818CF8", "keystroke"),
            DeckAction("code.format", "Format", "⌥⇧F", "sparkles", "#38BDF8", "keystroke")
        )
    )

    val browserProfile = DeckProfile(
        id = "browser",
        name = "Brave / Chrome",
        accentHex = "#FB923C",
        bundleIds = listOf("com.brave.Browser", "com.google.Chrome"),
        columns = 4,
        actions = listOf(
            DeckAction("browser.mute_tab", "Mute Tab", "Tab Audio", "volume_off", "#F59E0B", "browser_mute_tab", isToggle = true),
            DeckAction("browser.devtools", "DevTools", "⌘⌥I", "code", "#38BDF8", "keystroke"),
            DeckAction("browser.screenshot", "Screenshot", "Clip+Desk", "camera", "#A855F7", "screenshot"),
            DeckAction("browser.copy_url", "Copy URL", "Active Tab", "link", "#22C55E", "browser_copy_url"),
            DeckAction("browser.reopen_tab", "Reopen", "⌘⇧T", "undo", "#60A5FA", "keystroke"),
            DeckAction("browser.hard_reload", "Hard Reload", "⌘⇧R", "refresh", "#10B981", "keystroke"),
            DeckAction("browser.new_tab", "New Tab", "⌘T", "plus", "#E2E8F0", "keystroke"),
            DeckAction("browser.close_tab", "Close Tab", "⌘W", "close", "#EF4444", "keystroke")
        )
    )

    val discordProfile = DeckProfile(
        id = "discord",
        name = "Discord",
        accentHex = "#818CF8",
        bundleIds = listOf("com.hnc.Discord"),
        columns = 4,
        actions = listOf(
            DeckAction("discord.mute", "Mute", "⌘⇧M", "mic_off", "#EF4444", "keystroke", isToggle = true),
            DeckAction("discord.deafen", "Deafen", "⌘⇧D", "headphones_off", "#F59E0B", "keystroke", isToggle = true),
            DeckAction("discord.soundboard", "Soundboard", "⌘⇧S", "music", "#A855F7", "keystroke"),
            DeckAction("discord.quick_switch", "Switcher", "⌘K", "search", "#818CF8", "keystroke"),
            DeckAction("discord.mark_read", "Mark Read", "⇧Esc", "check", "#22C55E", "keystroke"),
            DeckAction("discord.answer", "Answer", "⌘↵", "phone", "#10B981", "keystroke"),
            DeckAction("sys.screenshot", "Screenshot", "Clip+Desk", "camera", "#38BDF8", "screenshot"),
            DeckAction("dev.kill_port", "Kill Port", "lsof", "skull", "#F43F5E", "kill_port_picker")
        )
    )

    val all = listOf(ideProfile, browserProfile, discordProfile)
}
