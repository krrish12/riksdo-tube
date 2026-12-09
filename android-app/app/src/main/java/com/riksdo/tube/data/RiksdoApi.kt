package com.riksdo.tube.data

import com.riksdo.tube.BuildConfig
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

data class CreateVideoJobRequest(
    val prompt: String,
    val language: String,
    val sourceType: String,
    val imageUrl: String? = null
)

data class VideoJobResponse(
    val jobId: String,
    val status: String,
    val prompt: String,
    val language: String,
    val sourceType: String,
    val createdAt: String,
    val videoUrl: String? = null,
    val errorMessage: String? = null
)

data class ApiHealthResponse(val status: String)
data class AuthRequest(val email: String, val password: String)
data class AuthResponse(
    val token: String,
    val tokenType: String,
    val expiresInSeconds: Long,
    val email: String
)

data class AiChatRequest(val message: String, val conversationId: String? = null)
data class AiChatResponse(val conversationId: String, val model: String, val response: String)
data class AiMessageDto(val role: String, val content: String)
data class AiConversationResponse(val conversationId: String, val messages: List<AiMessageDto>)
data class AiCapabilityDto(
    val status: String,
    val candidate: String? = null,
    val description: String? = null,
    val worker_configured: Boolean? = null,
    val health: String? = null
)
data class AiCapabilitiesResponse(
    val chat: AiCapabilityDto,
    val vision: AiCapabilityDto,
    val speech_to_text: AiCapabilityDto,
    val text_to_speech: AiCapabilityDto,
    val text_to_video: AiCapabilityDto,
    val image_to_video: AiCapabilityDto
)
data class CloudVideoRequest(
    val prompt: String,
    val model: String = "agnes-video-2.5-flash",
    val seconds: Int = 5,
    val aspect_ratio: String = "16:9",
    val image_url: String? = null
)
data class AiMediaTaskRequest(
    val prompt: String? = null,
    val language: String? = null,
    val input_url: String? = null,
    val options: Map<String, String> = emptyMap()
)

interface RiksdoApi {
    @POST("api/v1/auth/register")
    suspend fun register(@Body request: AuthRequest): AuthResponse

    @POST("api/v1/auth/login")
    suspend fun login(@Body request: AuthRequest): AuthResponse

    @POST("api/v1/auth/logout")
    suspend fun logout()

    @GET("actuator/health")
    suspend fun getHealth(): ApiHealthResponse

    @POST("api/v1/video-jobs")
    suspend fun createVideoJob(@Body request: CreateVideoJobRequest): VideoJobResponse

    @GET("api/v1/video-jobs/{jobId}")
    suspend fun getVideoJob(@Path("jobId") jobId: String): VideoJobResponse

    @GET("api/v1/ai/capabilities")
    suspend fun getAiCapabilities(): AiCapabilitiesResponse

    @GET("api/v1/ai/gpu/video/provider-status")\n    suspend fun getCloudVideoProviderStatus(): Map<String, Any>\n\n    @POST("api/v1/ai/gpu/video/generate")
    suspend fun generateCloudVideo(@Body request: CloudVideoRequest): Map<String, Any>

    @GET("api/v1/ai/gpu/video/jobs/{videoId}")
    suspend fun getCloudVideoJobStatus(
        @Path("videoId") videoId: String,
        @retrofit2.http.Query("model") model: String = "agnes-video-2.5-flash"
    ): Map<String, Any>

    @POST("api/v1/ai/media/{modality}")
    suspend fun generateAiMedia(@Path("modality") modality: String, @Body request: AiMediaTaskRequest): Map<String, Any>

    @GET("api/v1/ai/media/{modality}/jobs/{jobId}")
    suspend fun getAiMediaJobStatus(
        @Path("modality") modality: String,
        @Path("jobId") jobId: String
    ): Map<String, Any>

    @POST("api/v1/ai/chat")
    suspend fun chat(@Body request: AiChatRequest): AiChatResponse

    @POST("api/v1/ai/chat/{conversationId}/retry")
    suspend fun retryAiChat(@Path("conversationId") conversationId: String): AiChatResponse

    @GET("api/v1/ai/chat/{conversationId}")
    suspend fun getAiConversation(@Path("conversationId") conversationId: String): AiConversationResponse

    @DELETE("api/v1/ai/chat/{conversationId}")
    suspend fun deleteAiConversation(@Path("conversationId") conversationId: String)
}

object RiksdoApiClient {
    @Volatile
    var authToken: String? = null

    val service: RiksdoApi by lazy {
        val httpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder().apply {
                    authToken?.takeIf { it.isNotBlank() }?.let {
                        header("Authorization", "Bearer $it")
                    }
                }.build()
                chain.proceed(request)
            }
            .build()
        Retrofit.Builder()
            .client(httpClient)
            .baseUrl(BuildConfig.RIKSDO_API_BASE_URL)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(RiksdoApi::class.java)
    }
}
