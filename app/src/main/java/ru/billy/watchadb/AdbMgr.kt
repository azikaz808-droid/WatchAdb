package ru.billy.watchadb

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

class AdbMgr private constructor(ctx: Context) : AbsAdbConnectionManager() {

    private lateinit var priv: PrivateKey
    private lateinit var cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        val keyFile = File(ctx.filesDir, "adb.key")
        val certFile = File(ctx.filesDir, "adb.crt")
        var loaded = false
        if (keyFile.exists() && certFile.exists()) {
            try {
                priv = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                cert = certFile.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
                loaded = true
            } catch (_: Exception) {
                loaded = false
            }
        }
        if (!loaded) {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val kp = kpg.generateKeyPair()
            val pub = kp.public
            priv = kp.private

            val notBefore = Date()
            val notAfter = Date(System.currentTimeMillis() + 3650L * 86400000L)
            val subject = X500Name("CN=WatchAdb")
            val builder = JcaX509v3CertificateBuilder(
                subject, BigInteger.valueOf(System.currentTimeMillis()), notBefore, notAfter, subject, pub
            )
            val signer = JcaContentSignerBuilder("SHA512withRSA").build(priv)
            val c = JcaX509CertificateConverter()
                .setProvider(BouncyCastleProvider())
                .getCertificate(builder.build(signer))
            cert = c

            keyFile.writeBytes(priv.encoded)
            certFile.writeBytes(c.encoded)
        }
    }

    override fun getPrivateKey(): PrivateKey = priv
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "WatchAdb"

    companion object {
        @Volatile private var inst: AdbMgr? = null
        fun get(ctx: Context): AdbMgr =
            inst ?: synchronized(this) {
                inst ?: AdbMgr(ctx.applicationContext).also { inst = it }
            }
    }
}