package cn.gdmuayn.campus

import android.webkit.WebViewClient
import org.junit.Assert.*
import org.junit.Test

class SchoolAccessTest {
    @Test fun onlyTransportErrorsSuggestAccess() {
        for (error in listOf(WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_CONNECT,
            WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_IO)) {
            assertEquals(AccessIssue.OFF_CAMPUS_POSSIBLE, accessIssue(LinkState.ONLINE,error))
            assertEquals(AccessIssue.OFFLINE,accessIssue(LinkState.OFFLINE,error))
            assertEquals(AccessIssue.CAPTIVE,accessIssue(LinkState.CAPTIVE,error))
            assertEquals(AccessIssue.UNREACHABLE,accessIssue(LinkState.UNCERTAIN,error))
        }
        assertEquals(AccessIssue.OFF_CAMPUS_POSSIBLE,accessIssue(LinkState.ONLINE,http=0))
        assertEquals(AccessIssue.OFFLINE,accessIssue(LinkState.OFFLINE,http=0))
        assertEquals(AccessIssue.OTHER,accessIssue(LinkState.ONLINE,WebViewClient.ERROR_BAD_URL))
    }
    @Test fun doNotTreatHttpTlsOrAuthenticationAsVpnFailure() {
        for(link in LinkState.entries) {
            assertEquals(AccessIssue.TLS,accessIssue(link,WebViewClient.ERROR_FAILED_SSL_HANDSHAKE))
            assertEquals(AccessIssue.PERMISSION,accessIssue(link,http=403))
            for(status in listOf(401,901))assertEquals(AccessIssue.AUTH,accessIssue(link,http=status))
            for(status in listOf(429,500,503,504))assertEquals(AccessIssue.SERVICE,accessIssue(link,http=status))
            for(status in listOf(302,404,400))assertEquals(AccessIssue.OTHER,accessIssue(link,http=status))
        }
    }
    @Test fun oneReturnPerSuccessfulLaunchOnly() {
        for(state in ClientState.entries){
            val handoff=SchoolReturn()
            handoff.pause()
            assertFalse(handoff.resume())
            handoff.arm(state)
            handoff.pause()
            assertEquals(state==ClientState.READY,handoff.resume())
            handoff.pause()
            assertFalse(handoff.resume())
        }
        val noPause=SchoolReturn()
        noPause.arm(ClientState.READY)
        assertFalse(noPause.resume())
    }
}
