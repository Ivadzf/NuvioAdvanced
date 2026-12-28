package com.nuvio.app.features.player

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * AirPlay video sender, so an Android phone can send a film to an Apple TV.
 *
 * Adapted from AirPlay.java of MKCinema by Dee Lavish
 * (github.com/itbelikethatbruh/MKCinema), licensed under GPL-3.0 with the
 * additional terms of section 7 of that license; modified December 2026
 * (ported from Java to Kotlin, sender identity changed to Nuvio Advanced,
 * "rate" and "volume" commands added). The protocol steps follow pyatv
 * (MIT, github.com/postlund/pyatv), which works with real Apple TVs.
 *
 * The phone never streams the picture itself. Like an iPhone does with a web
 * video, it hands the Apple TV the stream's web link and the Apple TV plays
 * it on its own (so MP4 or HLS links only). What the phone has to do is be
 * let in: Apple TVs only accept senders that paired with them.
 *
 *  - Pairing (once per Apple TV): HomeKit-style pair-setup. The TV shows a
 *    4-digit code, the person types it, and both sides swap long-term
 *    Ed25519 keys over SRP-6a (3072-bit, SHA-512). An Apple TV set to let
 *    everyone AirPlay accepts "transient" pairing with the fixed code 3939,
 *    so no code is asked at all.
 *  - Every session: pair-verify (X25519), then the control connection is
 *    ChaCha20-Poly1305 encrypted in HAP frames.
 *  - AirPlay 2 receivers (every current Apple TV): RTSP SETUP with an NTP
 *    timing port and an event channel, RECORD, then POST /play with the
 *    link. AirPlay 1 receivers: POST /play straight away.
 *  - The Apple TV stops the film when this connection closes, so the session
 *    has to stay alive while playing; it polls /playback-info every second,
 *    which also gives the position for the controls.
 *
 * No Android classes here, so the whole protocol can be tested on a
 * computer. The crypto is plain Kotlin/JVM (BigInteger) because Android
 * only has X25519/Ed25519/ChaCha20 from versions far above the minSdk.
 */

internal object AirPlayProtocol {
    const val F_VIDEO = 0
    const val F_UNIFIED_MEDIA = 38
    const val F_COREUTILS_PAIRING = 48

    /**
     * Asks a receiver at a known address what it is (GET /info, no pairing
     * needed), for "Add a TV by its address". Returns name, model, deviceID
     * and features ("0xLO,0xHI"), or null when nothing AirPlay answers there.
     */
    fun info(host: InetAddress, port: Int): Map<String, String>? {
        for (proto in arrayOf("HTTP/1.1", "RTSP/1.0")) {
            var c: Conn? = null
            try {
                val conn = Conn(host, port, 4000)
                c = conn
                conn.sock.soTimeout = 5000
                val h = LinkedHashMap<String, String>()
                h["User-Agent"] = "AirPlay/550.10"
                h["X-Apple-ProtocolVersion"] = "1"
                if (proto.startsWith("RTSP")) h["CSeq"] = "0"
                val r = conn.send("GET", "/info", proto, h, null)
                if (r.code != 200) continue
                val o = plistRead(r.body)
                if (o !is Map<*, *>) continue
                val out = LinkedHashMap<String, String>()
                val f = o["features"]
                if (f is Number) {
                    val v = f.toLong()
                    out["features"] = String.format(Locale.US, "0x%X,0x%X", v and 0xffffffffL, v ushr 32)
                }
                for (k in arrayOf("name", "model", "deviceID")) {
                    val v = o[k]
                    if (v != null) out[k] = v.toString()
                }
                val flags = o["statusFlags"]
                out["flags"] = if (flags is Number) {
                    String.format(Locale.US, "0x%X", flags.toLong())
                } else {
                    "0x4"
                }
                return out
            } catch (e: Exception) {
                // try the other way, then give up
            } finally {
                c?.close()
            }
        }
        return null
    }

    fun feature(features: String?, bit: Int): Boolean {
        if (features == null) return false
        return try {
            val p = features.trim().split(",")
            val lo = stripHexPrefix(p[0].trim()).toLong(16)
            val hi = if (p.size > 1) stripHexPrefix(p[1].trim()).toLong(16) else 0L
            val v = (hi shl 32) or (lo and 0xffffffffL)
            ((v ushr bit) and 1L) == 1L
        } catch (e: Exception) {
            false
        }
    }

    private fun stripHexPrefix(s: String): String =
        if (s.startsWith("0x", ignoreCase = true)) s.substring(2) else s
}

/** What a pairing leaves behind: our long-term key (seed) and id, the TV's long-term public key and id. */
internal class AirPlayCreds internal constructor(
    internal val tvPub: ByteArray,
    internal val seed: ByteArray,
    internal val tvId: ByteArray,
    internal val myId: ByteArray,
) {
    override fun toString(): String =
        hex(tvPub) + ":" + hex(seed) + ":" + hex(tvId) + ":" + hex(myId)

    companion object {
        fun parse(s: String?): AirPlayCreds? {
            if (s == null) return null
            val p = s.split(":")
            if (p.size != 4 || p.any { part -> part.isEmpty() }) return null
            return try {
                AirPlayCreds(unhex(p[0]), unhex(p[1]), unhex(p[2]), unhex(p[3]))
            } catch (e: Exception) {
                null
            }
        }
    }
}

internal interface AirPlayEvents {
    /** the TV shows a code: return what the person typed (null = cancelled) */
    fun askPin(again: Boolean): String?

    fun paired(creds: AirPlayCreds)

    fun forget()

    /** connecting, pin, playing, paused, ended, error */
    fun state(state: String, posSec: Double, durSec: Double, msg: String?)
}

private val RNG = SecureRandom()

// ------------------------------------------------------------------ bytes
private fun cat(vararg parts: ByteArray): ByteArray {
    var n = 0
    for (p in parts) n += p.size
    val o = ByteArray(n)
    var i = 0
    for (p in parts) {
        System.arraycopy(p, 0, o, i, p.size)
        i += p.size
    }
    return o
}

private fun utf8(s: String): ByteArray = s.toByteArray(StandardCharsets.UTF_8)

private fun hex(b: ByteArray): String {
    val s = StringBuilder()
    for (x in b) s.append(String.format(Locale.US, "%02x", x.toInt() and 0xff))
    return s.toString()
}

private fun unhex(h: String): ByteArray {
    val o = ByteArray(h.length / 2)
    for (i in o.indices) o[i] = h.substring(2 * i, 2 * i + 2).toInt(16).toByte()
    return o
}

private fun random(n: Int): ByteArray {
    val b = ByteArray(n)
    RNG.nextBytes(b)
    return b
}

private fun sha512(vararg parts: ByteArray): ByteArray {
    try {
        val d = MessageDigest.getInstance("SHA-512")
        for (p in parts) d.update(p)
        return d.digest()
    } catch (e: Exception) {
        throw IllegalStateException(e)
    }
}

/** big-endian, no leading zero bytes (what srptools/pyatv use in SRP hashes) */
private fun be(v: BigInteger): ByteArray {
    val b = v.toByteArray()
    var i = 0
    while (i < b.size - 1 && b[i].toInt() == 0) i++
    return if (i == 0) b else b.copyOfRange(i, b.size)
}

private fun pad(v: BigInteger, len: Int): ByteArray {
    val b = be(v)
    if (b.size >= len) return b
    val o = ByteArray(len)
    System.arraycopy(b, 0, o, len - b.size, b.size)
    return o
}

private fun leInt(b: ByteArray): BigInteger {
    val r = ByteArray(b.size + 1)
    for (i in b.indices) r[b.size - i] = b[i]
    return BigInteger(r)
}

private fun le32(v: BigInteger): ByteArray {
    val b = be(v)
    val o = ByteArray(32)
    var i = 0
    while (i < b.size && i < 32) {
        o[i] = b[b.size - 1 - i]
        i++
    }
    return o
}

// ------------------------------------------------------------------ HKDF-SHA512 (32-byte keys)
private fun hkdf(salt: String, info: String, ikm: ByteArray): ByteArray {
    try {
        val m = Mac.getInstance("HmacSHA512")
        m.init(SecretKeySpec(utf8(salt), "HmacSHA512"))
        val prk = m.doFinal(ikm)
        m.init(SecretKeySpec(prk, "HmacSHA512"))
        m.update(utf8(info))
        m.update(1.toByte())
        return m.doFinal().copyOf(32)
    } catch (e: Exception) {
        throw IllegalStateException(e)
    }
}

// ------------------------------------------------------------------ Curve25519 / Ed25519 (RFC 7748, RFC 8032)
private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
private val L: BigInteger =
    BigInteger.ONE.shiftLeft(252).add(BigInteger("27742317777372353535851937790883648493"))
private val D: BigInteger =
    BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
private val SQRT_M1: BigInteger =
    BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
private val D2: BigInteger = D.shiftLeft(1).mod(P)
private val G: Array<BigInteger> = run {
    val gy = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
    val gx = recoverX(gy, 0) ?: throw IllegalStateException("bad base point")
    arrayOf(gx, gy, BigInteger.ONE, gx.multiply(gy).mod(P))
}

private fun x25519(scalar: ByteArray, u: ByteArray): ByteArray {
    val k = scalar.clone()
    k[0] = (k[0].toInt() and 248).toByte()
    k[31] = (k[31].toInt() and 127).toByte()
    k[31] = (k[31].toInt() or 64).toByte()
    val kn = leInt(k)
    val uu = u.clone()
    uu[31] = (uu[31].toInt() and 127).toByte()
    val x1 = leInt(uu).mod(P)
    var x2 = BigInteger.ONE
    var z2 = BigInteger.ZERO
    var x3 = x1
    var z3 = BigInteger.ONE
    val a24 = BigInteger.valueOf(121665)
    var swap = 0
    for (t in 254 downTo 0) {
        val kt = if (kn.testBit(t)) 1 else 0
        swap = swap xor kt
        if (swap == 1) {
            var s = x2; x2 = x3; x3 = s
            s = z2; z2 = z3; z3 = s
        }
        swap = kt
        val a = x2.add(z2)
        val aa = a.multiply(a).mod(P)
        val b = x2.subtract(z2)
        val bb = b.multiply(b).mod(P)
        val e = aa.subtract(bb)
        val c = x3.add(z3)
        val d = x3.subtract(z3)
        val da = d.multiply(a).mod(P)
        val cb = c.multiply(b).mod(P)
        val s1 = da.add(cb)
        val s2 = da.subtract(cb)
        x3 = s1.multiply(s1).mod(P)
        z3 = x1.multiply(s2.multiply(s2)).mod(P)
        x2 = aa.multiply(bb).mod(P)
        z2 = e.multiply(aa.add(a24.multiply(e))).mod(P)
    }
    if (swap == 1) {
        x2 = x3
        z2 = z3
    }
    return le32(x2.multiply(z2.modPow(P.subtract(BigInteger.valueOf(2)), P)).mod(P))
}

private fun x25519Base(scalar: ByteArray): ByteArray {
    val nine = ByteArray(32)
    nine[0] = 9
    return x25519(scalar, nine)
}

private fun recoverX(y: BigInteger, sign: Int): BigInteger? {
    if (y >= P) return null
    val y2 = y.multiply(y)
    val x2 = y2.subtract(BigInteger.ONE)
        .multiply(D.multiply(y2).add(BigInteger.ONE).modInverse(P)).mod(P)
    if (x2.signum() == 0) return if (sign == 1) null else BigInteger.ZERO
    var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
    if (x.multiply(x).subtract(x2).mod(P).signum() != 0) x = x.multiply(SQRT_M1).mod(P)
    if (x.multiply(x).subtract(x2).mod(P).signum() != 0) return null
    if ((if (x.testBit(0)) 1 else 0) != sign) x = P.subtract(x)
    return x
}

private fun edAdd(p: Array<BigInteger>, q: Array<BigInteger>): Array<BigInteger> {
    val a = p[1].subtract(p[0]).multiply(q[1].subtract(q[0])).mod(P)
    val b = p[1].add(p[0]).multiply(q[1].add(q[0])).mod(P)
    val c = p[3].multiply(D2).multiply(q[3]).mod(P)
    val d = p[2].shiftLeft(1).multiply(q[2]).mod(P)
    val e = b.subtract(a)
    val f = d.subtract(c)
    val g = d.add(c)
    val h = b.add(a)
    return arrayOf(
        e.multiply(f).mod(P),
        g.multiply(h).mod(P),
        f.multiply(g).mod(P),
        e.multiply(h).mod(P),
    )
}

private fun edMul(s: BigInteger, p: Array<BigInteger>): Array<BigInteger> {
    var q = arrayOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    for (i in s.bitLength() - 1 downTo 0) {
        q = edAdd(q, q)
        if (s.testBit(i)) q = edAdd(q, p)
    }
    return q
}

private fun edEncode(p: Array<BigInteger>): ByteArray {
    val zi = p[2].modInverse(P)
    val x = p[0].multiply(zi).mod(P)
    val y = p[1].multiply(zi).mod(P)
    val o = le32(y)
    if (x.testBit(0)) o[31] = (o[31].toInt() or 0x80).toByte()
    return o
}

private fun edDecode(s: ByteArray?): Array<BigInteger>? {
    if (s == null || s.size != 32) return null
    val c = s.clone()
    val sign = (c[31].toInt() shr 7) and 1
    c[31] = (c[31].toInt() and 127).toByte()
    val y = leInt(c)
    val x = recoverX(y, sign) ?: return null
    return arrayOf(x, y, BigInteger.ONE, x.multiply(y).mod(P))
}

private fun edScalar(seed: ByteArray): BigInteger {
    val h = sha512(seed)
    val a = h.copyOf(32)
    a[0] = (a[0].toInt() and 248).toByte()
    a[31] = (a[31].toInt() and 63).toByte()
    a[31] = (a[31].toInt() or 64).toByte()
    return leInt(a)
}

private fun edPublic(seed: ByteArray): ByteArray = edEncode(edMul(edScalar(seed), G))

private fun edSign(seed: ByteArray, msg: ByteArray): ByteArray {
    val h = sha512(seed)
    val a = edScalar(seed)
    val pub = edEncode(edMul(a, G))
    val r = leInt(sha512(h.copyOfRange(32, 64), msg)).mod(L)
    val rb = edEncode(edMul(r, G))
    val k = leInt(sha512(rb, pub, msg)).mod(L)
    return cat(rb, le32(r.add(k.multiply(a)).mod(L)))
}

private fun edVerify(pub: ByteArray, msg: ByteArray, sig: ByteArray?): Boolean {
    if (sig == null || sig.size != 64) return false
    val a = edDecode(pub) ?: return false
    val r = edDecode(sig.copyOf(32)) ?: return false
    val s = leInt(sig.copyOfRange(32, 64))
    if (s >= L) return false
    val k = leInt(sha512(sig.copyOf(32), pub, msg)).mod(L)
    val l = edMul(s, G)
    val rr = edAdd(r, edMul(k, a))
    return l[0].multiply(rr[2]).subtract(rr[0].multiply(l[2])).mod(P).signum() == 0 &&
        l[1].multiply(rr[2]).subtract(rr[1].multiply(l[2])).mod(P).signum() == 0
}

// ------------------------------------------------------------------ ChaCha20-Poly1305 (RFC 8439)
private fun rotl(v: Int, c: Int): Int = (v shl c) or (v ushr (32 - c))

private fun le4(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xff) or
        ((b[o + 1].toInt() and 0xff) shl 8) or
        ((b[o + 2].toInt() and 0xff) shl 16) or
        ((b[o + 3].toInt() and 0xff) shl 24)

private fun chachaBlock(key: IntArray, counter: Int, nonce: IntArray, out: ByteArray) {
    val s = intArrayOf(
        0x61707865, 0x3320646e, 0x79622d32, 0x6b206574,
        key[0], key[1], key[2], key[3], key[4], key[5], key[6], key[7],
        counter, nonce[0], nonce[1], nonce[2],
    )
    val x = s.clone()
    for (i in 0 until 10) {
        qr(x, 0, 4, 8, 12); qr(x, 1, 5, 9, 13); qr(x, 2, 6, 10, 14); qr(x, 3, 7, 11, 15)
        qr(x, 0, 5, 10, 15); qr(x, 1, 6, 11, 12); qr(x, 2, 7, 8, 13); qr(x, 3, 4, 9, 14)
    }
    for (i in 0 until 16) {
        val v = x[i] + s[i]
        out[4 * i] = v.toByte()
        out[4 * i + 1] = (v shr 8).toByte()
        out[4 * i + 2] = (v shr 16).toByte()
        out[4 * i + 3] = (v shr 24).toByte()
    }
}

private fun qr(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
    x[a] += x[b]; x[d] = rotl(x[d] xor x[a], 16)
    x[c] += x[d]; x[b] = rotl(x[b] xor x[c], 12)
    x[a] += x[b]; x[d] = rotl(x[d] xor x[a], 8)
    x[c] += x[d]; x[b] = rotl(x[b] xor x[c], 7)
}

private fun chacha(key: ByteArray, nonce12: ByteArray, counterIn: Int, input: ByteArray): ByteArray {
    val k = IntArray(8)
    val n = IntArray(3)
    for (i in 0 until 8) k[i] = le4(key, 4 * i)
    for (i in 0 until 3) n[i] = le4(nonce12, 4 * i)
    val out = ByteArray(input.size)
    val blk = ByteArray(64)
    var counter = counterIn
    var off = 0
    while (off < input.size) {
        chachaBlock(k, counter, n, blk)
        counter++
        var i = 0
        while (i < 64 && off + i < input.size) {
            out[off + i] = (input[off + i].toInt() xor blk[i].toInt()).toByte()
            i++
        }
        off += 64
    }
    return out
}

private val P1305: BigInteger = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5))

private fun poly1305(otk: ByteArray, msg: ByteArray): ByteArray {
    val rb = otk.copyOf(16)
    rb[3] = (rb[3].toInt() and 15).toByte()
    rb[7] = (rb[7].toInt() and 15).toByte()
    rb[11] = (rb[11].toInt() and 15).toByte()
    rb[15] = (rb[15].toInt() and 15).toByte()
    rb[4] = (rb[4].toInt() and 252).toByte()
    rb[8] = (rb[8].toInt() and 252).toByte()
    rb[12] = (rb[12].toInt() and 252).toByte()
    val r = leInt(rb)
    val s = leInt(otk.copyOfRange(16, 32))
    var acc = BigInteger.ZERO
    var i = 0
    while (i < msg.size) {
        val n = minOf(16, msg.size - i)
        val blk = msg.copyOfRange(i, i + n).copyOf(n + 1)
        blk[n] = 1
        acc = acc.add(leInt(blk)).multiply(r).mod(P1305)
        i += 16
    }
    acc = acc.add(s)
    val o = ByteArray(16)
    val a = le32(acc.mod(BigInteger.ONE.shiftLeft(128)))
    System.arraycopy(a, 0, o, 0, 16)
    return o
}

private fun macData(aad: ByteArray, ct: ByteArray): ByteArray {
    val b = ByteArrayOutputStream()
    b.write(aad, 0, aad.size)
    val aadPad = (16 - aad.size % 16) % 16
    b.write(ByteArray(aadPad), 0, aadPad)
    b.write(ct, 0, ct.size)
    val ctPad = (16 - ct.size % 16) % 16
    b.write(ByteArray(ctPad), 0, ctPad)
    val lens = ByteArray(16)
    val al = aad.size.toLong()
    val cl = ct.size.toLong()
    for (i in 0 until 8) {
        lens[i] = (al ushr (8 * i)).toByte()
        lens[8 + i] = (cl ushr (8 * i)).toByte()
    }
    b.write(lens, 0, 16)
    return b.toByteArray()
}

private fun chachaSeal(key: ByteArray, nonce12: ByteArray, aad: ByteArray?, plain: ByteArray): ByteArray {
    val otk = chacha(key, nonce12, 0, ByteArray(32))
    val ct = chacha(key, nonce12, 1, plain)
    return cat(ct, poly1305(otk, macData(aad ?: ByteArray(0), ct)))
}

private fun chachaOpen(key: ByteArray, nonce12: ByteArray, aad: ByteArray?, sealed: ByteArray): ByteArray {
    if (sealed.size < 16) throw IOException("short ciphertext")
    val ct = sealed.copyOf(sealed.size - 16)
    val tag = sealed.copyOfRange(sealed.size - 16, sealed.size)
    val otk = chacha(key, nonce12, 0, ByteArray(32))
    if (!MessageDigest.isEqual(tag, poly1305(otk, macData(aad ?: ByteArray(0), ct)))) {
        throw IOException("decryption failed")
    }
    return chacha(key, nonce12, 1, ct)
}

/** "PV-Msg02" style nonce: 4 zero bytes then the 8 ASCII bytes */
private fun nonce(s: String): ByteArray {
    val b = utf8(s)
    val o = ByteArray(12)
    System.arraycopy(b, 0, o, 12 - b.size, b.size)
    return o
}

private fun nonce(counter: Long): ByteArray {
    val o = ByteArray(12)
    for (i in 0 until 8) o[4 + i] = (counter ushr (8 * i)).toByte()
    return o
}

// ------------------------------------------------------------------ TLV8
private const val T_METHOD = 0
private const val T_ID = 1
private const val T_SALT = 2
private const val T_PUB = 3
private const val T_PROOF = 4
private const val T_ENC = 5
private const val T_STATE = 6
private const val T_ERROR = 7
private const val T_SIG = 10
private const val T_FLAGS = 0x13

private fun tlv(vararg kv: Any): ByteArray {
    val o = ByteArrayOutputStream()
    var i = 0
    while (i < kv.size) {
        val t = kv[i] as Int
        val v = kv[i + 1] as ByteArray
        var off = 0
        do {
            val n = minOf(255, v.size - off)
            o.write(t)
            o.write(n)
            o.write(v, off, n)
            off += n
        } while (off < v.size)
        i += 2
    }
    return o.toByteArray()
}

private fun tlvRead(b: ByteArray): Map<Int, ByteArray> {
    val m = LinkedHashMap<Int, ByteArray>()
    var i = 0
    while (i + 1 < b.size) {
        val t = b[i].toInt() and 0xff
        val n = b[i + 1].toInt() and 0xff
        val v = b.copyOfRange(i + 2, minOf(b.size, i + 2 + n))
        val prev = m[t]
        m[t] = if (prev != null) cat(prev, v) else v
        i += 2 + n
    }
    return m
}

private fun b1(v: Int): ByteArray = byteArrayOf(v.toByte())

// ------------------------------------------------------------------ binary plist (just what AirPlay uses)
private fun plist(root: Any?): ByteArray {
    val objs = ArrayList<ByteArray?>()
    val total = plistCount(root)
    val ref = if (total < 256) 1 else 2
    plistFlatten(root, objs, ref)
    val o = ByteArrayOutputStream()
    o.write(utf8("bplist00"), 0, 8)
    val offs = LongArray(objs.size)
    for (i in objs.indices) {
        offs[i] = o.size().toLong()
        val obj = objs[i] ?: ByteArray(0)
        o.write(obj, 0, obj.size)
    }
    val table = o.size().toLong()
    val osz = if (table < 256) 1 else if (table < 65536) 2 else 4
    for (off in offs) {
        for (k in osz - 1 downTo 0) o.write((off ushr (8 * k)).toInt())
    }
    val tr = ByteArray(32)
    tr[6] = osz.toByte()
    tr[7] = ref.toByte()
    putLong(tr, 8, objs.size.toLong())
    putLong(tr, 16, 0)
    putLong(tr, 24, table)
    o.write(tr, 0, 32)
    return o.toByteArray()
}

private fun putLong(b: ByteArray, at: Int, v: Long) {
    for (i in 0 until 8) b[at + i] = (v ushr (8 * (7 - i))).toByte()
}

private fun plistCount(o: Any?): Int {
    var n = 1
    when (o) {
        is Map<*, *> -> for (e in o.entries) n += 1 + plistCount(e.value)
        is List<*> -> for (x in o) n += plistCount(x)
        else -> Unit
    }
    return n
}

private fun plistFlatten(o: Any?, objs: MutableList<ByteArray?>, ref: Int): Int {
    val me = objs.size
    objs.add(null)
    val b = ByteArrayOutputStream()
    when (o) {
        null -> b.write(0)
        is Boolean -> b.write(if (o) 9 else 8)
        is Int, is Long -> {
            b.write(0x13)
            val v = (o as Number).toLong()
            for (i in 7 downTo 0) b.write((v ushr (8 * i)).toInt())
        }
        is Double, is Float -> {
            b.write(0x23)
            val v = java.lang.Double.doubleToLongBits((o as Number).toDouble())
            for (i in 7 downTo 0) b.write((v ushr (8 * i)).toInt())
        }
        is ByteArray -> {
            marker(b, 0x40, o.size)
            b.write(o, 0, o.size)
        }
        is String -> {
            var ascii = true
            for (i in o.indices) if (o[i].code > 127) ascii = false
            val d = if (ascii) {
                o.toByteArray(StandardCharsets.US_ASCII)
            } else {
                o.toByteArray(StandardCharsets.UTF_16BE)
            }
            marker(b, if (ascii) 0x50 else 0x60, o.length)
            b.write(d, 0, d.size)
        }
        is List<*> -> {
            val refs = IntArray(o.size)
            for (i in o.indices) refs[i] = plistFlatten(o[i], objs, ref)
            marker(b, 0xA0, refs.size)
            for (r in refs) writeRef(b, r, ref)
        }
        is Map<*, *> -> {
            val ks = IntArray(o.size)
            val vs = IntArray(o.size)
            var i = 0
            for (e in o.entries) {
                ks[i] = plistFlatten(e.key.toString(), objs, ref)
                vs[i] = plistFlatten(e.value, objs, ref)
                i++
            }
            marker(b, 0xD0, ks.size)
            for (r in ks) writeRef(b, r, ref)
            for (r in vs) writeRef(b, r, ref)
        }
        else -> throw IllegalArgumentException("plist: " + o.javaClass)
    }
    objs[me] = b.toByteArray()
    return me
}

private fun writeRef(b: ByteArrayOutputStream, r: Int, size: Int) {
    if (size == 2) b.write(r shr 8)
    b.write(r)
}

private fun marker(b: ByteArrayOutputStream, type: Int, len: Int) {
    if (len < 15) {
        b.write(type or len)
        return
    }
    b.write(type or 15)
    when {
        len < 256 -> {
            b.write(0x10)
            b.write(len)
        }
        len < 65536 -> {
            b.write(0x11)
            b.write(len shr 8)
            b.write(len)
        }
        else -> {
            b.write(0x12)
            for (i in 3 downTo 0) b.write(len ushr (8 * i))
        }
    }
}

private fun plistRead(b: ByteArray?): Any? {
    if (b == null || b.size < 40) return null
    if (String(b, 0, 8, StandardCharsets.US_ASCII) != "bplist00") return null
    val t = b.size - 32
    val osz = b[t + 6].toInt() and 0xff
    val rsz = b[t + 7].toInt() and 0xff
    val n = uint(b, t + 8, 8).toInt()
    val top = uint(b, t + 16, 8).toInt()
    val table = uint(b, t + 24, 8)
    val offs = LongArray(n)
    for (i in 0 until n) offs[i] = uint(b, table.toInt() + i * osz, osz)
    return plistObj(b, offs, rsz, top, 0)
}

private fun uint(b: ByteArray, at: Int, n: Int): Long {
    var v = 0L
    for (i in 0 until n) v = (v shl 8) or (b[at + i].toInt() and 0xff).toLong()
    return v
}

private fun plistObj(b: ByteArray, offs: LongArray, rsz: Int, idx: Int, depth: Int): Any? {
    if (depth > 32 || idx < 0 || idx >= offs.size) return null
    val at = offs[idx].toInt()
    val m = b[at].toInt() and 0xff
    val hi = m shr 4
    val lo = m and 15
    var p = at + 1
    if (hi == 0) {
        return when (lo) {
            9 -> true
            8 -> false
            else -> null
        }
    }
    if (hi == 1) {
        val n = 1 shl lo
        return if (n > 8) uint(b, p + n - 8, 8) else uint(b, p, n)
    }
    if (hi == 2) {
        return if (lo == 2) {
            java.lang.Float.intBitsToFloat(uint(b, p, 4).toInt()).toDouble()
        } else {
            java.lang.Double.longBitsToDouble(uint(b, p, 8))
        }
    }
    if (hi == 3) return java.lang.Double.longBitsToDouble(uint(b, p, 8))
    var len = lo
    if (lo == 15 && hi != 8) {
        val im = b[p].toInt() and 0xff
        val n = 1 shl (im and 15)
        len = uint(b, p + 1, n).toInt()
        p += 1 + n
    }
    return when (hi) {
        4 -> b.copyOfRange(p, p + len)
        5 -> String(b, p, len, StandardCharsets.US_ASCII)
        6 -> String(b, p, 2 * len, StandardCharsets.UTF_16BE)
        8 -> uint(b, p, lo + 1)
        10 -> {
            val l = ArrayList<Any?>()
            for (i in 0 until len) {
                l.add(plistObj(b, offs, rsz, uint(b, p + i * rsz, rsz).toInt(), depth + 1))
            }
            l
        }
        13 -> {
            val d = LinkedHashMap<String, Any?>()
            for (i in 0 until len) {
                val key = plistObj(b, offs, rsz, uint(b, p + i * rsz, rsz).toInt(), depth + 1)
                val value = plistObj(b, offs, rsz, uint(b, p + (len + i) * rsz, rsz).toInt(), depth + 1)
                d[key.toString()] = value
            }
            d
        }
        else -> null
    }
}

private fun num(o: Any?, dflt: Double): Double = if (o is Number) o.toDouble() else dflt

// ------------------------------------------------------------------ SRP-6a client (3072-bit group, SHA-512, as srptools)
private val SRP_N = BigInteger(
    "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA051015728E5A8AAAC42DAD33170D04507A33A85521ABDF1CBA64ECFB850458DBEF0A8AEA71575D060C7DB3970F85A6E1E4C7ABF5AE8CDB0933D71E8C94E04A25619DCEE3D2261AD2EE6BF12FFA06D98A0864D87602733EC86A64521F2B18177B200CBBE117577A615D6C770988C0BAD946E208E24FA074E5AB3143DB5BFCE0FD108E4B82D120A93AD2CAFFFFFFFFFFFFFFFF",
    16,
)
private val SRP_GEN: BigInteger = BigInteger.valueOf(5)
private const val SRP_NLEN = 384

private fun hInt(vararg parts: ByteArray): BigInteger = BigInteger(1, sha512(*parts))

/** One SRP exchange: A and the proof M1 for the TV's salt and B, and the session key K. */
private class Srp(pin: String, salt: ByteArray, serverB: ByteArray) {
    val pubA: ByteArray
    val proof: ByteArray
    val key: ByteArray
    val expectServer: ByteArray

    init {
        var a: BigInteger
        var bigA: BigInteger
        do {
            a = BigInteger(1, random(32))
            bigA = SRP_GEN.modPow(a, SRP_N)
        } while (bigA.signum() == 0)
        val bigB = BigInteger(1, serverB)
        if (bigB.mod(SRP_N).signum() == 0) throw IllegalStateException("bad server key")
        val user = utf8("Pair-Setup")
        val k = hInt(be(SRP_N), pad(SRP_GEN, SRP_NLEN))
        val u = hInt(pad(bigA, SRP_NLEN), pad(bigB, SRP_NLEN))
        val x = hInt(salt, sha512(user, utf8(":"), utf8(pin)))
        val s = bigB.subtract(k.multiply(SRP_GEN.modPow(x, SRP_N))).mod(SRP_N)
            .modPow(a.add(u.multiply(x)), SRP_N)
        key = sha512(be(s))
        val hx = hInt(be(SRP_N)).xor(hInt(be(SRP_GEN)))
        pubA = be(bigA)
        proof = sha512(be(hx), sha512(user), salt, be(bigA), be(bigB), key)
        expectServer = sha512(be(bigA), proof, key)
    }
}

private open class AuthException(message: String) : IOException(message)

private class WrongPin : AuthException("wrong code")

// ------------------------------------------------------------------ connection (HTTP and RTSP, HAP encrypted once verified)
private class Resp {
    var code: Int = 0
    var status: String = ""
    val headers = LinkedHashMap<String, String>()
    var body: ByteArray = ByteArray(0)

    fun header(k: String): String? {
        for (e in headers.entries) if (e.key.equals(k, ignoreCase = true)) return e.value
        return null
    }
}

private class Req {
    var method: String = ""
    var path: String = ""
    var proto: String = ""
    val headers = LinkedHashMap<String, String>()
    var body: ByteArray = ByteArray(0)

    fun header(k: String): String? {
        for (e in headers.entries) if (e.key.equals(k, ignoreCase = true)) return e.value
        return null
    }
}

/** HAP framing: 2-byte little-endian length, then up to 1024 bytes sealed with a per-direction counter nonce. */
private class Hap(private val outKey: ByteArray, val inKey: ByteArray) {
    var outN: Long = 0
    var inN: Long = 0

    fun seal(data: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        var off = 0
        while (off < data.size) {
            val n = minOf(1024, data.size - off)
            val len = byteArrayOf(n.toByte(), (n shr 8).toByte())
            val c = chachaSeal(outKey, nonce(outN), len, data.copyOfRange(off, off + n))
            outN++
            o.write(len, 0, 2)
            o.write(c, 0, c.size)
            off += n
        }
        return o.toByteArray()
    }
}

private class HapIn(private val raw: InputStream, private val hap: Hap) : InputStream() {
    private var buf: ByteArray = ByteArray(0)
    private var pos: Int = 0

    override fun read(): Int {
        while (pos >= buf.size) {
            val len = readN(raw, 2)
            val n = (len[0].toInt() and 0xff) or ((len[1].toInt() and 0xff) shl 8)
            val counter = hap.inN
            hap.inN++
            buf = chachaOpen(hap.inKey, nonce(counter), len, readN(raw, n + 16))
            pos = 0
        }
        val v = buf[pos].toInt() and 0xff
        pos++
        return v
    }
}

private fun readN(input: InputStream, n: Int): ByteArray {
    val b = ByteArray(n)
    var o = 0
    while (o < n) {
        val r = input.read(b, o, n - o)
        if (r < 0) throw EOFException("connection closed")
        o += r
    }
    return b
}

private fun readLine(input: InputStream): String {
    val b = ByteArrayOutputStream()
    while (true) {
        val c = input.read()
        if (c == '\n'.code) break
        if (c < 0) throw EOFException("connection closed")
        if (c != '\r'.code) b.write(c)
        if (b.size() > 16384) throw IOException("line too long")
    }
    return String(b.toByteArray(), StandardCharsets.UTF_8)
}

private fun readHeaders(input: InputStream, h: MutableMap<String, String>) {
    while (true) {
        val l = readLine(input)
        if (l.isEmpty()) break
        val c = l.indexOf(':')
        if (c > 0) h[l.substring(0, c).trim()] = l.substring(c + 1).trim()
    }
}

private fun readBody(input: InputStream, cl: String?): ByteArray {
    var n = 0
    try {
        n = if (cl == null) 0 else cl.trim().toInt()
    } catch (e: NumberFormatException) {
        // none
    }
    if (n < 0 || n > (8 shl 20)) throw IOException("bad length")
    return readN(input, n)
}

private fun format(first: String, headers: Map<String, String>, body: ByteArray?): ByteArray {
    val s = StringBuilder(first)
    for (e in headers.entries) {
        s.append("\r\n").append(e.key).append(": ").append(e.value)
    }
    if (body != null && body.isNotEmpty()) {
        s.append("\r\nContent-Length: ").append(body.size)
    }
    s.append("\r\n\r\n")
    return if (body == null) utf8(s.toString()) else cat(utf8(s.toString()), body)
}

private class Conn(host: InetAddress, port: Int, timeoutMs: Int) : AutoCloseable {
    val sock: Socket = Socket()
    private var input: InputStream
    private val out: OutputStream
    private var hap: Hap? = null
    private var cseq: Int = 0
    private val rtspSession: Long = RNG.nextInt().toLong() and 0xffffffffL
    private val dacp: String = String.format(Locale.US, "%016X", RNG.nextLong())
    private val active: String = (RNG.nextInt().toLong() and 0xffffffffL).toString()

    init {
        sock.tcpNoDelay = true
        sock.keepAlive = true
        sock.connect(InetSocketAddress(host, port), timeoutMs)
        sock.soTimeout = 25000
        input = sock.getInputStream()
        out = sock.getOutputStream()
    }

    fun encrypt(outKey: ByteArray, inKey: ByteArray) {
        val h = Hap(outKey, inKey)
        hap = h
        input = HapIn(sock.getInputStream(), h)
    }

    private fun localIp(): String {
        val s = sock.localAddress.hostAddress ?: ""
        val z = s.indexOf('%')
        return if (z > 0) s.substring(0, z) else s
    }

    @Synchronized
    fun send(
        method: String,
        uri: String,
        proto: String,
        hdrs: Map<String, String>?,
        body: ByteArray?,
    ): Resp {
        val h = LinkedHashMap<String, String>()
        if (hdrs?.containsKey("User-Agent") != true) h["User-Agent"] = "AirPlay/550.10"
        if (hdrs != null) h.putAll(hdrs)
        val msg = format("$method $uri $proto", h, body)
        val currentHap = hap
        out.write(if (currentHap != null) currentHap.seal(msg) else msg)
        out.flush()
        val r = Resp()
        val first = readLine(input)
        val p = first.split(" ", limit = 3)
        if (p.size < 2) throw IOException("bad response: $first")
        r.code = try {
            p[1].toInt()
        } catch (e: NumberFormatException) {
            throw IOException("bad response: $first")
        }
        r.status = if (p.size > 2) p[2] else ""
        readHeaders(input, r.headers)
        r.body = readBody(input, r.header("Content-Length"))
        return r
    }

    fun http(method: String, path: String, h: Map<String, String>?, body: ByteArray?): Resp =
        send(method, path, "HTTP/1.1", h, body)

    /** RTSP request in Apple's style (CSeq, DACP-ID, Active-Remote, Client-Instance) */
    fun rtsp(
        method: String,
        uri: String?,
        extra: Map<String, String>?,
        body: ByteArray?,
        contentType: String?,
    ): Resp {
        val h = LinkedHashMap<String, String>()
        if (contentType != null) h["Content-Type"] = contentType
        h["CSeq"] = (cseq++).toString()
        h["DACP-ID"] = dacp
        h["Active-Remote"] = active
        h["Client-Instance"] = dacp
        if (extra != null) h.putAll(extra)
        return send(method, uri ?: "rtsp://${localIp()}/$rtspSession", "RTSP/1.0", h, body)
    }

    override fun close() {
        try {
            sock.close()
        } catch (e: IOException) {
            // gone
        }
    }
}

private fun pairHeaders(hkp: Int): Map<String, String> {
    val h = LinkedHashMap<String, String>()
    h["User-Agent"] = "AirPlay/320.20"
    h["Connection"] = "keep-alive"
    h["X-Apple-HKP"] = hkp.toString()
    h["Content-Type"] = "application/octet-stream"
    return h
}

private fun pairStep(c: Conn, path: String, body: ByteArray, hkp: Int): Map<Int, ByteArray> {
    val r = c.http("POST", path, pairHeaders(hkp), body)
    if (r.code == 470 || r.code == 403 || r.code == 401) {
        throw AuthException("the TV refused (${r.code})")
    }
    if (r.code != 200) throw IOException("$path answered ${r.code}")
    val m = tlvRead(r.body)
    val error = m[T_ERROR]
    if (error != null) {
        val e = if (error.isNotEmpty()) error[0].toInt() else 1
        if (e == 2) throw WrongPin()
        throw AuthException(
            when (e) {
                3, 5 -> "too many tries, wait a minute and try again"
                4 -> "the TV has too many paired devices"
                7 -> "the TV is busy pairing with another device"
                else -> "the TV refused (error $e)"
            },
        )
    }
    return m
}

// ------------------------------------------------------------------ pairing
/** Starts PIN pairing: the TV shows a 4-digit code. Keep the connection for finishPairing. */
private fun startPairing(c: Conn): Map<Int, ByteArray> {
    c.http("POST", "/pair-pin-start", pairHeaders(3), null)
    val m2 = pairStep(c, "/pair-setup", tlv(T_METHOD, b1(0), T_STATE, b1(1)), 3)
    if (m2[T_SALT] == null || m2[T_PUB] == null) {
        throw AuthException("the TV did not start pairing")
    }
    return m2
}

private fun finishPairing(c: Conn, m2: Map<Int, ByteArray>, pin: String): AirPlayCreds {
    val salt = m2[T_SALT] ?: throw AuthException("the TV did not start pairing")
    val serverPub = m2[T_PUB] ?: throw AuthException("the TV did not start pairing")
    val srp = Srp(pin, salt, serverPub)
    val m4 = pairStep(
        c,
        "/pair-setup",
        tlv(T_STATE, b1(3), T_PUB, srp.pubA, T_PROOF, srp.proof),
        3,
    )
    val sp = m4[T_PROOF]
    if (sp != null && !MessageDigest.isEqual(sp, srp.expectServer)) {
        throw AuthException("the TV's answer did not check out")
    }
    val seed = random(32)
    val myPub = edPublic(seed)
    val myId = utf8(UUID.randomUUID().toString())
    val signKey = hkdf("Pair-Setup-Controller-Sign-Salt", "Pair-Setup-Controller-Sign-Info", srp.key)
    val encKey = hkdf("Pair-Setup-Encrypt-Salt", "Pair-Setup-Encrypt-Info", srp.key)
    val sig = edSign(seed, cat(signKey, myId, myPub))
    val enc = chachaSeal(
        encKey,
        nonce("PS-Msg05"),
        null,
        tlv(T_ID, myId, T_PUB, myPub, T_SIG, sig),
    )
    val m6 = pairStep(c, "/pair-setup", tlv(T_STATE, b1(5), T_ENC, enc), 3)
    val m6Enc = m6[T_ENC] ?: throw AuthException("the TV did not finish pairing")
    val dev = tlvRead(chachaOpen(encKey, nonce("PS-Msg06"), null, m6Enc))
    val tvId = dev[T_ID]
    val tvPub = dev[T_PUB]
    if (tvId == null || tvPub == null || tvPub.size != 32) {
        throw AuthException("the TV did not finish pairing")
    }
    // (the TV's M6 signature isn't checked, as in pyatv: the code typed on the
    // phone already proved it's this TV, and pair-verify checks the TV's key
    // on every connection after this)
    return AirPlayCreds(tvPub, seed, tvId, myId)
}

/** Transient pairing (TVs that let everyone AirPlay): fixed code 3939, nothing saved. Returns the shared secret. */
private fun transientPair(c: Conn): ByteArray {
    c.http("POST", "/pair-pin-start", pairHeaders(4), null)
    val m2 = pairStep(c, "/pair-setup", tlv(T_METHOD, b1(0), T_STATE, b1(1), T_FLAGS, b1(0x10)), 4)
    val salt = m2[T_SALT] ?: throw AuthException("no transient pairing")
    val serverPub = m2[T_PUB] ?: throw AuthException("no transient pairing")
    val srp = Srp("3939", salt, serverPub)
    val m4 = pairStep(
        c,
        "/pair-setup",
        tlv(T_STATE, b1(3), T_PUB, srp.pubA, T_PROOF, srp.proof),
        4,
    )
    val sp = m4[T_PROOF]
    if (sp == null || !MessageDigest.isEqual(sp, srp.expectServer)) {
        throw AuthException("no transient pairing")
    }
    return srp.key
}

/** pair-verify with saved credentials; returns the shared secret the session keys come from. */
private fun verify(c: Conn, cr: AirPlayCreds): ByteArray {
    val priv = random(32)
    val pub = x25519Base(priv)
    val m2 = pairStep(c, "/pair-verify", tlv(T_STATE, b1(1), T_PUB, pub), 3)
    val tvEph = m2[T_PUB] ?: throw AuthException("the TV did not answer pair-verify")
    val enc = m2[T_ENC] ?: throw AuthException("the TV did not answer pair-verify")
    val shared = x25519(priv, tvEph)
    val key = hkdf("Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info", shared)
    val dev = tlvRead(chachaOpen(key, nonce("PV-Msg02"), null, enc))
    val id = dev[T_ID]
    val sig = dev[T_SIG]
    if (id == null || !id.contentEquals(cr.tvId)) {
        throw AuthException("this is not the TV we paired with")
    }
    if (!edVerify(cr.tvPub, cat(tvEph, id, pub), sig)) {
        throw AuthException("the TV's signature did not check out")
    }
    val mine = edSign(cr.seed, cat(pub, cr.myId, tvEph))
    val m3 = chachaSeal(key, nonce("PV-Msg03"), null, tlv(T_ID, cr.myId, T_SIG, mine))
    pairStep(c, "/pair-verify", tlv(T_STATE, b1(3), T_ENC, m3), 3)
    return shared
}

// ------------------------------------------------------------------ a playing session
/** Runs one film on one TV until it ends, is stopped, or the connection drops. Call run() on its own thread. */
internal class AirPlaySession(
    private val host: InetAddress,
    private val port: Int,
    private val features: String?,
    private val flags: String?,
    private var creds: AirPlayCreds?,
    private val url: String,
    private val startSec: Double,
    private val events: AirPlayEvents,
) : Runnable {
    private val cmds = LinkedBlockingQueue<Array<String>>()

    @Volatile
    private var stopped: Boolean = false

    @Volatile
    private var pos: Double = 0.0

    @Volatile
    private var dur: Double = 0.0

    @Volatile
    private var paused: Boolean = false

    private var conn: Conn? = null
    private var eventSocket: Socket? = null
    private var timing: DatagramSocket? = null

    fun command(cmd: String, arg: String?) {
        cmds.offer(arrayOf(cmd, arg ?: ""))
    }

    fun stop() {
        stopped = true
        cmds.offer(arrayOf("stop", ""))
    }

    private fun pinRequired(): Boolean {
        return try {
            (java.lang.Long.decode(flags ?: "0") and 0x8L) != 0L
        } catch (e: Exception) {
            false
        }
    }

    /** pair or verify, and switch the connection to encrypted; returns the secret for the other channels */
    private fun login(): ByteArray {
        val existing = creds
        if (existing != null) {
            val c = Conn(host, port, 8000)
            conn = c
            try {
                return verify(c, existing)
            } catch (e: AuthException) {
                c.close()
                creds = null
                events.forget()
            }
        }
        if (!pinRequired()) {
            val c = Conn(host, port, 8000)
            conn = c
            try {
                return transientPair(c)
            } catch (e: IOException) {
                c.close()
            }
        }
        var again = false
        var tries = 0
        while (tries < 3 && !stopped) {
            tries++
            val c = Conn(host, port, 8000)
            conn = c
            val m2 = startPairing(c)
            c.sock.soTimeout = 0
            events.state("pin", 0.0, 0.0, null)
            val pin = events.askPin(again)
            c.sock.soTimeout = 25000
            if (pin == null || stopped) {
                c.close()
                throw InterruptedException("cancelled")
            }
            val newCreds: AirPlayCreds? = try {
                finishPairing(c, m2, pin.trim())
            } catch (w: WrongPin) {
                c.close()
                again = true
                null
            }
            if (newCreds == null) continue
            creds = newCreds
            c.close()
            events.paired(newCreds)
            events.state("connecting", 0.0, 0.0, null)
            val verified = Conn(host, port, 8000)
            conn = verified
            return verify(verified, newCreds)
        }
        throw AuthException(if (again) "the code did not match" else "pairing was cancelled")
    }

    override fun run() {
        try {
            events.state("connecting", 0.0, 0.0, null)
            val secret = login()
            val c = conn ?: throw IOException("not connected")
            c.encrypt(
                hkdf("Control-Salt", "Control-Write-Encryption-Key", secret),
                hkdf("Control-Salt", "Control-Read-Encryption-Key", secret),
            )
            val v2 = AirPlayProtocol.feature(features, AirPlayProtocol.F_UNIFIED_MEDIA) ||
                AirPlayProtocol.feature(features, AirPlayProtocol.F_COREUTILS_PAIRING)
            val sid = UUID.randomUUID().toString().lowercase(Locale.US)
            val h = LinkedHashMap<String, String>()
            h["Content-Type"] = "application/x-apple-binary-plist"
            h["X-Apple-ProtocolVersion"] = "1"
            h["X-Apple-Session-ID"] = sid
            h["X-Apple-Stream-ID"] = "1"
            val body = LinkedHashMap<String, Any>()
            body["Content-Location"] = url
            if (v2) {
                setupV2(secret)
                body["Start-Position-Seconds"] = startSec
                body["uuid"] = UUID.randomUUID().toString().uppercase(Locale.US)
                body["streamType"] = 1
                body["mediaType"] = "file"
                body["volume"] = 1.0
                body["rate"] = 1.0
                body["clientBundleID"] = "com.nuvio.advanced"
                body["clientProcName"] = "Nuvio Advanced"
            } else {
                body["Start-Position"] = 0.0
                body["Start-Position-Seconds"] = startSec
                body["X-Apple-Session-ID"] = sid
            }
            var r: Resp? = null
            for (i in 0 until 3) {
                r = c.http("POST", "/play", h, plist(body))
                if (r.code != 500) break
                Thread.sleep(1000)
            }
            if (r == null || r.code >= 400) {
                throw IOException("the TV refused the video (${r?.code ?: 0})")
            }
            if (v2) {
                put("/setProperty?isInterestedInDateRange", true)
                put("/setProperty?actionAtItemEnd", 0)
                c.rtsp("POST", "/rate?value=1.000000", null, null, null)
            }
            loop(v2)
        } catch (e: InterruptedException) {
            events.state("ended", pos, dur, null)
        } catch (e: Exception) {
            if (stopped) {
                events.state("ended", pos, dur, null)
            } else {
                events.state("error", pos, dur, e.message ?: e.javaClass.simpleName)
            }
        } finally {
            close()
        }
    }

    private fun put(uri: String, value: Any) {
        val c = conn ?: throw IOException("not connected")
        val b = LinkedHashMap<String, Any>()
        b["value"] = value
        c.rtsp("PUT", uri, null, plist(b), "application/x-apple-binary-plist")
    }

    private fun setupV2(secret: ByteArray) {
        val c = conn ?: throw IOException("not connected")
        val ts = DatagramSocket(0)
        timing = ts
        val t = Thread(Runnable { timingLoop(ts) }, "airplay-timing")
        t.isDaemon = true
        t.start()
        val b = LinkedHashMap<String, Any>()
        b["deviceID"] = "AA:BB:CC:DD:EE:FF"
        b["sessionUUID"] = UUID.randomUUID().toString().uppercase(Locale.US)
        b["timingPort"] = ts.localPort
        b["timingProtocol"] = "NTP"
        b["isMultiSelectAirPlay"] = true
        b["groupContainsGroupLeader"] = false
        b["macAddress"] = "AA:BB:CC:DD:EE:FF"
        b["model"] = "iPhone14,3"
        b["name"] = "Nuvio Advanced"
        b["osBuildVersion"] = "20F66"
        b["osName"] = "iPhone OS"
        b["osVersion"] = "16.5"
        b["senderSupportsRelay"] = false
        b["sourceVersion"] = "690.7.1"
        b["statsCollectionEnabled"] = false
        val r = c.rtsp("SETUP", null, null, plist(b), "application/x-apple-binary-plist")
        if (r.code >= 400) throw IOException("the TV refused the session (${r.code})")
        val o = plistRead(r.body)
        val ep = if (o is Map<*, *>) num(o["eventPort"], 0.0).toInt() else 0
        if (ep > 0) {
            // our side writes with the "Read" key on this channel (named from the TV's point of view)
            val outK = hkdf("Events-Salt", "Events-Read-Encryption-Key", secret)
            val inK = hkdf("Events-Salt", "Events-Write-Encryption-Key", secret)
            var i = 0
            while (i < 5 && eventSocket == null) {
                try {
                    val s = Socket()
                    s.connect(InetSocketAddress(host, ep), 5000)
                    eventSocket = s
                } catch (e: IOException) {
                    if (i == 4) throw e
                    Thread.sleep(1000)
                }
                i++
            }
            val es = eventSocket ?: throw IOException("the TV refused the event channel")
            val hap = Hap(outK, inK)
            val t2 = Thread(Runnable { eventLoop(es, hap) }, "airplay-events")
            t2.isDaemon = true
            t2.start()
        }
        c.rtsp("RECORD", null, null, null, null)
    }

    private fun loop(v2: Boolean) {
        val c = conn ?: throw IOException("not connected")
        var started = false
        var idle = 0
        var lastFeedback = 0L
        var lastInfo = 0L
        var seeked = startSec < 5
        while (true) {
            val cmd = cmds.poll(250, TimeUnit.MILLISECONDS)
            if (cmd != null) {
                when (cmd[0]) {
                    "stop" -> {
                        try {
                            c.http("POST", "/stop", null, null)
                        } catch (e: IOException) {
                            // closing anyway
                        }
                        throw InterruptedException("stopped")
                    }
                    "pause" -> {
                        rate(v2, 0.0)
                        paused = true
                    }
                    "play" -> {
                        rate(v2, 1.0)
                        paused = false
                    }
                    "seek" -> scrub(v2, cmd[1].toDouble())
                    "rate" -> {
                        val value = cmd[1].toDoubleOrNull()
                        if (value != null) {
                            rate(v2, value)
                            paused = value == 0.0
                        }
                    }
                    "volume" -> {
                        val value = cmd[1].toDoubleOrNull()
                        if (value != null) volume(v2, value)
                    }
                    else -> Unit
                }
                lastInfo = 0
            }
            val now = System.currentTimeMillis()
            if (v2 && now - lastFeedback > 2000) {
                lastFeedback = now
                c.rtsp("POST", "/feedback", null, null, null)
            }
            if (now - lastInfo < 1000) continue
            lastInfo = now
            val r = c.http("GET", "/playback-info", null, null)
            val o = plistRead(r.body)
            val m = if (o is Map<*, *>) o else null
            val error = m?.get("error")
            if (error is Map<*, *>) {
                throw IOException("the TV could not play this video (${error["code"]})")
            }
            if (m != null && m.containsKey("duration")) {
                started = true
                idle = 0
                dur = num(m["duration"], 0.0)
                pos = num(m["position"], pos)
                val rateVal = num(m["rate"], 1.0)
                paused = rateVal == 0.0
                if (!seeked && dur > 0 && pos < startSec - 5) {
                    seeked = true
                    scrub(v2, startSec)
                } else if (!seeked && dur > 0) {
                    seeked = true
                }
                events.state(if (paused) "paused" else "playing", pos, dur, null)
            } else {
                idle++
                if (idle > if (started) 5 else 30) {
                    if (started) {
                        events.state("ended", pos, dur, null)
                        return
                    }
                    throw IOException("the TV did not start the video")
                }
            }
        }
    }

    private fun rate(v2: Boolean, r: Double) {
        val c = conn ?: throw IOException("not connected")
        val u = String.format(Locale.US, "/rate?value=%f", r)
        if (v2) c.rtsp("POST", u, null, null, null) else c.http("POST", u, null, null)
    }

    private fun volume(v2: Boolean, v: Double) {
        val c = conn ?: throw IOException("not connected")
        val u = String.format(Locale.US, "/volume?value=%f", v.coerceIn(0.0, 1.0))
        if (v2) c.rtsp("POST", u, null, null, null) else c.http("POST", u, null, null)
    }

    private fun scrub(v2: Boolean, at: Double) {
        val c = conn ?: throw IOException("not connected")
        val u = String.format(Locale.US, "/scrub?position=%f", maxOf(0.0, at))
        if (v2) c.rtsp("POST", u, null, null, null) else c.http("POST", u, null, null)
        pos = at
    }

    private fun close() {
        conn?.close()
        try {
            eventSocket?.close()
        } catch (e: IOException) {
            // gone
        }
        timing?.close()
    }
}

/** answers the TV's NTP-style timing requests (32-byte packets) */
private fun timingLoop(s: DatagramSocket) {
    val buf = ByteArray(128)
    while (!s.isClosed) {
        try {
            val p = DatagramPacket(buf, buf.size)
            s.receive(p)
            if (p.length < 32) continue
            val q = p.data.copyOf(32)
            val o = ByteArray(32)
            o[0] = q[0]
            o[1] = 0xd3.toByte()
            o[2] = 0
            o[3] = 7
            System.arraycopy(q, 24, o, 8, 8) // their send time becomes the reference time
            val now = ntpNow()
            writeNtp(o, 16, now)
            writeNtp(o, 24, now)
            s.send(DatagramPacket(o, 32, p.socketAddress))
        } catch (e: IOException) {
            if (s.isClosed) return
        }
    }
}

private fun ntpNow(): LongArray {
    val ms = System.currentTimeMillis()
    return longArrayOf(ms / 1000 + 2208988800L, ((ms % 1000) shl 32) / 1000)
}

private fun writeNtp(o: ByteArray, at: Int, t: LongArray) {
    for (i in 0 until 4) {
        o[at + i] = (t[0] ushr (8 * (3 - i))).toByte()
        o[at + 4 + i] = (t[1] ushr (8 * (3 - i))).toByte()
    }
}

/** the TV sends RTSP-style requests on the event channel; each gets a plain 200 */
private fun eventLoop(s: Socket, hap: Hap) {
    try {
        val input: InputStream = HapIn(s.getInputStream(), hap)
        val out: OutputStream = s.getOutputStream()
        while (!s.isClosed) {
            val first = readLine(input)
            if (first.isEmpty()) continue
            val q = Req()
            val p = first.split(" ")
            q.method = p[0]
            q.proto = if (p.size > 2) p[2] else "RTSP/1.0"
            readHeaders(input, q.headers)
            q.body = readBody(input, q.header("Content-Length"))
            val h = LinkedHashMap<String, String>()
            h["Content-Length"] = "0"
            h["Audio-Latency"] = "0"
            val server = q.header("Server")
            if (server != null) h["Server"] = server
            val cseq = q.header("CSeq")
            if (cseq != null) h["CSeq"] = cseq
            synchronized(hap) {
                out.write(hap.seal(format(q.proto + " 200 OK", h, null)))
                out.flush()
            }
        }
    } catch (e: IOException) {
        // channel closed
    }
}
