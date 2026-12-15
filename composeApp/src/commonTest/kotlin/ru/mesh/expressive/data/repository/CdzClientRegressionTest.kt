package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.remote.ApiResponse
import ru.mesh.expressive.data.remote.urlEncodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CdzClientRegressionTest {
    @Test
    fun ambiguousFailureNeverReplaysMutation() {
        for (code in listOf(0, 429, 500, 502, 503, 504)) {
            assertFalse(shouldRetryCdzRequest(code, readOnly = false))
        }
        assertTrue(shouldRetryCdzRequest(500, readOnly = true))
    }

    @Test
    fun failedAndMalformedHistoryResponsesAreNotEmptyHistory() {
        for (response in listOf(ApiResponse<String>(503), ApiResponse(200, "not json"), ApiResponse(200, ""))) {
            assertFailsWith<CdzSolveException> { response.requireCdzObject("История") }
        }
        assertEquals(1, ApiResponse(200, """{"attempts":[]}""").requireCdzObject("История").size)
    }

    @Test
    fun launcherPreservesExistingQueryAndFragment() {
        val page = "https://example.test/exam/challenge/42?x=1#task"
        val launch = "https://example.test/start?activity_url=${urlEncodeUtf8(page)}&k=a%2Bb&k=c#outer"
        assertEquals("https://example.test/exam/challenge/42?x=1&k=a%2Bb&k=c#task", CdzSolveClient.derivePageUrl(launch))
    }
}
