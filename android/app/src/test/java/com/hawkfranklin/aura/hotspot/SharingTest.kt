package com.hawkfranklin.aura.hotspot

import com.hawkfranklin.aura.inference.LocalInferenceCoordinator
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class SharingTest {
  private var now = 0L
  private var request: Approval? = null
  private val manager = PairingManager({ now }) { approval, _ -> request = approval }
  private val ip = "192.168.1.17"

  @Test
  fun approvalBindsOneClientAndCanBeRevoked() {
    val ticket = manager.begin(ip)
    val poll = ticket.getValue("poll")
    assertFalse(manager.authorized(ip, poll))
    assertEquals("waiting", manager.poll(ip, poll)["status"])
    assertThrows(ApiError::class.java) { manager.poll(ip, ticket.getValue("code")) }
    assertThrows(ApiError::class.java) { manager.poll("192.168.1.18", poll) }
    manager.decide(request!!.id, true)
    val token = manager.poll(ip, poll).getValue("token")
    assertThrows(ApiError::class.java) { manager.poll(ip, poll) }
    now += 130_000
    assertTrue(manager.authorized(ip, token))
    assertFalse(manager.authorized("192.168.1.19", token))
    manager.revoke()
    assertFalse(manager.authorized(ip, token))
  }

  @Test
  fun staleApprovalAndTimeoutCannotIssueKeys() {
    val old = manager.begin(ip)
    val id = request!!.id
    manager.decide(id, false)
    assertThrows(ApiError::class.java) { manager.poll(ip, old.getValue("poll")) }
    now += 3000
    val current = manager.begin(ip)
    manager.decide(id, true)
    assertEquals("waiting", manager.poll(ip, current.getValue("poll"))["status"])
    now += 120_000
    assertThrows(ApiError::class.java) { manager.poll(ip, current.getValue("poll")) }
  }

  @Test
  fun exclusiveOwnershipSurvivesRepeatedCallback() {
    val first = requireNotNull(LocalInferenceCoordinator.enter())
    val second = requireNotNull(LocalInferenceCoordinator.enter())
    first()
    first()
    assertFalse(LocalInferenceCoordinator.reserve())
    second()
    assertTrue(LocalInferenceCoordinator.reserve())
    try {
      assertNull(LocalInferenceCoordinator.enter())
      assertFalse(LocalInferenceCoordinator.reserve())
    } finally {
      LocalInferenceCoordinator.release()
    }
  }

  @Test
  fun privateSubnetOnly() {
    val network = NetworkBinding("wlan0", InetAddress.getByName(ip) as Inet4Address, 25)
    assertTrue(network.accepts(InetAddress.getByName("192.168.1.18")))
    assertFalse(network.accepts(InetAddress.getByName("192.168.1.129")))
    assertFalse(network.accepts(InetAddress.getByName("127.0.0.1")))
    assertFalse(network.accepts(InetAddress.getByName(ip)))
  }

  @Test
  fun apiAcceptsOneUserTurnAndRejectsForwarding() {
    val json =
      """{"model":"aura","messages":[{"role":"system","content":"Brief"},{"role":"user","content":"Hello"}],"stream":true}"""
    val prompt = Prompt.parse(json.toByteArray(), "aura", false)
    assertTrue(prompt.stream)
    assertEquals("Brief", prompt.system)
    assertThrows(ApiError::class.java) {
      Prompt.parse(json.toByteArray(), "openrouter/free", false)
    }
    assertThrows(ApiError::class.java) {
      Prompt.parse(json.replace("user", "assistant").toByteArray(), "aura", false)
    }
    assertThrows(ApiError::class.java) {
      Prompt.parse(json.replace("stream", "tools").toByteArray(), "aura", false)
    }
  }

  @Test
  fun streamingEscapesNewlinesAndSignalsEnd() {
    val bytes = ByteArrayOutputStream()
    val reply = Reply(bytes)
    val result = Completion("aura")
    reply.event(result.start())
    reply.event(result.delta("你好\nworld"))
    reply.event(result.end("stop"))
    reply.done()
    val wire = bytes.toString("UTF-8")
    assertTrue(wire.contains("你好\\nworld"))
    assertTrue(wire.endsWith("data: [DONE]\n\n"))
    assertEquals(4, wire.lineSequence().count { it.startsWith("data: ") })
  }
}
