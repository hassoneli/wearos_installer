package com.hassoneli.wearosinstaller.adb

import android.content.Context
import android.os.Build
import android.sun.misc.BASE64Encoder
import android.sun.security.provider.X509Factory
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateExtensions
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.KeyIdentifier
import android.sun.security.x509.PrivateKeyUsageExtension
import android.sun.security.x509.SubjectKeyIdentifierExtension
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbConnection
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Persistent ADB keypair & TLS pairing provider.
 *
 * Keeps a single RSA-2048 keypair + 25-year X.509 certificate in app-private storage so once a
 * Wear OS watch is paired, reconnecting across random wireless debugging ports never requires
 * re-pairing.
 */
class WearAdbConnectionManager private constructor(context: Context) : AbsAdbConnectionManager() {

    private val privateKey: PrivateKey
    private val certificate: Certificate
    private val deviceDisplayName: String = "WearOSInstaller@${Build.MODEL.ifBlank { "Android" }}"

    init {
        api = maxOf(Build.VERSION.SDK_INT, Build.VERSION_CODES.R)
        setTimeout(10, TimeUnit.SECONDS)

        val keyDir = File(context.applicationContext.filesDir, "adb_keys").apply { mkdirs() }
        val keyFile = File(keyDir, "adb_private.pk8")
        val certFile = File(keyDir, "adb_cert.pem")

        val loaded = loadExistingKeyPair(keyFile, certFile)
        if (loaded != null) {
            privateKey = loaded.first
            certificate = loaded.second
        } else {
            val generated = generateAndSaveKeyPair(keyFile, certFile)
            privateKey = generated.first
            certificate = generated.second
        }
    }

    override fun getPrivateKey(): PrivateKey = privateKey

    override fun getCertificate(): Certificate = certificate

    override fun getDeviceName(): String = deviceDisplayName

    /**
     * Builds an independent [AdbConnection] without holding [AbsAdbConnectionManager]'s internal
     * monitor lock, allowing non-blocking force-close on disconnect or cancel.
     */
    fun createDirectConnection(host: String, port: Int): AdbConnection {
        return AdbConnection.create(host, port, privateKey, certificate, api).apply {
            setDeviceName(deviceDisplayName)
        }
    }

    private fun loadExistingKeyPair(keyFile: File, certFile: File): Pair<PrivateKey, Certificate>? {
        if (!keyFile.exists() || !certFile.exists()) return null
        return runCatching {
            val privBytes = keyFile.readBytes()
            val priv = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privBytes))
            val cert = FileInputStream(certFile).use { input ->
                CertificateFactory.getInstance("X.509").generateCertificate(input)
            }
            if (cert is X509Certificate) {
                cert.checkValidity()
            }
            priv to cert
        }.getOrNull()
    }

    private fun generateAndSaveKeyPair(keyFile: File, certFile: File): Pair<PrivateKey, Certificate> {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, SecureRandom())
        val keyPair = generator.generateKeyPair()
        val publicKey = keyPair.public
        val privKey = keyPair.private

        val subject = "CN=WearOS Installer"
        val algorithmName = "SHA512withRSA"
        val now = System.currentTimeMillis()
        val notBefore = Date(now - TimeUnit.DAYS.toMillis(1))
        val notAfter = Date(now + TimeUnit.DAYS.toMillis(365L * 25L))

        val extensions = CertificateExtensions().apply {
            set(
                "SubjectKeyIdentifier",
                SubjectKeyIdentifierExtension(KeyIdentifier(publicKey).identifier),
            )
            set("PrivateKeyUsage", PrivateKeyUsageExtension(notBefore, notAfter))
        }
        val x500Name = X500Name(subject)
        val serial = SecureRandom().nextInt() and Int.MAX_VALUE
        val info = X509CertInfo().apply {
            set("version", CertificateVersion(2))
            set("serialNumber", CertificateSerialNumber(if (serial == 0) 1 else serial))
            set("algorithmID", CertificateAlgorithmId(AlgorithmId.get(algorithmName)))
            set("subject", CertificateSubjectName(x500Name))
            set("key", CertificateX509Key(publicKey))
            set("validity", CertificateValidity(notBefore, notAfter))
            set("issuer", CertificateIssuerName(x500Name))
            set("extensions", extensions)
        }
        val cert = X509CertImpl(info).apply {
            sign(privKey, algorithmName)
        }

        keyFile.writeBytes(privKey.encoded)
        FileOutputStream(certFile).use { os ->
            os.write(X509Factory.BEGIN_CERT.toByteArray(StandardCharsets.UTF_8))
            os.write('\n'.code)
            BASE64Encoder().encode(cert.encoded, os)
            os.write('\n'.code)
            os.write(X509Factory.END_CERT.toByteArray(StandardCharsets.UTF_8))
        }

        return privKey to cert
    }

    companion object {
        @Volatile
        private var instance: WearAdbConnectionManager? = null

        fun getInstance(context: Context): WearAdbConnectionManager {
            return instance ?: synchronized(this) {
                instance ?: WearAdbConnectionManager(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}
