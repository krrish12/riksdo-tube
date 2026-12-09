package com.riksdo.tube

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import retrofit2.HttpException
import com.riksdo.tube.data.AiCapabilitiesResponse
import com.riksdo.tube.data.CreateVideoJobRequest
import com.riksdo.tube.data.RiksdoApiClient
import com.riksdo.tube.data.VideoJobResponse
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

private val Ink = Color(0xFF090B16)
private val Panel = Color(0xFF171B2B)
private val Violet = Color(0xFF9B87FF)
private val Cyan = Color(0xFF61D9E8)
private val Muted = Color(0xFFB8BDCE)

private enum class AppScreen { HOME, TEXT_CREATE, IMAGE_CREATE, HISTORY, AI_CHAT, AI_VIDEO }

private fun buildEnhancedPrompt(prompt: String, language: String): String {
    val idea = prompt.trim().trimEnd('.')
    return "$idea. Create a coherent cinematic video with a clear beginning, engaging middle and satisfying ending. Use smooth camera movement, balanced composition, natural motion, consistent subjects, detailed lighting and a polished visual style. Avoid abrupt scene changes and distorted details. Intended language: $language."
}

private fun buildStoryboard(prompt: String): List<String> {
    val idea = prompt.trim().trimEnd('.')
    return listOf(
        "Opening: Establish the setting and introduce the main subject. Idea: $idea",
        "Development: Show the main action with a smooth camera move and a clear visual change.",
        "Closing: Resolve the action, hold on a memorable final frame and leave space for an optional title."
    )
}

private val supportedLanguages = listOf(
    "English", "తెలుగు", "हिन्दी", "தமிழ்", "ಕನ್ನಡ", "മലയാളം",
    "বাংলা", "मराठी", "ગુજરાતી", "ਪੰਜਾਬੀ", "ଓଡ଼ିଆ", "অসমীয়া", "اردو"
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Violet,
                    secondary = Cyan,
                    background = Ink,
                    surface = Panel
                )
            ) {
                RiksdoApp()
            }
        }
    }
}

@Composable
private fun RiksdoApp() {
    val context = LocalContext.current
    val authPreferences = remember {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "riksdo_auth",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }
    var authToken by remember { mutableStateOf(authPreferences.getString("access_token", null)) }
    LaunchedEffect(authToken) { RiksdoApiClient.authToken = authToken }

    if (authToken == null) {
        Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
            Column(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0xFF17162C), Ink, Color(0xFF080A12)))
                ),
                verticalArrangement = Arrangement.Center
            ) {
                AuthScreen { token ->
                    authPreferences.edit().putString("access_token", token).apply()
                    authToken = token
                }
            }
        }
    } else {
    var screen by remember { mutableStateOf(AppScreen.HOME) }
    var selectedLanguage by remember { mutableStateOf("English") }
    var prompt by remember { mutableStateOf("") }
    var selectedDuration by remember { mutableStateOf(15) }
    var submissionMessage by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var selectedImage by remember { mutableStateOf<Uri?>(null) }
    val history = remember { mutableStateListOf<VideoJobResponse>() }
    var backendStatus by remember { mutableStateOf("CHECKING") }
    var aiCapabilities by remember { mutableStateOf<AiCapabilitiesResponse?>(null) }
    var capabilityMessage by remember { mutableStateOf("Checking connected model workers…") }
    var historyMessage by remember { mutableStateOf("") }
    var aiVideoPrompt by remember { mutableStateOf("") }
    var aiVideoMessage by remember { mutableStateOf("") }
    var aiVideoOutputUrl by remember { mutableStateOf<String?>(null) }
    var aiVideoJobId by remember { mutableStateOf<String?>(null) }
    var aiVideoGenerating by remember { mutableStateOf(false) }
    var aiVideoDuration by remember { mutableStateOf(15) }

    LaunchedEffect(Unit) {
        backendStatus = try {
            RiksdoApiClient.service.getHealth().status.uppercase()
        } catch (_: Exception) {
            "OFFLINE"
        }
        try {
            aiCapabilities = RiksdoApiClient.service.getAiCapabilities()
            capabilityMessage = "Live capability status from RIKSDO AI backend."
        } catch (_: Exception) {
            capabilityMessage = "AI platform is not connected or is disabled on the backend."
        }
    }

    val refreshHistory: () -> Unit = {
        scope.launch {
            historyMessage = "Loading projects from backend…"
            try {
                val updatedJobs = history.toList().map { job ->
                    RiksdoApiClient.service.getVideoJob(job.jobId)
                }
                history.clear()
                history.addAll(updatedJobs)
                historyMessage = if (updatedJobs.isEmpty()) "No submitted projects in this session yet." else "Updated ${updatedJobs.size} job statuses from backend."
            } catch (_: Exception) {
                historyMessage = "Could not refresh job status. Check your internet connection and backend."
            }
        }
    }

    val checkAiVideoStatus: () -> Unit = {
        val jobId = aiVideoJobId
        if (jobId != null && !aiVideoGenerating) {
            aiVideoGenerating = true
            scope.launch {
                try {
                    val result = RiksdoApiClient.service.getAiMediaJobStatus("text_to_video", jobId)
                    val status = result["status"]?.toString()?.lowercase() ?: "processing"
                    val output = result["video_url"]?.toString() ?: result["output_url"]?.toString()
                    val progress = result["progress"]?.toString()
                    if (!output.isNullOrBlank()) {
                        aiVideoOutputUrl = if (output.startsWith("https://") || output.startsWith("http://")) output
                            else BuildConfig.RIKSDO_API_BASE_URL.trimEnd('/') + output
                        aiVideoMessage = "RIKSDO free GPU worker returned a generated video."
                    } else if (status in listOf("failed", "error", "cancelled")) {
                        aiVideoMessage = "RIKSDO GPU worker reported $status: ${result["error"] ?: result["error_message"] ?: "No details supplied"}"
                    } else {
                        aiVideoMessage = "Generation status: $status" + (progress?.let { " • $it" } ?: "") + " • Job $jobId"
                    }
                } catch (error: Exception) {
                    aiVideoMessage = "Could not check job $jobId. Try again. Details: ${error.message ?: "request error"}"
                } finally {
                    aiVideoGenerating = false
                }
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> selectedImage = uri }

    Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF17162C), Ink, Color(0xFF080A12))))
        ) {
            AppHeader(
                onHome = { screen = AppScreen.HOME },
                onHistory = { screen = AppScreen.HISTORY; refreshHistory() },
                onLogout = {
                    scope.launch {
                        try { RiksdoApiClient.service.logout() } catch (_: Exception) { }
                        authPreferences.edit().remove("access_token").apply()
                        RiksdoApiClient.authToken = null
                        authToken = null
                    }
                }
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                when (screen) {
                    AppScreen.HOME -> HomeScreen(
                        onText = { prompt = ""; screen = AppScreen.TEXT_CREATE },
                        onImage = { prompt = ""; screen = AppScreen.IMAGE_CREATE },
                        onHistory = { screen = AppScreen.HISTORY; refreshHistory() },
                        onAiChat = { screen = AppScreen.AI_CHAT },
                        onAiVideo = { aiVideoPrompt = ""; aiVideoMessage = ""; aiVideoOutputUrl = null; aiVideoJobId = null; screen = AppScreen.AI_VIDEO },
                        language = selectedLanguage,
                        backendStatus = backendStatus,
                        aiCapabilities = aiCapabilities,
                        capabilityMessage = capabilityMessage,
                        onCheckBackend = {
                            scope.launch {
                                backendStatus = try {
                                    RiksdoApiClient.service.getHealth().status.uppercase()
                                } catch (_: Exception) {
                                    "OFFLINE"
                                }
                                try {
                                    aiCapabilities = RiksdoApiClient.service.getAiCapabilities()
                                    capabilityMessage = "Live capability status from RIKSDO AI backend."
                                } catch (_: Exception) {
                                    aiCapabilities = null
                                    capabilityMessage = "AI platform is not connected or is disabled on the backend."
                                }
                            }
                        }
                    )
                    AppScreen.TEXT_CREATE -> CreateScreen(
                        title = "Basic storyboard video",
                        subtitle = "Describe an idea. This creates animated storyboard cards, not AI-generated footage.",
                        prompt = prompt,
                        onPromptChange = { prompt = it },
                        submissionMessage = submissionMessage,
                        language = selectedLanguage,
                        onLanguageChange = { selectedLanguage = it },
                        durationSeconds = selectedDuration,
                        onDurationChange = { selectedDuration = it },
                        imageSelected = false,
                        onChooseImage = null,
                        onGenerate = {
                            if (prompt.isNotBlank()) {
                                scope.launch {
                                    submissionMessage = "Submitting your text video request…"
                                    try {
                                        val result = RiksdoApiClient.service.createVideoJob(
                                            CreateVideoJobRequest(prompt.trim(), selectedLanguage, "TEXT", durationSeconds = selectedDuration)
                                        )
                                        history.add(0, result)
                                        submissionMessage = "Job accepted: ${result.jobId} • ${result.status}"
                                        screen = AppScreen.HISTORY
                                    } catch (error: Exception) {
                                        submissionMessage = "Could not reach the backend. Check the API URL and server status, then try again."
                                    }
                                }
                            }
                        },
                        onBack = { screen = AppScreen.HOME }
                    )
                    AppScreen.IMAGE_CREATE -> CreateScreen(
                        title = "Image to video",
                        subtitle = "Choose an image and describe its motion.",
                        prompt = prompt,
                        onPromptChange = { prompt = it },
                        submissionMessage = submissionMessage,
                        language = selectedLanguage,
                        onLanguageChange = { selectedLanguage = it },
                        durationSeconds = selectedDuration,
                        onDurationChange = { selectedDuration = it },
                        imageSelected = selectedImage != null,
                        onChooseImage = { imagePicker.launch("image/*") },
                        onGenerate = {
                            if (selectedImage != null && prompt.isNotBlank()) {
                                submissionMessage = "Image upload is not connected yet. No image job was sent to the backend."
                            }
                        },
                        onBack = { screen = AppScreen.HOME }
                    )
                    AppScreen.HISTORY -> HistoryScreen(
                        items = history,
                        message = historyMessage,
                        onRefresh = refreshHistory,
                        onCreate = { screen = AppScreen.HOME }
                    )
                    AppScreen.AI_CHAT -> AiChatScreen(onBack = { screen = AppScreen.HOME })
                    AppScreen.AI_VIDEO -> AiVideoScreen(
                        prompt = aiVideoPrompt,
                        onPromptChange = { aiVideoPrompt = it },
                        message = aiVideoMessage,
                        outputUrl = aiVideoOutputUrl,
                        jobId = aiVideoJobId,
                        durationSeconds = aiVideoDuration,
                        onDurationChange = { aiVideoDuration = it },
                        isGenerating = aiVideoGenerating,
                        onCheckStatus = checkAiVideoStatus,
                        onBack = { if (!aiVideoGenerating) screen = AppScreen.HOME },
                        onGenerate = { acknowledged ->
                            if (!aiVideoGenerating && aiVideoPrompt.isNotBlank() && acknowledged) {
                                aiVideoGenerating = true
                                scope.launch {
                                aiVideoOutputUrl = null
                                aiVideoMessage = "Submitting to fal.ai Wan 2.7…"
                                try {
                                    var result = RiksdoApiClient.service.generateCloudVideo(
                                        com.riksdo.tube.data.CloudVideoRequest(
                                            prompt = aiVideoPrompt.trim(),
                                            duration = 5,
                                            resolution = "720p",
                                            aspect_ratio = "16:9",
                                            cost_acknowledged = acknowledged
                                        )
                                    )
                                    val jobId = result["job_id"]?.toString()
                                    aiVideoJobId = jobId
                                    var status = result["status"]?.toString()?.lowercase() ?: "submitted"
                                    var output = result["video_url"]?.toString() ?: result["output_url"]?.toString()
                                    aiVideoMessage = "Cloud provider response: $status" + (jobId?.let { " • Job $it" } ?: "")
                                    if (jobId != null && output.isNullOrBlank() && status !in listOf("completed", "succeeded", "success", "failed", "error", "cancelled")) {
                                        for (attempt in 0 until 40) {
                                            delay(3000)
                                            result = RiksdoApiClient.service.getCloudVideoJobStatus(jobId)
                                            status = result["status"]?.toString()?.lowercase() ?: "processing"
                                            val progress = result["progress"]?.toString()
                                            output = result["video_url"]?.toString() ?: result["output_url"]?.toString()
                                            aiVideoMessage = "Generation status: $status" + (progress?.let { " • $it" } ?: "")
                                            if (!output.isNullOrBlank() || status in listOf("completed", "succeeded", "success", "failed", "error", "cancelled")) break
                                        }
                                    }
                                    if (!output.isNullOrBlank()) {
                                        aiVideoOutputUrl = if (output!!.startsWith("https://") || output.startsWith("http://")) output else BuildConfig.RIKSDO_API_BASE_URL.trimEnd('/') + output
                                        aiVideoMessage = "Cloud provider returned a generated video."
                                    } else if (status in listOf("failed", "error", "cancelled")) {
                                        aiVideoMessage = "Cloud provider reported $status: ${result["error"] ?: result["error_message"] ?: "No details supplied"}"
                                    } else {
                                        aiVideoMessage += " • Still processing or no output URL returned."
                                    }
                                } catch (error: Exception) {
                                    val responseBody = (error as? HttpException)?.response()?.errorBody()?.string().orEmpty()
                                    val combined = "${error.message.orEmpty()} ${responseBody}".lowercase()
                                    aiVideoMessage = when {
                                        "video_queue_full" in combined || "queue is full" in combined ->
                                            "fal.ai queue is currently busy. Your video was not generated; check job status before retrying."
                                        "429" in combined || "rate limit" in combined || "quota" in combined ->
                                            "fal.ai rate limit or account credit limit reached. Check your fal.ai account before retrying."
                                        "503" in combined || "service unavailable" in combined ->
                                            "fal.ai video service is temporarily unavailable. Please check status before retrying."
                                        responseBody.isNotBlank() ->
                                            "Cloud video request failed: ${responseBody.take(500)}"
                                        else ->
                                            "Cloud video request failed: ${error.message ?: "network error"}. Check your connection and server status."
                                    }
                                } finally {
                                    aiVideoGenerating = false
                                }
                                }
                            }
                        }
                    )
                }
            }
            BottomBar(
                current = screen,
                onHome = { screen = AppScreen.HOME },
                onHistory = { screen = AppScreen.HISTORY; refreshHistory() }
            )
        }
    }
    }
}

@Composable
private fun AppHeader(onHome: () -> Unit, onHistory: () -> Unit, onLogout: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onHome) {
            Column {
                Text("RIKSDO AI", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                Text("M U L T I M O D A L  A I  W O R K S P A C E", color = Violet, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onHistory) {
                androidx.compose.material3.Icon(Icons.Default.History, contentDescription = "History", tint = Cyan)
                Text(" History", color = Color.White)
            }
            TextButton(onClick = onLogout) { Text("Sign out", color = Muted, fontSize = 11.sp) }
        }
    }
}

@Composable
private fun HomeScreen(
    onText: () -> Unit,
    onImage: () -> Unit,
    onHistory: () -> Unit,
    onAiChat: () -> Unit,
    onAiVideo: () -> Unit,
    language: String,
    backendStatus: String,
    aiCapabilities: AiCapabilitiesResponse?,
    capabilityMessage: String,
    onCheckBackend: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("One AI platform.
Many possibilities.", color = Color.White, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
            Text("Chat is the current AI foundation. Vision, natural voice and generative video connect through dedicated model workers.", color = Muted, fontSize = 14.sp)
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF131827)), shape = RoundedCornerShape(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("BACKEND CONNECTION", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(backendStatus, color = if (backendStatus == "UP") Cyan else Muted, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(onClick = onCheckBackend) { Text("Test connection") }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF131827)), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("CONNECTED AI MODELS", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text(capabilityMessage, color = Muted, fontSize = 11.sp)
                if (aiCapabilities == null) {
                    Text("Model availability could not be loaded.", color = Muted, fontSize = 12.sp)
                } else {
                    CapabilityRow("AI chat", aiCapabilities.chat.status, aiCapabilities.chat.health ?: "unknown")
                    CapabilityRow("Image understanding", aiCapabilities.vision.status, aiCapabilities.vision.health ?: "unknown")
                    CapabilityRow("Speech recognition", aiCapabilities.speech_to_text.status, aiCapabilities.speech_to_text.health ?: "unknown")
                    CapabilityRow("Natural voice", aiCapabilities.text_to_speech.status, aiCapabilities.text_to_speech.health ?: "unknown")
                    CapabilityRow("Text to video", aiCapabilities.text_to_video.status, aiCapabilities.text_to_video.health ?: "unknown")
                    CapabilityRow("Image to video", aiCapabilities.image_to_video.status, aiCapabilities.image_to_video.health ?: "unknown")
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Panel)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("RIKSDO AI WORKSPACE", color = Cyan, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Button(onClick = onText, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.material3.Icon(Icons.Default.Add, contentDescription = null)
                    Text("  Basic storyboard video (FFmpeg)")
                }
                OutlinedButton(onClick = onImage, modifier = Modifier.fillMaxWidth()) {
                    androidx.compose.material3.Icon(Icons.Default.Collections, contentDescription = null)
                    Text("  Animate an image")
                }
                OutlinedButton(onClick = onAiChat, modifier = Modifier.fillMaxWidth()) {
                    Text("  Open RIKSDO AI assistant")
                }
                OutlinedButton(onClick = onAiVideo, modifier = Modifier.fillMaxWidth()) {
                    Text("  Try connected AI video worker")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FeatureCard("Basic storyboard", "FFmpeg • not AI footage", Modifier.weight(1f)) {
                androidx.compose.material3.Icon(Icons.Default.Movie, contentDescription = null, tint = Cyan)
            }
            FeatureCard("Image to video", "Bring images to life", Modifier.weight(1f)) {
                androidx.compose.material3.Icon(Icons.Default.PlayCircle, contentDescription = null, tint = Violet)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF131827)), shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("YOUR CREATION LANGUAGE", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(language, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("Choose the language used in supported creation workflows.", color = Muted, fontSize = 12.sp)
            }
        }
        OutlinedButton(onClick = onHistory, modifier = Modifier.fillMaxWidth()) {
            androidx.compose.material3.Icon(Icons.Default.History, contentDescription = null)
            Text("  View recent projects")
        }
        Text("MODEL WORKERS CONNECT AS THEY BECOME AVAILABLE", modifier = Modifier.align(Alignment.CenterHorizontally), color = Color(0xFF737A91), fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CapabilityRow(label: String, status: String, health: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White, fontSize = 12.sp)
        val available = status.equals("configured", ignoreCase = true) || status.equals("available", ignoreCase = true)
        Text(
            if (available) "CONFIGURED · ${health.uppercase()}" else "UNAVAILABLE",
            color = if (available && health == "healthy") Cyan else Color(0xFFFFB86B),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun CreateScreen(
    title: String,
    subtitle: String,
    prompt: String,
    onPromptChange: (String) -> Unit,
    submissionMessage: String,
    language: String,
    onLanguageChange: (String) -> Unit,
    durationSeconds: Int,
    onDurationChange: (Int) -> Unit,
    imageSelected: Boolean,
    onChooseImage: (() -> Unit)?,
    onGenerate: () -> Unit,
    onBack: () -> Unit
) {
    var languageMenu by remember { mutableStateOf(false) }
    var enhancedPrompt by remember { mutableStateOf<String?>(null) }
    var storyboard by remember { mutableStateOf<List<String>>(emptyList()) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TextButton(onClick = onBack) { Text("← Back to home", color = Violet) }
        Text(title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, fontSize = 14.sp)
        if (onChooseImage != null) {
            OutlinedButton(onClick = onChooseImage, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.material3.Icon(Icons.Default.Collections, contentDescription = null)
                Text(if (imageSelected) "  Image selected" else "  Choose an image")
            }
            if (imageSelected) Text("Image ready to use", color = Cyan, fontSize = 12.sp)
        }
        if (submissionMessage.isNotBlank()) Text(submissionMessage, color = Cyan, fontSize = 12.sp)
        Text("PROMPT", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = prompt,
            onValueChange = onPromptChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            placeholder = { Text("Describe your scene, style, camera movement and mood…") },
            shape = RoundedCornerShape(16.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { enhancedPrompt = buildEnhancedPrompt(prompt, language) }, enabled = prompt.isNotBlank(), modifier = Modifier.weight(1f)) { Text("Enhance prompt") }
            OutlinedButton(onClick = { storyboard = buildStoryboard(prompt) }, enabled = prompt.isNotBlank(), modifier = Modifier.weight(1f)) { Text("Create storyboard") }
        }
        enhancedPrompt?.let { result ->
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF20213A)), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ENHANCED VIDEO PROMPT", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(result, color = Color.White, fontSize = 13.sp, lineHeight = 19.sp)
                    TextButton(onClick = { onPromptChange(result) }) { Text("Use enhanced prompt") }
                }
            }
        }
        if (storyboard.isNotEmpty()) {
            Text("3-SCENE STORYBOARD", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            storyboard.forEachIndexed { index, scene ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("SCENE ${index + 1}", color = Violet, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(scene, color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
        Text("VIDEO LENGTH", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(5, 10, 15, 30, 60).forEach { seconds ->
                OutlinedButton(onClick = { onDurationChange(seconds) }, modifier = Modifier.weight(1f)) {
                    Text(if (durationSeconds == seconds) "${seconds}s ✓" else "${seconds}s")
                }
            }
        }
        Text("OUTPUT LANGUAGE", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { languageMenu = true }, modifier = Modifier.fillMaxWidth()) {
            Text(language, color = Color.White)
            DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                supportedLanguages.forEach { item ->
                    DropdownMenuItem(
                        text = { Text(item) },
                        onClick = { onLanguageChange(item); languageMenu = false }
                    )
                }
            }
        }
        Button(
            onClick = onGenerate,
            enabled = prompt.isNotBlank() && (onChooseImage == null || imageSelected),
            modifier = Modifier.fillMaxWidth()
        ) {
            androidx.compose.material3.Icon(Icons.Default.PlayCircle, contentDescription = null)
            Text("  Create storyboard video · ${durationSeconds}s")
        }
        Text(
            if (onChooseImage == null) {
                "This creates a basic FFmpeg storyboard MP4. Real prompt-to-video generation is unavailable until a compatible GPU worker is connected."
            } else {
                "Image upload is not connected yet. This screen selects an image locally but does not upload it to the server."
            },
            color = Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun HistoryScreen(
    items: List<VideoJobResponse>,
    message: String,
    onRefresh: () -> Unit,
    onCreate: () -> Unit
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Your projects", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Requests submitted during this app session. Refresh to check their latest server status.", color = Muted, fontSize = 13.sp)
        OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Refresh from backend") }
        if (message.isNotBlank()) Text(message, color = Cyan, fontSize = 12.sp)
        if (items.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.Icon(Icons.Default.Movie, contentDescription = null, tint = Violet)
                    Text("No server projects yet", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Create a basic storyboard video to add a backend job.", color = Muted, fontSize = 12.sp)
                }
            }
        } else {
            items.forEachIndexed { index, item ->
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${item.sourceType} JOB • ${items.size - index}", color = Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(item.prompt, color = Color.White, fontSize = 13.sp)
                        Text("${item.language} • ${item.status} • ${item.jobId}", color = Muted, fontSize = 11.sp)
                        item.videoUrl?.let { videoPath ->
                            TextButton(onClick = {
                                val videoUri = if (videoPath.startsWith("http")) videoPath
                                    else BuildConfig.RIKSDO_API_BASE_URL.trimEnd('/') + videoPath
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(videoUri)))
                            }) { Text("Open storyboard MP4") }
                        }
                        item.errorMessage?.let { Text(it, color = Color(0xFFFFA6A6), fontSize = 11.sp) }
                    }
                }
            }
        }
        Button(onClick = onCreate, modifier = Modifier.fillMaxWidth()) { Text("Create a new video") }
    }
}

@Composable
private fun BottomBar(current: AppScreen, onHome: () -> Unit, onHistory: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF101321)).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        TextButton(onClick = onHome) {
            androidx.compose.material3.Icon(Icons.Default.Home, contentDescription = null, tint = if (current == AppScreen.HOME) Violet else Muted)
            Text(" Home", color = if (current == AppScreen.HOME) Violet else Muted)
        }
        TextButton(onClick = onHistory) {
            androidx.compose.material3.Icon(Icons.Default.History, contentDescription = null, tint = if (current == AppScreen.HISTORY) Violet else Muted)
            Text(" History", color = if (current == AppScreen.HISTORY) Violet else Muted)
        }
    }
}

@Composable
private fun FeatureCard(title: String, subtitle: String, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    Card(modifier = modifier, shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF131827))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            icon()
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(subtitle, color = Color(0xFF9EA6BB), fontSize = 11.sp)
        }
    }
}


@Composable
private fun AiVideoScreen(
    prompt: String,
    onPromptChange: (String) -> Unit,
    message: String,
    outputUrl: String?,
    jobId: String?,
    isGenerating: Boolean,
    onCheckStatus: () -> Unit,
    onBack: () -> Unit,
    onGenerate: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var priceEstimate by remember { mutableStateOf<String?>(null) }
    var priceMessage by remember { mutableStateOf("Checking fal.ai pricing…") }
    var costAcknowledged by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            val status = RiksdoApiClient.service.getCloudVideoProviderStatus()
            val pricing = status["pricing"] as? Map<*, *>
            val unitPrice = (pricing?.get("unit_price") as? Number)?.toDouble()
            val currency = pricing?.get("currency")?.toString() ?: "USD"
            if (status["ready"] == true && unitPrice != null) {
                priceEstimate = String.format(java.util.Locale.US, "%.4f %s", unitPrice * 5, currency)
                priceMessage = "Estimated price for a 5-second 720p clip. Final charge may vary."
            } else {
                priceMessage = status["message"]?.toString() ?: "fal.ai pricing is not available."
            }
        } catch (error: Exception) {
            priceMessage = "Could not verify fal.ai pricing: ${error.message ?: "connection error"}"
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = onBack) { Text("← Back to home", color = Violet) }
        Text("AI video generation", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text("Sends a real Wan 2.7 text-to-video request through fal.ai. Review the live price and explicitly acknowledge the cost before generation. No storyboard fallback is presented as AI footage.", color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
        OutlinedTextField(
            value = prompt,
            onValueChange = onPromptChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            placeholder = { Text("Describe the video you want to generate…") },
            shape = RoundedCornerShape(16.dp)
        )
        Text(priceEstimate?.let { "Estimated generation cost: $it" } ?: priceMessage, color = Muted, fontSize = 12.sp)
        Text("fal.ai uses prepaid credits. Generation is not free.", color = Color(0xFFFFC27A), fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = costAcknowledged, onCheckedChange = { costAcknowledged = it }, enabled = priceEstimate != null && !isGenerating)
            Text("I reviewed the estimate and authorize this generation.", color = Color.White, fontSize = 11.sp)
        }
        Button(onClick = { onGenerate(costAcknowledged) }, enabled = prompt.isNotBlank() && !isGenerating && priceEstimate != null && costAcknowledged, modifier = Modifier.fillMaxWidth()) {
            Text(if (isGenerating) "Generating… please wait" else "Generate with cloud AI")
        }
        if (isGenerating) {
            Text("This request is active. Keep the app open while RIKSDO checks the provider job.", color = Muted, fontSize = 11.sp)
        }
        if (jobId != null && outputUrl == null) {
            OutlinedButton(onClick = onCheckStatus, enabled = !isGenerating, modifier = Modifier.fillMaxWidth()) {
                Text(if (isGenerating) "Checking job…" else "Check status again · $jobId")
            }
        }
        if (message.isNotBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                Text(message, modifier = Modifier.fillMaxWidth().padding(14.dp), color = Cyan, fontSize = 12.sp)
            }
        }
        outputUrl?.let { url ->
            Text("Generated video", color = Color.White, fontWeight = FontWeight.SemiBold)
            AndroidView(
                factory = { viewContext ->
                    VideoView(viewContext).apply {
                        tag = url
                        val controller = MediaController(viewContext)
                        controller.setAnchorView(this)
                        setMediaController(controller)
                        setVideoURI(Uri.parse(url))
                        setOnPreparedListener { player ->
                            player.isLooping = false
                            start()
                        }
                    }
                },
                update = { videoView ->
                    if (videoView.tag != url) {
                        videoView.tag = url
                        videoView.setVideoURI(Uri.parse(url))
                        videoView.setOnPreparedListener { player ->
                            player.isLooping = false
                            videoView.start()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(220.dp)
            )
            OutlinedButton(onClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            }, modifier = Modifier.fillMaxWidth()) {
                Text("Open video externally")
            }
        }
    }
}
