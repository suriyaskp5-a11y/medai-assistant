package com.medai.assistant.data.api

import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * Render's free tier puts the backend to sleep after ~15 minutes without traffic, and the next
 * request then waits 30-60 s for a cold start. While the app is on screen we hit the cheap
 * /health endpoint every [INTERVAL_MS] so the server stays warm.
 *
 * - The first ping happens immediately, so the server starts waking up while the user is still
 *   on the login screen / typing their first question.
 * - /health never touches Gemini.
 * - Call [run] from `repeatOnLifecycle(STARTED)`: pings stop when the app goes to the background,
 *   so we do not burn free-tier hours or battery while nobody is using the app.
 */
@Singleton
class ServerKeepAlive @Inject constructor(private val api: MedAiApi) {

    suspend fun run() {
        while (true) {
            try {
                api.health()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline or server still booting: ignore, we simply try again next round.
            }
            delay(INTERVAL_MS)
        }
    }

    private companion object {
        const val INTERVAL_MS = 10 * 60 * 1000L
    }
}
