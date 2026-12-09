package com.riksdo.tube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun DeviceComputeCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var report by remember {
        mutableStateOf("Run a short CPU and memory check before attempting local model inference.")
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131827)),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("ON-DEVICE COMPUTE EXPERIMENT", color = Color(0xFF61D9E8), fontSize = 11.sp)
            Text(
                "Check phone CPU, available RAM and a small matrix workload. This does not generate video.",
                color = Color(0xFFB8BDCE),
                fontSize = 12.sp
            )
            Button(
                onClick = {
                    running = true
                    scope.launch {
                        report = try {
                            DeviceComputeProbe.run(context)
                        } catch (error: Exception) {
                            "Device benchmark failed: ${error.message ?: "unknown error"}"
                        } finally {
                            running = false
                        }
                    }
                },
                enabled = !running,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (running) "Testing device…" else "Run phone compute test")
            }
            Text(report, color = Color.White, fontSize = 11.sp, lineHeight = 17.sp)
        }
    }
}
