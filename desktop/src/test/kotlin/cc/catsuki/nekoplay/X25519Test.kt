package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** 纯 Kotlin X25519：RFC 7748 测试向量 + 和 JDK 的 XDH 对照 */
class X25519Test {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun rfc7748Vectors() {
        assertEquals("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552",
            Sha.hex(X25519.scalarMult(hex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"), hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c"))))
        val a = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val b = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", Sha.hex(X25519.publicKey(a)))
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", Sha.hex(X25519.publicKey(b)))
        val k = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"
        assertEquals(k, Sha.hex(X25519.scalarMult(a, X25519.publicKey(b))))
        assertEquals(k, Sha.hex(X25519.scalarMult(b, X25519.publicKey(a))))
    }

    @Test fun matchesJdk() {
        val kpg = java.security.KeyPairGenerator.getInstance("X25519")
        repeat(20) {
            val mine = X25519.newPrivate()
            val other = kpg.generateKeyPair()
            // JDK 公钥编码是 X.509，最后 32 字节是 u 坐标（小端）
            val otherPub = other.public.encoded.takeLast(32).toByteArray()
            val ka = javax.crypto.KeyAgreement.getInstance("X25519")
            ka.init(other.private)
            val spec = java.security.spec.XECPublicKeySpec(
                java.security.spec.NamedParameterSpec.X25519,
                java.math.BigInteger(1, X25519.publicKey(mine).reversedArray()),
            )
            val myPubJdk = java.security.KeyFactory.getInstance("X25519").generatePublic(spec)
            ka.doPhase(myPubJdk, true)
            assertContentEquals(ka.generateSecret(), X25519.scalarMult(mine, otherPub))
        }
    }

    @Test fun boxesOpenOnlyOnTheRecipient() {
        val me = X25519.newPrivate(); val other = X25519.newPrivate()
        val box = DeviceBox.seal("秘密".encodeToByteArray(), X25519.publicKey(me))
        assertEquals("秘密", DeviceBox.open(box, me).decodeToString())
        assertFailsWith<SourceError> { DeviceBox.open(box, other) }
        val bad = org.json.JSONObject(box.toString()).put("data", kotlin.io.encoding.Base64.encode(ByteArray(32)))
        assertFailsWith<SourceError> { DeviceBox.open(bad, me) }
    }
}
