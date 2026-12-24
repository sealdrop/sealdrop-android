package io.sealdrop.app.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlValidatorTest {
    @Test
    fun acceptsHttpsAndLocalDevOrigins() {
        assertEquals("https://sealdrop.io", ServerUrlValidator.normalize("https://sealdrop.io/").getOrThrow())
        assertEquals("https://drop.example.com:8443", ServerUrlValidator.normalize(" https://drop.example.com:8443 ").getOrThrow())
        assertEquals("http://10.0.2.2:8787", ServerUrlValidator.normalize("http://10.0.2.2:8787").getOrThrow())
        assertEquals("http://localhost:8787", ServerUrlValidator.normalize("http://localhost:8787/").getOrThrow())
        assertEquals("http://127.0.0.1:8787", ServerUrlValidator.normalize("http://127.0.0.1:8787").getOrThrow())
    }

    @Test
    fun rejectsInsecureRemoteHttpAndMalformedUrls() {
        assertTrue(ServerUrlValidator.normalize("http://sealdrop.io").isFailure)
        assertTrue(ServerUrlValidator.normalize("https://sealdrop.io/api").isFailure)
        assertTrue(ServerUrlValidator.normalize("https://user:pass@sealdrop.io").isFailure)
        assertTrue(ServerUrlValidator.normalize("https://sealdrop.io?foo=bar").isFailure)
        assertTrue(ServerUrlValidator.normalize("ftp://sealdrop.io").isFailure)
        assertTrue(ServerUrlValidator.normalize("https://sealdrop.io:99999").isFailure)
        assertTrue(ServerUrlValidator.normalize("https://sealdrop.io:0").isFailure)
        assertTrue(ServerUrlValidator.normalize("").isFailure)
    }
}
