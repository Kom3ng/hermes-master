package moe.okay.hermes_master.core.network

import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.NodeKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesCleartextPolicyTest {

    @Test
    fun encryptedUrlsAreAlwaysAllowedRegardlessOfCleartextToggle() {
        val httpsNode = GatewayNodeConfig(
            id = "tailnet-https",
            name = "Tailnet Proxy",
            baseUrl = "https://hermes.tailnet.ts.net",
            kind = NodeKind.TAILSCALE,
            allowInsecureCleartext = false,
        )

        assertTrue(HermesCleartextPolicy.check(httpsNode, "https://hermes.tailnet.ts.net/api/health") is CleartextPolicyDecision.Allowed)
        assertTrue(HermesCleartextPolicy.check(httpsNode, "wss://hermes.tailnet.ts.net/api/ws") is CleartextPolicyDecision.Allowed)
    }

    @Test
    fun cleartextUrlsRequirePerNodeOptIn() {
        val blockedLan = GatewayNodeConfig(
            id = "lan-blocked",
            name = "Home Server",
            baseUrl = "http://192.168.1.20:9119",
            kind = NodeKind.LAN,
            allowInsecureCleartext = false,
        )
        val blockedDecision = HermesCleartextPolicy.check(blockedLan)
        assertTrue(blockedDecision is CleartextPolicyDecision.Blocked)
        val reason = (blockedDecision as CleartextPolicyDecision.Blocked).reason
        assertTrue(reason.contains("Home Server"))
        assertTrue(
            HermesCleartextPolicy.check(blockedLan, "ws://192.168.1.20:9119/api/ws") is CleartextPolicyDecision.Blocked,
        )

        val allowedLan = blockedLan.copy(allowInsecureCleartext = true)
        assertTrue(HermesCleartextPolicy.check(allowedLan) is CleartextPolicyDecision.Allowed)
        assertTrue(
            HermesCleartextPolicy.check(allowedLan, "ws://192.168.1.20:9119/api/ws") is CleartextPolicyDecision.Allowed,
        )
    }

    @Test
    fun isLoopbackOrPrivateHostCoversLoopbackLanTailscaleAndPublicHosts() {
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("localhost"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("127.0.0.1"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("[::1]"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("10.0.2.2"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("192.168.31.12"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("172.16.10.4"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("172.31.255.1"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("100.64.0.1"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("100.101.202.5"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("workstation.tailnet.ts.net"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("mac-studio.local"))
        assertTrue(HermesCleartextPolicy.isLoopbackOrPrivateHost("hermes-box"))

        assertFalse(HermesCleartextPolicy.isLoopbackOrPrivateHost("172.32.0.1"))
        assertFalse(HermesCleartextPolicy.isLoopbackOrPrivateHost("100.128.0.1"))
        assertFalse(HermesCleartextPolicy.isLoopbackOrPrivateHost("8.8.8.8"))
        assertFalse(HermesCleartextPolicy.isLoopbackOrPrivateHost("api.example.com"))
    }
}
