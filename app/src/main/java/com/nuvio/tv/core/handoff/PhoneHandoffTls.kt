package com.nuvio.tv.core.handoff

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Calendar
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLServerSocketFactory
import javax.net.ssl.X509ExtendedKeyManager
import javax.security.auth.x500.X500Principal

/** A TV-local key. Only the certificate pin, not the private key, is in the pairing QR. */
internal class PhoneHandoffTls private constructor(
    val socketFactory: SSLServerSocketFactory,
    val pin: String
) {
    companion object {
        private const val KEY = "mooncat-phone-handoff-tls"

        @Synchronized
        fun load(): PhoneHandoffTls {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(KEY)) {
                val expiry = Calendar.getInstance().apply { add(Calendar.YEAR, 8) }.time
                val validFrom = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.time
                val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
                generator.initialize(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setCertificateSubject(X500Principal("CN=MoonCat TV local pairing"))
                    .setCertificateNotBefore(validFrom)
                    .setCertificateNotAfter(expiry)
                    .build())
                generator.generateKeyPair()
            }
            val chain = store.getCertificateChain(KEY).map { it as X509Certificate }.toTypedArray()
            chain.first().checkValidity()
            val privateKey = store.getKey(KEY, null) as PrivateKey
            val manager = object : X509ExtendedKeyManager() {
                private fun supports(keyType: String?) = keyType == "EC"
                override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = null
                override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = null
                override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) =
                    if (supports(keyType)) arrayOf(KEY) else null
                override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) =
                    KEY.takeIf { supports(keyType) }
                override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?) =
                    KEY.takeIf { supports(keyType) }
                override fun getCertificateChain(alias: String?) = chain.takeIf { alias == KEY }
                override fun getPrivateKey(alias: String?) = privateKey.takeIf { alias == KEY }
            }
            val context = SSLContext.getInstance("TLS")
            context.init(arrayOf<KeyManager>(manager), null, null)
            val pin = MessageDigest.getInstance("SHA-256").digest(chain.first().encoded).toPhoneHandoffHex()
            return PhoneHandoffTls(context.serverSocketFactory, pin)
        }
    }
}
