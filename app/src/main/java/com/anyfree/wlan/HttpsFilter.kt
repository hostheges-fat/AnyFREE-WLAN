package com.anyfree.wlan

import android.content.Context
import android.content.Intent
import android.security.KeyChain
import com.anyfree.core.FilterEngine
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Security
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * HTTPS 过滤骨架：本地 CA 生成/引导安装 + 按域名签叶子证书。
 * 现实边界（如实标注）：安卓 7+ App 默认不信任用户 CA，淘宝/支付宝/微信等
 * 还做证书固定——解密对它们无效，硬解断网。有效范围：浏览器、信任用户 CA
 * 且未固定的 App。淘宝支付宝的广告主要靠 DNS 域名拦截那层。
 * CA 私钥只存应用私有目录，不进代码/日志/Git。
 */
object HttpsFilter {
    private const val CA_FILE = "anyfree-ca.p12"
    private const val ALIAS = "anyfree-ca"
    // 仅本机文件保护用，非用户密钥
    private val storePass = "anyfree-local".toCharArray()
    @Volatile private var engine: FilterEngine? = null
    private val leafCache = ConcurrentHashMap<String, SSLContext>()

    init { if (Security.getProvider("BC") == null) Security.addProvider(BouncyCastleProvider()) }

    fun rules(context: Context): FilterEngine = engine ?: synchronized(this) {
        engine ?: FilterEngine(
            context.assets.open("cn-platform-rules.txt").bufferedReader().readLines()
        ).also { engine = it }
    }

    fun caExists(context: Context): Boolean = File(context.filesDir, CA_FILE).exists()

    /** 生成本地 CA（RSA 2048，10 年）。已存在不覆盖。 */
    fun ensureCa(context: Context): X509Certificate {
        loadCa(context)?.let { return it.second }
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val name = X500Name("CN=AnyFREE WLAN,O=AnyFREE")
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(
            name, BigInteger.valueOf(now), Date(now - 86400_000),
            Date(now + 10L * 365 * 86400_000), name, kp.public
        ).addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            .addExtension(Extension.keyUsage, true,
                KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
        val cert = JcaX509CertificateConverter().setProvider("BC").getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withRSA").setProvider("BC").build(kp.private))
        )
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        ks.setKeyEntry(ALIAS, kp.private, storePass, arrayOf(cert))
        File(context.filesDir, CA_FILE).outputStream().use { ks.store(it, storePass) }
        return cert
    }

    private fun loadCa(context: Context): Pair<KeyPair, X509Certificate>? {
        val f = File(context.filesDir, CA_FILE); if (!f.exists()) return null
        val ks = KeyStore.getInstance("PKCS12")
        f.inputStream().use { ks.load(it, storePass) }
        val key = ks.getKey(ALIAS, storePass) as? java.security.PrivateKey ?: return null
        val cert = ks.getCertificate(ALIAS) as X509Certificate
        return KeyPair(cert.publicKey, key) to cert
    }

    /** 系统证书安装引导（用户手动确认，装到用户 CA 区）。 */
    fun installIntent(context: Context): Intent {
        val cert = ensureCa(context)
        return KeyChain.createInstallIntent().apply {
            putExtra(KeyChain.EXTRA_CERTIFICATE, cert.encoded)
            putExtra(KeyChain.EXTRA_NAME, "AnyFREE WLAN")
        }
    }

    /** 用户 CA 区里有没有我们的证书（按主体名匹配）。 */
    fun caInstalled(): Boolean = runCatching {
        val ks = KeyStore.getInstance("AndroidCAStore").apply { load(null, null) }
        ks.aliases().toList().any { alias ->
            alias.startsWith("user:") &&
                (ks.getCertificate(alias) as? X509Certificate)
                    ?.subjectX500Principal?.name?.contains("AnyFREE") == true
        }
    }.getOrDefault(false)

    /** 为 host 签叶子证书的 SSLContext（缓存）。无 CA 返回 null。 */
    fun sslContextFor(context: Context, host: String): SSLContext? {
        leafCache[host]?.let { return it }
        val (caKp, caCert) = loadCa(context) ?: return null
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(
            X500Name(caCert.subjectX500Principal.name),
            BigInteger.valueOf(now), Date(now - 86400_000),
            Date(now + 365L * 86400_000), X500Name("CN=$host"), kp.public
        ).addExtension(Extension.subjectAlternativeName, false,
            GeneralNames(GeneralName(GeneralName.dNSName, host)))
            .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        val leaf = JcaX509CertificateConverter().setProvider("BC").getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withRSA").setProvider("BC").build(caKp.private))
        )
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        ks.setKeyEntry("leaf", kp.private, storePass, arrayOf(leaf, caCert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, storePass)
        return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
            .also { leafCache[host] = it }
    }
}
