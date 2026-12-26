package cc.catsuki.nekoplay

import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64
import kotlin.random.Random

/**
 * X25519（RFC 7748）纯 Kotlin 实现，照 TweetNaCl 的 crypto_scalarmult 移植；iOS 也能用。
 * 只用来给「逐账号凭据迁移」把密文绑到接收设备的公钥上。
 */
object X25519 {
    private fun gf() = LongArray(16)
    private val K121665 = LongArray(16).also { it[0] = 0xDB41; it[1] = 1 }
    val BASE = ByteArray(32).also { it[0] = 9 }

    private fun car(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) o[i + 1] += c - 1 else o[0] += 38 * (c - 1)
            o[i] -= c shl 16
        }
    }
    private fun sel(p: LongArray, q: LongArray, b: Int) {
        val c = (b - 1).toLong().inv()
        for (i in 0 until 16) { val t = c and (p[i] xor q[i]); p[i] = p[i] xor t; q[i] = q[i] xor t }
    }
    private fun pack(n: LongArray): ByteArray {
        val m = gf(); val t = n.copyOf()
        car(t); car(t); car(t)
        repeat(2) {
            m[0] = t[0] - 0xffed
            for (i in 1 until 15) { m[i] = t[i] - 0xffff - ((m[i - 1] shr 16) and 1); m[i - 1] = m[i - 1] and 0xffff }
            m[15] = t[15] - 0x7fff - ((m[14] shr 16) and 1)
            val b = ((m[15] shr 16) and 1).toInt()
            m[14] = m[14] and 0xffff
            sel(t, m, 1 - b)
        }
        return ByteArray(32).also { o -> for (i in 0 until 16) { o[2 * i] = (t[i] and 0xff).toByte(); o[2 * i + 1] = ((t[i] shr 8) and 0xff).toByte() } }
    }
    private fun unpack(n: ByteArray): LongArray = gf().also { o ->
        for (i in 0 until 16) o[i] = (n[2 * i].toLong() and 0xff) + ((n[2 * i + 1].toLong() and 0xff) shl 8)
        o[15] = o[15] and 0x7fff
    }
    private fun add(o: LongArray, a: LongArray, b: LongArray) { for (i in 0 until 16) o[i] = a[i] + b[i] }
    private fun sub(o: LongArray, a: LongArray, b: LongArray) { for (i in 0 until 16) o[i] = a[i] - b[i] }
    private fun mul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) for (j in 0 until 16) t[i + j] += a[i] * b[j]
        for (i in 0 until 15) t[i] += 38 * t[i + 16]
        for (i in 0 until 16) o[i] = t[i]
        car(o); car(o)
    }
    private fun sq(o: LongArray, a: LongArray) = mul(o, a, a)
    private fun inv(i: LongArray): LongArray {
        val c = i.copyOf()
        for (a in 253 downTo 0) { sq(c, c); if (a != 2 && a != 4) mul(c, c, i) }
        return c
    }

    /** q = n · p（n 是 32 字节私钥，p 是 32 字节公钥 / 点） */
    fun scalarMult(n: ByteArray, p: ByteArray): ByteArray {
        require(n.size == 32 && p.size == 32)
        val z = n.copyOf()
        z[31] = ((n[31].toInt() and 127) or 64).toByte()
        z[0] = (z[0].toInt() and 248).toByte()
        val x = unpack(p)
        val a = gf(); val b = x.copyOf(); val c = gf(); val d = gf(); val e = gf(); val f = gf()
        a[0] = 1; d[0] = 1
        for (i in 254 downTo 0) {
            val r = ((z[i shr 3].toInt() and 0xff) shr (i and 7)) and 1
            sel(a, b, r); sel(c, d, r)
            add(e, a, c); sub(a, a, c); add(c, b, d); sub(b, b, d); sq(d, e); sq(f, a); mul(a, c, a); mul(c, b, e)
            add(e, a, c); sub(a, a, c); sq(b, a); sub(c, d, f); mul(a, c, K121665); add(a, a, d); mul(c, c, a); mul(a, d, f); mul(d, b, x); sq(b, e)
            sel(a, b, r); sel(c, d, r)
        }
        val out = gf(); mul(out, a, inv(c))
        return pack(out)
    }

    fun publicKey(priv: ByteArray) = scalarMult(priv, BASE)
    fun newPrivate(): ByteArray = Random.nextBytes(32)
}

/**
 * 绑定接收设备的信封：发送方用一次性密钥和接收方公钥做 X25519，HMAC-SHA256 派生 AES-256 和 MAC 密钥。
 * 只有持有对应私钥的那台设备能打开；中间的插件和服务器只看到密文。
 */
object DeviceBox {
    private fun b64(b: ByteArray) = Base64.encode(b)
    private fun unb64(s: String) = Base64.decode(s)
    private fun keys(shared: ByteArray, epk: ByteArray, to: ByteArray): Pair<ByteArray, ByteArray> {
        val prk = Sha.hmac("sha256", "nekoplay-devicebox-v1".encodeToByteArray(), shared + epk + to)
        return Sha.hmac("sha256", prk, byteArrayOf(1)) to Sha.hmac("sha256", prk, byteArrayOf(2))
    }
    fun fingerprint(pub: ByteArray) = Sha.hex(Sha.sha256(pub)).take(16)

    fun seal(plain: ByteArray, to: ByteArray): JSONObject {
        val esk = X25519.newPrivate(); val epk = X25519.publicKey(esk)
        val (k, mk) = keys(X25519.scalarMult(esk, to), epk, to)
        val iv = Random.nextBytes(16)
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), IvParameterSpec(iv)) }
        val ct = c.doFinal(plain)
        val mac = Sha.hmac("sha256", mk, epk + iv + ct)
        return JSONObject().put("alg", "x25519-aes256cbc-hs256").put("to", fingerprint(to)).put("epk", b64(epk)).put("iv", b64(iv))
            .put("data", b64(ct)).put("mac", b64(mac))
    }

    /** 打不开（不是给本机的、被改过）抛异常 */
    fun open(box: JSONObject, priv: ByteArray): ByteArray {
        val pub = X25519.publicKey(priv)
        if (box.optString("to") != fingerprint(pub)) throw SourceError("这份数据是给另一台设备的", ErrCode.INVALID)
        val epk = unb64(box.getString("epk")); val iv = unb64(box.getString("iv")); val ct = unb64(box.getString("data"))
        val (k, mk) = keys(X25519.scalarMult(priv, epk), epk, pub)
        if (!Sha.hmac("sha256", mk, epk + iv + ct).contentEquals(unb64(box.getString("mac")))) throw SourceError("数据已损坏或被改过", ErrCode.INVALID)
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), IvParameterSpec(iv)) }
        return c.doFinal(ct)
    }
}
