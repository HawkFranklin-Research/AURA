package com.hawkfranklin.aura.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuraLinkProtocolTest {
  @Test
  fun parsesQrPairingUriWithDefaultSignal() {
    val parsed = LinkTarget.parse("aura-link://pair?v=1&s=abc123&k=secret456")
    assertEquals("abc123", parsed?.sessionId)
    assertEquals("secret456", parsed?.pairSecret)
    assertEquals(DEFAULT_SIGNAL_URL, parsed?.signalUrl)
  }

  @Test
  fun parsesQrPairingUriWithCustomSignal() {
    val parsed =
      LinkTarget.parse("aura-link://pair?v=1&s=abc123&k=secret456&sig=wss%3A%2F%2Fcustom.example")
    assertEquals("wss://custom.example", parsed?.signalUrl)
  }

  @Test
  fun parsesSixCharManualCodeWithSpaces() {
    val parsed = LinkTarget.parse("2b5 ya8")
    assertEquals("2B5YA8", parsed?.pairCode)
    assertNull(parsed?.sessionId)
  }

  @Test
  fun rejectsInvalidInput() {
    assertNull(LinkTarget.parse("https://example.com"))
    assertNull(LinkTarget.parse("12345"))
  }
}
