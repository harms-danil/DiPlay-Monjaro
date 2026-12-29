package com.shilapi.xcertplay.airplay

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The engine hands the frames of the cluster stream, and only those, to the session's hidden map watch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class HiddenClusterStreamWiringTest {
    private val token = Any()

    @Test fun framesOfAHiddenClusterMapAreCounted() = assertSame(token, hiddenAsAfterOneFrame(type = 111))

    @Test fun framesOfTheMainScreenAreNot() = assertNull(hiddenAsAfterOneFrame(type = 110))

    /** What the watch holds once the frame of screen stream [type] has been handled, with the map hidden. */
    private fun hiddenAsAfterOneFrame(type: Int): Any? {
        val frames = LinkedBlockingQueue<Int>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onVideoFrame(type: Int, naluBytes: ByteArray) { frames += naluBytes.size }
        })
        val control = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { Socket(it.inetAddress, it.localPort) }
        val session = session(control)
        val content = Class.forName("com.shilapi.xcertplay.airplay.AirPlaySession\$ClusterContent").declaredConstructors
            .single { it.parameterCount == 5 }.apply { isAccessible = true }.newInstance(1, null, null, false, token)
        field(session, "clusterContent").set(session, content)
        try {
            val stream = mapOf<String, Any?>("streamConnectionID" to 42L)
            val key = CarPlayMediaEngine::class.java.getDeclaredMethod("outputKey", AirPlaySession::class.java, Map::class.java)
                .apply { isAccessible = true }.invoke(engine, session, stream) as ByteArray
            val port = engine.onScreen(session, type, stream)
            assertNotNull(port)
            Socket(InetAddress.getLoopbackAddress(), port!!).use { peer ->
                // The second frame arrives only after the first one was handled whole, the watch included.
                repeat(2) { peer.getOutputStream().write(sealedFrame(key, it.toLong())) }
                peer.getOutputStream().flush()
                repeat(2) { assertEquals(6, frames.poll(10, TimeUnit.SECONDS)) }
            }
            val watch = field(session, "hiddenClusterWatch").get(session)!!
            return field(watch, "hiddenAs").get(watch)
        } finally {
            engine.onSessionClosed(session)
            session.close()
        }
    }

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name).apply { isAccessible = true }

    private fun sealedFrame(key: ByteArray, counter: Long): ByteArray {
        val plain = byteArrayOf(0, 0, 0, 2, 0x65, 0x11)
        val header = ByteArray(128).also { it[0] = (plain.size + ScreenCodec.TAG_SIZE).toByte() }
        return header + AirPlayCrypto.chachaSeal(key, AirPlayCrypto.nonce64(counter), plain, header)
    }

    private fun session(socket: Socket) = AirPlaySession(
        socket = socket,
        config = AirPlayConfig(
            deviceName = "test", deviceId = "02:00:00:00:00:02", btMac = "02:00:00:00:00:01",
            sourceVersion = "1.0", main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
        ),
        identity = AirPlayIdentity.generate(), pairings = PairingStore(), mfi = null,
        listener = object : AirPlaySessionListener {}, media = object : AirPlayMediaHandler {},
    ).also {
        field(it.pairVerify, "sharedSecret").set(it.pairVerify, ByteArray(32).also(SecureRandom()::nextBytes))
    }
}
