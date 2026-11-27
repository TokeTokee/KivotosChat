package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
class PrivateDesktopTest {
 private val host=ApiConfig(baseUrl="https://example.test/assistant",apiKey="h".repeat(32),model="openclaw/main")
 private val guest=ApiConfig(baseUrl="https://example.test/assistant-vm",apiKey="g".repeat(32),model="openclaw/main")
 private fun invalid(block:()->Unit){try{block();fail("Invalid environment draft accepted")}catch(_:IllegalArgumentException){}}
 @Test fun sameComputerCannotBeSavedAsPrivateEnvironment(){invalid{privateDesktopDraft(guest.copy(baseUrl=host.baseUrl),host)}}
 @Test fun endpointComparisonNormalizesCasePortAndTrailingVersion(){assertEquals(privateDesktopEndpoint(host),privateDesktopEndpoint(host.copy(baseUrl="https://EXAMPLE.TEST:443/assistant/v1/")))}
 @Test fun noHostCredentialReuse(){invalid{privateDesktopDraft(guest.copy(apiKey=host.apiKey),host)}}
 @Test fun unsafeOrIncompleteEndpointAndTokenAreRejected(){invalid{privateDesktopDraft(guest.copy(baseUrl="http://example.test/vm"),host)};invalid{privateDesktopDraft(guest.copy(apiKey="short"),host)};invalid{privateDesktopDraft(guest.copy(model="openclaw/desktopwork"),host)}}
 @Test fun validDraftDoesNotModifyCurrentConnectionAndHasNoIntentModel(){val original=host.copy();val result=privateDesktopDraft(guest.copy(intentModel="unused",streaming=true),host);assertEquals(original,host);assertEquals(guest.copy(streaming=false),result)}
 @Test fun savedDraftNeverClaimsActiveGuestOrVerifiedConnection(){assertTrue(privateDesktopPreparationStatus(false).contains("等待"));assertTrue(privateDesktopPreparationStatus(true).contains("尚未激活"));assertTrue(privateDesktopPreparationStatus(true).contains("未核验"))}
}
