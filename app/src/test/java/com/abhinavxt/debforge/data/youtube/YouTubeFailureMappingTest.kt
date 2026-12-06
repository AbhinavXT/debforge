package com.abhinavxt.debforge.data.youtube

import org.junit.Assert.assertTrue
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.junit.Test

class YouTubeFailureMappingTest {
    @Test fun ageGateIsSignInRequired() =
        assertTrue(mapYouTubeFailure(AgeRestrictedContentException("age")) is YouTubeException.SignInRequired)

    @Test fun botCheckIsNotAboutTheVideo() =
        assertTrue(mapYouTubeFailure(SignInConfirmNotBotException("bot")) is YouTubeException.Blocked)

    @Test fun captchaIsNotAboutTheVideo() =
        assertTrue(mapYouTubeFailure(ReCaptchaException("429", "https://www.youtube.com")) is YouTubeException.Blocked)

    @Test fun logLineHasClassesAndNoUrls() {
        val line = describeYouTubeFailure(RuntimeException("GET https://x.test/a?sig=SECRET failed", java.io.IOException("boom")))
        assertTrue(line, line.startsWith("java.lang.RuntimeException: GET <url> failed"))
        assertTrue(line, "SECRET" !in line && "java.io.IOException" in line)
    }
}
