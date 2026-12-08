package com.riksdo.tube

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riksdo.tube.data.AiChatRequest
import com.riksdo.tube.data.RiksdoApiClient
import kotlinx.coroutines.launch
import retrofit2.HttpException

private data class AiChatLine(val fromUser: Boolean, val text: String)

@Composable
fun AiChatScreen(onBack: () -> Unit) {
    val messages = remember { mutableStateListOf<AiChatLine>() }
    var draft by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ask RIKSDO AI a question.") }
    val scope = rememberCoroutineScope()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("← Back to studio", color = Color(0xFF9B87FF)) }
        Text("RIKSDO AI", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(
            "Chat powered by the connected RIKSDO AI service. Model access must be enabled on the backend.",
            color = Color(0xFFB8BDCE),
            fontSize = 13.sp
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF20213A)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(status, color = Color(0xFF61D9E8), fontSize = 12.sp)
            }
        }
        messages.forEach { item ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (item.fromUser) Color(0xFF292747) else Color(0xFF171B2B)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        if (item.fromUser) "YOU" else "RIKSDO AI",
                        color = if (item.fromUser) Color(0xFF9B87FF) else Color(0xFF61D9E8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(item.text, color = Color.White, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { if (it.length <= 8000) draft = it },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 6,
            placeholder = { Text("Message RIKSDO AI…") },
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = {
                if (draft.isNotBlank() && !loading) {
                    val question = draft.trim()
                    draft = ""
                    messages.add(AiChatLine(true, question))
                    loading = true
                    status = "RIKSDO AI is responding…"
                    scope.launch {
                        try {
                            val answer = RiksdoApiClient.service.chat(AiChatRequest(question))
                            messages.add(AiChatLine(false, answer.response))
                            status = "Response from model: ${answer.model}"
                        } catch (error: HttpException) {
                            status = when (error.code()) {
                                404 -> "AI chat endpoint is unavailable. Update the backend deployment."
                                503 -> "AI service is disabled or unavailable. Enable RIKSDO_AI_ENABLED and connect the model server."
                                else -> "AI request failed (HTTP ${error.code()}). Please retry."
                            }
                        } catch (_: Exception) {
                            status = "Could not reach RIKSDO AI. Check the backend connection and try again."
                        } finally {
                            loading = false
                        }
                    }
                }
            })
        )
        Button(
            onClick = {
                val question = draft.trim()
                if (question.isNotEmpty() && !loading) {
                    draft = ""
                    messages.add(AiChatLine(true, question))
                    loading = true
                    status = "RIKSDO AI is responding…"
                    scope.launch {
                        try {
                            val answer = RiksdoApiClient.service.chat(AiChatRequest(question))
                            messages.add(AiChatLine(false, answer.response))
                            status = "Response from model: ${answer.model}"
                        } catch (error: HttpException) {
                            status = when (error.code()) {
                                404 -> "AI chat endpoint is unavailable. Update the backend deployment."
                                503 -> "AI service is disabled or unavailable. Enable RIKSDO_AI_ENABLED and connect the model server."
                                else -> "AI request failed (HTTP ${error.code()}). Please retry."
                            }
                        } catch (_: Exception) {
                            status = "Could not reach RIKSDO AI. Check the backend connection and try again."
                        } finally {
                            loading = false
                        }
                    }
                }
            },
            enabled = draft.isNotBlank() && !loading,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (loading) "Thinking…" else "Send message")
        }
        Text(
            "Note: Each message is currently sent independently; conversation memory and streaming are not implemented yet.",
            color = Color(0xFF8E96AC),
            fontSize = 11.sp
        )
    }
}
