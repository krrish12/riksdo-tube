package com.riksdo.tube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.riksdo.tube.data.AuthRequest
import com.riksdo.tube.data.RiksdoApiClient
import kotlinx.coroutines.launch
import retrofit2.HttpException

@Composable
fun AuthScreen(onAuthenticated: (String) -> Unit) {
    var registering by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Sign in to keep your RIKSDO AI conversations private.") }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxWidth().padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("RIKSDO AI", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
        Text(
            if (registering) "Create your free account" else "Welcome back",
            color = Color(0xFF61D9E8),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF171B2B)),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it.trimStart() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Email address") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Password (at least 10 characters)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                Text(message, color = Color(0xFFB8BDCE), fontSize = 12.sp)
                Button(
                    onClick = {
                        if (email.isBlank() || password.length < 10) {
                            message = "Enter a valid email and a password with at least 10 characters."
                        } else if (!busy) {
                            busy = true
                            message = if (registering) "Creating your account…" else "Signing in…"
                            scope.launch {
                                try {
                                    val credentials = AuthRequest(email.trim(), password)
                                    val result = if (registering) {
                                        RiksdoApiClient.service.register(credentials)
                                    } else {
                                        RiksdoApiClient.service.login(credentials)
                                    }
                                    RiksdoApiClient.authToken = result.token
                                    onAuthenticated(result.token)
                                } catch (error: HttpException) {
                                    message = when (error.code()) {
                                        400 -> "Please check your email and password. Password must be at least 10 characters."
                                        401 -> "Email or password is incorrect."
                                        409 -> "An account with this email already exists. Sign in instead."
                                        429 -> "Too many failed sign-in attempts. Please wait 15 minutes before trying again."
                                        503 -> "Account service is temporarily unavailable."
                                        else -> "Account request failed (HTTP ${error.code()}). Please try again."
                                    }
                                } catch (_: Exception) {
                                    message = "Could not connect. Check your internet connection and try again."
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (busy) "Please wait…" else if (registering) "Create account" else "Sign in")
                }
                TextButton(
                    onClick = {
                        registering = !registering
                        message = if (registering) "Create an account using your email address."
                            else "Sign in to your existing account."
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (registering) "Already have an account? Sign in" else "New to RIKSDO? Create an account")
                }
            }
        }
        Text(
            "Your password is stored as a one-way BCrypt hash. Your session token is stored encrypted on this device.",
            color = Color(0xFF8F96AA),
            fontSize = 11.sp
        )
    }
}
