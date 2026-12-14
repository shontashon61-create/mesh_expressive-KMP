package ru.mesh.expressive.data.remote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import ru.mesh.expressive.data.local.MemorySettings
import ru.mesh.expressive.data.local.SessionManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic provider responses only. No native presenter, credentials, browser or network. */
class IosSystemLoginTest {
    private val vault = MemorySettings()
    private val session = SessionManager(MemorySettings(), vault)
    private val stages = mutableListOf<SystemLoginStage>()
    private var exchanges = 0
    private val moscow = RegionRegistry.MOSCOW
    private fun request(state: String, college: Boolean = false) =
        OAuthManager.buildMosOAuthUrlString(college, "test-client", state, "test-challenge")
    private fun reply(state: String) = OAuthManager.REDIRECT_URI + "?state=$state&code=synthetic"

    private suspend fun attempt(
        region: RegionConfig = moscow,
        state: String = "first",
        url: String = request(state),
        hasVerifier: Boolean = true,
        timeout: Long = 5_000,
        failExchange: Boolean = false,
        present: (suspend (String) -> Result<String>)? = { Result.success(reply(state)) }
    ): SystemLoginStage {
        val generation = session.oauthAttemptGeneration + 1
        session.oauthAttemptGeneration = generation
        val result = runIosSystemLogin(
            region, session, generation,
            prepare = {
                session.oauthState = state
                session.oauthCodeVerifier = if (hasVerifier) "synthetic-verifier" else null
                Result.success(url)
            },
            exchange = {
                exchanges++
                if (failExchange) error("provider-response-must-not-be-displayed")
                session.authToken = "synthetic-session"
                Result.success("synthetic-session")
            },
            show = { stages.add(it) },
            present = present, windowTimeoutMs = timeout
        )
        stages.add(result)
        return result
    }

    private fun closed() {
        assertNull(session.oauthState)
        assertNull(session.oauthCodeVerifier)
    }

    @Test fun successHasThreeProgressStatesAndConfirmedFinish() = runBlocking {
        assertEquals(SystemLoginStage.FINISHED, attempt())
        assertEquals(listOf(SystemLoginStage.PREPARING, SystemLoginStage.WAITING,
            SystemLoginStage.CHECKING, SystemLoginStage.FINISHED), stages)
        assertTrue(stages.all { it.busy })
        assertEquals(1, exchanges)
        closed()
    }

    @Test fun userCancellationIsNotAnErrorAndRetryCanFinish() = runBlocking {
        val cancelled = attempt { Result.failure(SystemWindowCancelled()) }
        assertEquals(SystemLoginStage.CANCELLED, cancelled)
        assertFalse(cancelled.busy)
        assertEquals(0, exchanges)
        closed()
        assertEquals(SystemLoginStage.FINISHED, attempt(state = "second"))
        assertEquals(1, exchanges)
    }

    @Test fun timeoutTearsDownWindowAndStateThenRetrySucceeds() = runBlocking {
        var open = false
        val result = attempt(timeout = 100) {
            open = true
            try { awaitCancellation() } finally { open = false }
        }
        assertEquals(SystemLoginStage.TIMED_OUT, result)
        assertFalse(open)
        assertFalse(result.busy)
        assertEquals(0, exchanges)
        closed()
        assertEquals(SystemLoginStage.FINISHED, attempt(state = "retry"))
    }

    @Test fun navigatingBackCancelsAndCleansTheActiveWindow() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var stopped = false
        val job = launch {
            attempt {
                started.complete(Unit)
                try { awaitCancellation() } finally { stopped = true }
            }
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(stopped)
        assertEquals(0, exchanges)
        closed()
    }

    @Test fun lateCallbackDoesNotClearNextAttempt() = runBlocking {
        val result = attempt {
            session.oauthAttemptGeneration++
            session.oauthState = "new-attempt"
            session.oauthCodeVerifier = "new-verifier"
            Result.success(reply("first"))
        }
        assertEquals(SystemLoginStage.CANCELLED, result)
        assertEquals("new-attempt", session.oauthState)
        assertEquals("new-verifier", session.oauthCodeVerifier)
        assertEquals(0, exchanges)
    }

    @Test fun incorrectOrRepeatedStateAndForeignCallbacksDoNotReachExchange() = runBlocking {
        for (uri in listOf(reply("old"), reply("first") + "&state=first",
            OAuthManager.REDIRECT_URI_PO + "?state=first&code=synthetic",
            OAuthManager.REDIRECT_URI + "?state=first", reply("first") + "&code=other",
            OAuthManager.REDIRECT_URI + "/other?state=first&code=synthetic")) {
            assertEquals(SystemLoginStage.INVALID_RESPONSE, attempt { Result.success(uri) })
            closed()
        }
        assertEquals(0, exchanges)
    }

    @Test fun missingPresenterAndProviderDenialOfferRetryWithoutLeakingRawText() = runBlocking {
        assertEquals(SystemLoginStage.WINDOW_UNAVAILABLE, attempt(present = null))
        val rejected = attempt { Result.success(OAuthManager.REDIRECT_URI +
            "?state=first&error=access_denied&error_description=private-example") }
        assertEquals(SystemLoginStage.REJECTED, rejected)
        assertEquals(0, exchanges)
        assertFalse(rejected.detail.contains("private-example"))
        assertFalse(rejected.busy)
        closed()
        assertEquals(SystemLoginStage.REJECTED, attempt(failExchange = true))
        assertFalse(stages.any { it.detail.contains("provider-response") })
        closed()
    }

    @Test fun wrongServiceOrMissingPkceNeverOpensWindow() = runBlocking {
        val before = request("first")
        for (url in listOf(before.replace("login.mos.ru", "other.example"),
            before.replace("https://", "http://"), before.replace("S256", "other"),
            request("first", true))) {
            assertEquals(SystemLoginStage.INVALID_RESPONSE, attempt(url = url))
            closed()
        }
        assertEquals(SystemLoginStage.INVALID_RESPONSE, attempt(hasVerifier = false))
        assertFalse(stages.contains(SystemLoginStage.WAITING))
        assertEquals(0, exchanges)
    }

    @Test fun collegeHasItsOwnCallback() = runBlocking {
        assertEquals(SystemLoginStage.FINISHED,
            attempt(RegionRegistry.MOSCOW_COLLEGE, url = request("first", true)) {
                Result.success(OAuthManager.REDIRECT_URI_PO + "?state=first&code=synthetic")
            })
        closed()
    }

    @Test fun esiaUsesItsExistingDelegatedContract() = runBlocking {
        val base = GosuslugiAuthManager.REDIRECT_URI
        val url = GosuslugiAuthManager.AUTHORIZE_ENDPOINT +
            "?redirect_uri=" + urlEncodeUtf8(base) + "&state=first&code_challenge=test&code_challenge_method=S256"
        assertEquals(SystemLoginStage.FINISHED, attempt(RegionRegistry.GOSUSLUGI_RF, url = url) {
            Result.success("$base?state=first&fat_code=synthetic")
        })
        closed()
    }

    @Test fun regionalGatewayDoesNotPretendToSupportPkce() = runBlocking {
        val region = RegionRegistry.PRESET_REGIONS.first { it.isRegionalFgisMesh }
        val base = region.deeplinkScheme + "://authRegionRedirect"
        for (method in listOf("esia", "kauth")) {
            val url = region.authBaseUrl + "/v3/auth/$method/login?redirect_url=" + urlEncodeUtf8(base) + "&state=first"
            assertEquals(SystemLoginStage.FINISHED, attempt(region, url = url, hasVerifier = false) {
                Result.success("$base?state=first&code=synthetic")
            })
            closed()
        }
    }

    @Test fun droppedSessionWriteNeverReportsSuccess() = runBlocking {
        vault.ignoreWrite = "auth_token"
        assertEquals(SystemLoginStage.STORAGE, attempt())
        assertFalse(session.isLoggedIn)
        closed()
    }
}
