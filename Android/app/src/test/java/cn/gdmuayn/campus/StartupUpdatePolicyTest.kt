package cn.gdmuayn.campus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StartupUpdatePolicyTest {
    @Test fun oncePerLaunchAndOnlyWhenHomeIsClear(){
        val gate=StartupUpdatePolicy()
        assertFalse(gate.begin(false))
        assertTrue(gate.begin(true))
        assertFalse(gate.begin(true))
        assertFalse(gate.claim(true,false,true))
        assertFalse(gate.claim(false,true,true))
        assertFalse(gate.claim(true,true,false))
        assertTrue(gate.claim(true,true,true))
        assertFalse(gate.claim(true,true,true))
    }
    @Test fun manualEntryAlwaysWins(){
        val gate=StartupUpdatePolicy()
        gate.silence()
        assertFalse(gate.begin(true))
        assertFalse(gate.claim(true,true,true))
        val inflight=StartupUpdatePolicy()
        assertTrue(inflight.begin(true))
        inflight.silence()
        assertFalse(inflight.claim(true,true,true))
    }
    @Test fun channelsAreRememberedWithSafeDefaults(){
        assertEquals("stable",updateChannel(null,false))
        assertEquals("beta",updateChannel("invalid",true))
        assertEquals("beta",updateChannel("beta",false))
        assertEquals("stable",updateChannel("stable",true))
    }
    @Test fun edgeRequiresTheOriginalServerAndExplicitOptIn(){
        val hash="7".repeat(64)
        val direct=UPDATE_ORIGIN+"/v1/apk/"+hash
        assertTrue(cdnEnabled(UPDATE_ORIGIN,"cdn-v1"))
        assertFalse(cdnEnabled(UPDATE_ORIGIN,null))
        assertFalse(cdnEnabled(UPDATE_ORIGIN,"cdn-v2"))
        assertFalse(cdnEnabled("https://example.org","cdn-v1"))
        assertEquals(listOf(direct),apkSources(UPDATE_ORIGIN,hash,false))
        assertEquals(listOf("https://dl.gdmu.naiwa.org.cn/v1/apk/"+hash+".apk",direct),apkSources(UPDATE_ORIGIN,hash,true))
        assertEquals(1,apkSources("http://127.0.0.1:18781",hash,true).size)
        assertThrows(IllegalArgumentException::class.java){apkSources(UPDATE_ORIGIN,"../apk",true)}
    }
    @Test fun verificationFailureRetriesOriginOnlyOnce(){
        val calls=mutableListOf<String>()
        val urls=listOf("edge","origin")
        runBlocking{
            val result=firstVerified(urls){name->
                calls+=name
                require(name!="edge"){"synthetic digest mismatch"}
                "valid"
            }
            assertEquals("valid",result)
            assertEquals(urls,calls)
            calls.clear()
            assertTrue(runCatching{firstVerified<Unit>(urls){calls+=it;error("offline")}}.isFailure)
            assertEquals(urls,calls)
            calls.clear()
            firstVerified(urls){calls+=it}
            assertEquals(listOf("edge"),calls)
        }
    }
    @Test fun cancellationIsNeverRetried(){
        val calls=mutableListOf<String>()
        assertThrows(CancellationException::class.java){
            runBlocking{firstVerified<Unit>(listOf("edge","origin")){calls+=it;throw CancellationException()}}
        }
        assertEquals(listOf("edge"),calls)
    }
}
