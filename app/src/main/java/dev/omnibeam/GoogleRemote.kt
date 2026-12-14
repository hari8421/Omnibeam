package dev.omnibeam

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.google.protobuf.ByteString
import com.google.protobuf.CodedInputStream
import com.google.protobuf.MessageLite
import com.google.polo.wire.protobuf.PoloProto.*
import remote.Remotemessage.*
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.*
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.*

class GoogleRemote(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("google-tv", Context.MODE_PRIVATE)
    @Volatile private var pairing: SSLSocket? = null
    private var pairingId: Long? = null
    fun paired(d: Device) = prefs.contains("peer-${d.id}")
    private val alias = "Omnibeam-TV"
    private val keys by lazy {
        KeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
            if (!containsAlias(alias)) {
                val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setKeySize(2048).setDigests("SHA-256", "SHA-384", "SHA-512", "SHA-1", "NONE")
                    .setSignaturePaddings("PKCS1", "PSS").build()
                KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
            }
        }
    }
    private fun pin(cert: X509Certificate) = android.util.Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded), android.util.Base64.NO_WRAP)

    private fun socket(d: Device, enroll: Boolean): SSLSocket {
        val km = object : X509KeyManager {
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, s: Socket?) = alias
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(alias)
            override fun getPrivateKey(a: String?) = keys.getKey(alias, null) as PrivateKey
            override fun getCertificateChain(a: String?) = arrayOf(keys.getCertificate(alias) as X509Certificate)
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, s: Socket?): String? = null
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?): Array<String>? = null
        }
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) { throw CertificateException() }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                // Enrollment authenticates the peer via the TV's displayed PIN before storing its key.
                if (!enroll && pin(chain.first()) != prefs.getString("peer-${d.id}", null))
                    throw CertificateException("TV identity changed. Pair again.")
            }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(arrayOf(km), arrayOf(trust), SecureRandom()) }
        val socket = tls.socketFactory.createSocket() as SSLSocket
        try {
            socket.connect(InetSocketAddress(d.endpoint, if (enroll) 6467 else 6466), 6000)
            socket.soTimeout = 10000
            socket.startHandshake()
            return socket
        } catch (e: Exception) { socket.close(); throw e }
    }
    private fun SSLSocket.readFrame(): ByteArray {
        val input = inputStream
        val first = input.read()
        check(first >= 0) { "TV closed connection" }
        val length = CodedInputStream.readRawVarint32(first, input)
        require(length in 0..262144) { "Invalid TV message size" }
        return ByteArray(length).also { DataInputStream(input).readFully(it) }
    }
    private fun SSLSocket.write(m: MessageLite) { m.writeDelimitedTo(outputStream); outputStream.flush() }
    private fun envelope() = OuterMessage.newBuilder().setProtocolVersion(2).setStatus(OuterMessage.Status.STATUS_OK)
    private fun exchange(s: SSLSocket, m: OuterMessage.Builder): OuterMessage {
        s.write(m.build())
        return OuterMessage.parseFrom(s.readFrame()).also { check(it.status == OuterMessage.Status.STATUS_OK) { "TV rejected pairing" } }
    }
    fun begin(d: Device) {
        close()
        val s = socket(d,true)
        pairing = s
        pairingId = d.id
        try {
            check(exchange(s,envelope().setPairingRequest(PairingRequest.newBuilder().setServiceName("atvremote").setClientName("Omnibeam"))).hasPairingRequestAck())
            val encoding = Options.Encoding.newBuilder().setType(Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL).setSymbolLength(6)
            val input = Options.RoleType.ROLE_TYPE_INPUT
            check(exchange(s,envelope().setOptions(Options.newBuilder().addInputEncodings(encoding).setPreferredRole(input))).hasOptions())
            check(exchange(s,envelope().setConfiguration(Configuration.newBuilder().setEncoding(encoding).setClientRole(input))).hasConfigurationAck())
        } catch (e: Exception) { close(); throw e }
    }
    fun finish(d: Device, code: String) {
        val s = checkNotNull(pairing) { "Start pairing again" }
        try {
            require(d.id == pairingId && code.matches(Regex("[0-9a-fA-F]{6}"))) { "Enter the six characters on the TV" }
            val cert = s.session.peerCertificates.first() as X509Certificate
            val digest = MessageDigest.getInstance("SHA-256")
            for (key in listOf(keys.getCertificate(alias).publicKey, cert.publicKey)) {
                val rsa = key as RSAPublicKey
                for (number in listOf(rsa.modulus,rsa.publicExponent)) digest.update(number.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
            }
            val bytes = code.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val secret = digest.digest(bytes.copyOfRange(1,3))
            require(secret[0] == bytes[0]) { "Incorrect code. Pair again." }
            check(exchange(s,envelope().setSecret(Secret.newBuilder().setSecret(ByteString.copyFrom(secret)))).hasSecretAck())
            prefs.edit().putString("peer-${d.id}",pin(cert)).apply()
        } finally { close() }
    }
    fun key(d: Device, key: Int) {
        check(paired(d)) { "Pair this TV first" }
        socket(d,false).use { s ->
            var features = 0
            repeat(32) {
                val m = RemoteMessage.parseFrom(s.readFrame())
                val reply = RemoteMessage.newBuilder()
                when {
                    m.hasRemoteConfigure() -> {
                        features = m.remoteConfigure.code1 and 35
                        check(features and 2 != 0) { "TV does not support key input" }
                        reply.setRemoteConfigure(RemoteConfigure.newBuilder().setCode1(features).setDeviceInfo(
                            RemoteDeviceInfo.newBuilder().setUnknown1(1).setUnknown2("1").setPackageName("Omnibeam").setAppVersion("1")))
                    }
                    m.hasRemoteSetActive() -> reply.setRemoteSetActive(RemoteSetActive.newBuilder().setActive(features))
                    m.hasRemotePingRequest() -> reply.setRemotePingResponse(RemotePingResponse.newBuilder().setVal1(m.remotePingRequest.val1))
                    m.hasRemoteStart() -> {
                        s.write(reply.setRemoteKeyInject(RemoteKeyInject.newBuilder().setKeyCodeValue(key).setDirection(RemoteDirection.SHORT)).build())
                        return
                    }
                    m.hasRemoteError() -> error("Android TV rejected the session")
                    else -> return@repeat
                }
                s.write(reply.build())
            }
            error("Android TV did not become ready")
        }
    }
    fun close() { pairing?.close(); pairing = null; pairingId = null }
}
