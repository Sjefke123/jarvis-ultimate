package nl.jarvis.app.make

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate

/**
 * Android's own APK signature (scheme v2, RSA with SHA-256). GitHub builds without a signature, so the key can stay inside
 * this phone's Keystore: nobody else can publish an update for an app that JARVIS made.
 */
object ApkSign {
    private const val MAGIC = "APK Sig Block 42"; private const val V2 = 0x7109871a; private const val RSA_SHA256 = 0x0103; private const val CHUNK = 1 shl 20

    private class Parts(val cd: Long, val eocd: Long, val end: ByteArray, val signed: Boolean)
    private fun read(f: RandomAccessFile): Parts {
        val n = minOf(f.length(), 65_557L).toInt(); val b = ByteArray(n); f.seek(f.length() - n); f.readFully(b); val i = (n - 22 downTo 0).firstOrNull { le(b, it) == 0x06054b50 && (b[it + 20].toInt() and 255) + ((b[it + 21].toInt() and 255) shl 8) == n - it - 22 } ?: throw IllegalArgumentException("Dit is geen APK.")
        val cd = le(b, i + 16).toLong() and 0xffffffffL; val at = f.length() - n + i; val size = le(b, i + 12).toLong() and 0xffffffffL; require(cd + size == at) { "De APK is beschadigd." }
        val m = ByteArray(16); if (cd >= 32) { f.seek(cd - 16); f.readFully(m) }; return Parts(cd, at, b.copyOfRange(i, n), String(m, Charsets.ISO_8859_1) == MAGIC)
    }
    private fun le(b: ByteArray, i: Int) = ByteBuffer.wrap(b, i, 4).order(ByteOrder.LITTLE_ENDIAN).int
    private fun u32(v: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun u64(v: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()
    private fun pre(vararg p: ByteArray): ByteArray { val d = p.fold(ByteArray(0)) { a, b -> a + b }; return u32(d.size) + d }

    fun signed(apk: File) = RandomAccessFile(apk, "r").use { read(it).signed }

    fun sign(apk: File, to: File, key: PrivateKey, cert: X509Certificate) {
        RandomAccessFile(apk, "r").use { f ->
            val p = read(f); require(!p.signed) { "De APK is al ondertekend." }; val sums = ArrayList<ByteArray>(); val buf = ByteArray(CHUNK)
            fun chunk(b: ByteArray, n: Int) { sums += MessageDigest.getInstance("SHA-256").run { update(0xa5.toByte()); update(u32(n)); update(b, 0, n); digest() } }
            for ((a, z) in listOf(0L to p.cd, p.cd to p.eocd)) { var at = a; f.seek(a); while (at < z) { val n = minOf(CHUNK.toLong(), z - at).toInt(); f.readFully(buf, 0, n); chunk(buf, n); at += n } }; chunk(p.end, p.end.size)
            val top = MessageDigest.getInstance("SHA-256").run { update(0x5a); update(u32(sums.size)); sums.forEach { update(it) }; digest() }
            val data = pre(pre(u32(RSA_SHA256), pre(top))) + pre(pre(cert.encoded)) + pre()
            val sig = Signature.getInstance("SHA256withRSA").run { initSign(key); update(data); sign() }
            val signer = pre(data) + pre(pre(u32(RSA_SHA256), pre(sig))) + pre(cert.publicKey.encoded); val value = pre(pre(signer))
            val pair = u64(4L + value.size) + u32(V2) + value; val size = pair.size + 8L + 16; val block = u64(size) + pair + u64(size) + MAGIC.toByteArray(Charsets.ISO_8859_1)
            to.outputStream().buffered().use { o -> fun copy(a: Long, z: Long) { f.seek(a); var left = z - a; while (left > 0) { val n = f.read(buf, 0, minOf(CHUNK.toLong(), left).toInt()); if (n < 0) error("APK te kort"); o.write(buf, 0, n); left -= n } }
                copy(0, p.cd); o.write(block); copy(p.cd, p.eocd); val end = p.end.copyOf(); u32((p.cd + block.size).toInt()).copyInto(end, 16); o.write(end) }
        }
    }
}
