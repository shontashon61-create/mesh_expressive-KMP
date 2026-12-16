package ru.mesh.expressive.data.repository

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CdzSolveUrlResolutionTest {

    @Test
    fun challengeOfExtractsChallengeIdFromExamWebtestsAndBareChallengePaths() {
        assertEquals("987654", CdzSolveClient.challengeOf("https://uchebnik.mos.ru/exam/challenge/987654?context=abc"))
        assertEquals("12345", CdzSolveClient.challengeOf("https://uchebnik.mos.ru/webtests/exam/challenge/12345"))
        assertEquals("555", CdzSolveClient.challengeOf("https://uchebnik.mos.ru/challenge/555"))
        assertNull(CdzSolveClient.challengeOf("https://uchebnik.mos.ru/cms/materials/uuid-1/launch"))
    }

    @Test
    fun derivePageUrlPreservesExistingQueryOnActivityUrlWithoutDoubleQuestionMark() {
        val launcher = "https://school.mos.ru/api/launcher/v1/launch" +
            "?activity_url=https%3A%2F%2Fuchebnik.mos.ru%2Fexam%2Fchallenge%2F777%3Fcontext%3Dctx1" +
            "&registration=reg2"
        val derived = CdzSolveClient.derivePageUrl(launcher)
        assertEquals(
            "https://uchebnik.mos.ru/exam/challenge/777?context=ctx1&registration=reg2",
            derived
        )
    }

    @Test
    fun picksTrustedChallengeFromLauncherWithoutNetworking() {
        val page = "https://uchebnik.mos.ru/exam/challenge/57"
        val launch = "https://school.mos.ru/api/launcher/v1/launch?activity_url=" + ru.mesh.expressive.data.remote.urlEncodeUtf8(page)
        assertEquals(page, CdzSolveClient.nativeChallengePage(launch))
        assertEquals("57", CdzSolveClient.challengeOf(page))
    }

    @Test
    fun otherOriginsAndNonChallengePathsAreNotNative() {
        assertNull(CdzSolveClient.nativeChallengePage("https://other.invalid/exam/challenge/12"))
        assertNull(CdzSolveClient.nativeChallengePage("http://uchebnik.mos.ru/exam/challenge/12"))
        assertNull(CdzSolveClient.nativeChallengePage("https://uchebnik.mos.ru:80/exam/challenge/12"))
        assertNull(CdzSolveClient.nativeChallengePage("https://uchebnik.mos.ru/cms/materials/test"))
        assertNull(CdzSolveClient.challengeOf("https://uchebnik.mos.ru/?preview=/exam/challenge/12"))
        assertEquals("12", CdzSolveClient.challengeOf("https://uchebnik.mos.ru:443/challenge/12/"))
    }
}
