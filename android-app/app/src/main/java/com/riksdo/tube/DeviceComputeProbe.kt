package com.riksdo.tube

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.pow

/**
 * Basic device capacity probe only. This is not AI inference and does not
 * claim that the phone can run a realistic text-to-video model.
 */
object DeviceComputeProbe {
    @Volatile private var checksumSink: Float = 0f

    suspend fun run(context: Context): String = withContext(Dispatchers.Default) {
        val runtime = Runtime.getRuntime()
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val processors = runtime.availableProcessors()
        val totalRamMb = memory.totalMem / (1024L * 1024L)
        val availableRamMb = memory.availMem / (1024L * 1024L)
        val heapLimitMb = runtime.maxMemory() / (1024L * 1024L)

        val size = 128
        val repeats = 5
        val a = FloatArray(size * size) { ((it % 17) - 8) / 17f }
        val b = FloatArray(size * size) { ((it % 13) - 6) / 13f }
        val c = FloatArray(size * size)
        val started = System.nanoTime()
        repeat(repeats) {
            java.util.Arrays.fill(c, 0f)
            for (row in 0 until size) {
                val rowOffset = row * size
                for (k in 0 until size) {
                    val factor = a[rowOffset + k]
                    val kOffset = k * size
                    for (column in 0 until size) {
                        c[rowOffset + column] += factor * b[kOffset + column]
                    }
                }
            }
        }
        val elapsed = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
        checksumSink = c[0]
        val operations = 2.0 * size.toDouble().pow(3.0) * repeats
        val gflops = operations / elapsed / 1_000_000_000.0
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        listOf(
            "DEVICE COMPUTE REPORT",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "CPU cores reported: $processors",
            "Primary ABI: $abi",
            "RAM: $totalRamMb MB total • $availableRamMb MB currently available",
            "App heap limit: $heapLimitMb MB",
            "CPU matrix test: ${"%.2f".format(java.util.Locale.US, elapsed)} sec",
            "Approx. CPU throughput: ${"%.3f".format(java.util.Locale.US, gflops)} GFLOP/s",
            "",
            "GPU inference: not tested; no on-device video model is installed.",
            "This is a rough capacity check, not a video-generation test."
        ).joinToString("\n")
    }
}
