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
}
