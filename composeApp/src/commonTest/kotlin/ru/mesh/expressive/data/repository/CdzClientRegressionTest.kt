package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.remote.ApiResponse
import ru.mesh.expressive.data.remote.urlEncodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

class CdzClientRegressionTest {
    @Test
    fun ambiguousFailureNeverReplaysMutation() {
        for (code in listOf(0, 422, 429, 500, 502, 503, 504)) {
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

    @Test
    fun rejectedLaunchIsClassifiedWithoutEchoingTheResponse() {
        for (detail in listOf(
            """{"status":422,"message":"Ссылка по которой...", "exception":"internal-fixture"}""",
            """{"message":"Invalid launch link: internal-fixture"}""",
            "Неверная ссылка internal-fixture",
        )) {
            val failure = assertFailsWith<CdzSolveException> {
                ApiResponse<String>(422, errorText = detail).requireStartedCdzAttempt()
            }
            assertTrue(failure.launchLinkRejected)
            assertTrue(failure.message.orEmpty().contains("422"))
            assertFalse(failure.message.orEmpty().contains("internal-fixture"))
            assertFalse(failure.message.orEmpty().contains('{'))
        }
    }

    @Test
    fun ambiguousFailureOrUnrelatedRefusalDoesNotRequestAnotherLaunch() {
        for ((status, body) in listOf(
            0 to "internal-fixture", 503 to """{"message":"Ссылка internal-fixture"}""",
            422 to """{"exception":"internal-fixture","message":"Попытки закончились"}""",
            422 to """{"message":"blink internal-fixture"}""",
            422 to """{"broken":"Ссылка internal-fixture""",
        )) {
            val failure = assertFailsWith<CdzSolveException> {
                ApiResponse<String>(status, errorText = body).requireStartedCdzAttempt()
            }
            assertFalse(failure.launchLinkRejected)
            assertFalse(failure.message.orEmpty().contains("internal-fixture"))
        }
        assertFailsWith<CdzSolveException> { ApiResponse(200, "{}").requireStartedCdzAttempt() }
        assertEquals(1, ApiResponse(200, """{"challenge_attempt_id":7}""").requireStartedCdzAttempt().size)
    }

    @Test
    fun onlyFreshLaunchForTheSameChallengeCanReplaceTheCurrentOne() {
        val page = "https://uchebnik.mos.ru/exam/challenge/42"
        val current = "$page?registration=old"
        val fresh = "https://school.mos.ru/launch?activity_url=" + urlEncodeUtf8(page) + "&registration=new"
        assertEquals(fresh, renewedCdzLaunch(current, fresh))
        assertEquals("$page?registration=new", renewedCdzLaunch(current, "$page?registration=new"))
        for (candidate in listOf(
            null, "", current, "$current#fragment", page, "$page/attempt/3?registration=new",
            "https://uchebnik.mos.ru/exam/challenge/43?registration=new&ref=$page",
            "https://example.test/exam/challenge/42?registration=new",
        )) assertNull(renewedCdzLaunch(current, candidate))
    }

    @Test
    fun decodedActorIsNotDecodedTwiceAndLegacyDoubleEncodingStillWorks() {
        val json = """{"name":"foo+bar%20"}"""
        assertEquals(json, cdzActorFromDecodedParam(json))
        assertEquals(json, cdzActorFromDecodedParam(urlEncodeUtf8(json)))
        assertNull(cdzActorFromDecodedParam(""))
    }
}
