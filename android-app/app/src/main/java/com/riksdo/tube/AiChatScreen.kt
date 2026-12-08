package com.riksdo.tube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riksdo.tube.data.AiChatRequest
import com.riksdo.tube.data.RiksdoApiClient
import java.util.UUID
import kotlinx.coroutines.launch
import retrofit2.HttpException

private data class AiChatLine(val fromUser: Boolean, val text: String)

@Composable
fun AiChatScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("riksdo_ai_chat", 0) }
    val messages = remember { mutableStateListOf<AiChatLine>() }
    var conversationId by remember { mutableStateOf(preferences.getString("conversation_id", null)) }
    var draft by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var retryAvailable by remember { mutableStateOf(false) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ask RIKSDO AI a question.") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val savedId = conversationId
        if (savedId != null) {
            try {
                val history = RiksdoApiClient.service.getAiConversation(savedId)
                messages.clear()
                history.messages.forEach { item ->
                    messages.add(AiChatLine(item.role == "user", item.content))
                }
                retryAvailable = history.messages.lastOrNull()?.role == "user"
                status = if (retryAvailable) "An earlier response is unfinished. Retry it below."
                    else "Conversation restored"
            } catch (_: Exception) {
                status = "Saved conversation could not be restored. Start a new chat if needed."
            }
        }
    }

    val retryLastMessage: () -> Unit = {
        val id = conversationId
        if (id != null && retryAvailable && !loading) {
            loading = true
            status = "Retrying the unanswered message…"
            scope.launch {
                try {
                    val answer = RiksdoApiClient.service.retryAiChat(id)
                    messages.add(AiChatLine(false, answer.response))
                    retryAvailable = false
                    status = "Response from model: ${answer.model}"
                } catch (error: HttpException) {
                    status = "Retry failed (HTTP ${error.code()}). Your message is still saved; try again."
                } catch (_: Exception) {
                    status = "Could not reach RIKSDO AI. Your message is saved; try again."
                } finally {
                    loading = false
                }
            }
        }
    }

    val sendMessage: () -> Unit = {
        val question = draft.trim()
        if (question.isNotEmpty() && !loading && !retryAvailable) {
            draft = ""
            messages.add(AiChatLine(true, question))
            // Save a client-generated conversation ID before network/model work so a failed
            // first inference can still be restored and retried after app restart.
            val requestId = conversationId ?: UUID.randomUUID().toString()
            conversationId = requestId
            preferences.edit().putString("conversation_id", requestId).apply()
            loading = true
            status = "RIKSDO AI is responding…"
            scope.launch {
                try {
                    val answer = RiksdoApiClient.service.chat(AiChatRequest(question, requestId))
                    messages.add(AiChatLine(false, answer.response))
                    retryAvailable = false
                    status = "Response from model: ${answer.model}"
                } catch (error: HttpException) {
                    retryAvailable = true
                    status = when (error.code()) {
                        404 -> "Conversation was not found. Start a new chat."
                        503 -> "AI service is disabled or unavailable. Your message is saved; retry when the model is online."
                        else -> "AI request failed (HTTP ${error.code()}). Your message is saved; retry it."
                    }
                } catch (_: Exception) {
                    retryAvailable = true
                    status = "Could not reach RIKSDO AI. Your message is saved; retry it when connected."
                } finally {
                    loading = false
                }
            }
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text("Delete saved conversation?") },
            text = { Text("This permanently deletes the conversation and all its messages from the RIKSDO server.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        val id = conversationId
                        if (id != null && !loading) {
                            loading = true
                            scope.launch {
                                try {
                                    RiksdoApiClient.service.deleteAiConversation(id)
                                    conversationId = null
                                    preferences.edit().remove("conversation_id").apply()
                                    messages.clear()
                                    retryAvailable = false
                                    status = "Conversation permanently deleted."
                                } catch (_: Exception) {
                                    status = "Could not delete the saved conversation. Please retry."
                                } finally {
                                    loading = false
                                }
                            }
                        }
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) { Text("Cancel") }
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("← Back to studio", color = Color(0xFF9B87FF)) }
        Text("RIKSDO AI", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(
            "Your conversation is saved on the RIKSDO server and can be restored on this device.",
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
        if (retryAvailable) {
            Button(
                onClick = { retryLastMessage() },
                enabled = !loading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (loading) "Retrying…" else "Retry last unanswered message")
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
            keyboardActions = KeyboardActions(onSend = { sendMessage() })
        )
        Button(
            onClick = { sendMessage() },
            enabled = draft.isNotBlank() && !loading && !retryAvailable,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (loading) "Working…" else "Send message")
        }
        TextButton(
            onClick = {
                if (!loading) {
                    conversationId = null
                    preferences.edit().remove("conversation_id").apply()
                    messages.clear()
                    retryAvailable = false
                    status = "New conversation ready."
                }
            },
            enabled = !loading
        ) {
            Text("Start new conversation")
        }
        TextButton(
            onClick = { showDeleteConfirmation = true },
            enabled = conversationId != null && !loading
        ) {
            Text("Delete saved conversation", color = Color(0xFFFF8A8A))
        }
    }
}
