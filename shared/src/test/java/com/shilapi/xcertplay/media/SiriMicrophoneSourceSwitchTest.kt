package com.shilapi.xcertplay.media

import android.Manifest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION
import android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION
import com.shilapi.xcertplay.airplay.MicrophoneConfig
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.util.ReflectionHelpers

/** Siri's microphone tries both sources until one is heard: a Monjaro refuses to start it while another app records. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25, 28], manifest = Config.NONE, shadows = [SiriMicrophoneSourceSwitchTest.Builder::class])
class SiriMicrophoneSourceSwitchTest {
    private val diagnostics = CopyOnWriteArrayList<String>()
    private var uplink: MicrophoneUplink? = null

    @Before fun setUp() {
        Builder.built.clear()
        Builder.beforeBuild = {}
        Builder.behaviour = { _, _ -> Behaviour.SOUND }
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    @After fun tearDown() {
        Builder.beforeBuild = {}
        uplink?.close()
        assertEquals("a released recorder was used", emptyList<String>(), Builder.built.flatMap { it.misuse })
    }

    @Test fun aRefusedStartTriesTheOtherSourceAtOnce() {
        Builder.behaviour = { source, _ -> if (source == VOICE_RECOGNITION) Behaviour.REFUSED else Behaviour.SOUND }
        start(switchMillis = 60_000)

        await { line("first sound") != null }

        assertEquals(listOf(VOICE_RECOGNITION, VOICE_COMMUNICATION), sources())
        assertTrue(Builder.built.first().released)
        assertTrue(log(), line("failure")!!.contains("source=VOICE_RECOGNITION"))
        assertTrue(log(), line("failure")!!.contains("stage=RECORDING"))
        assertTrue(log(), line("source switched")!!.contains("source=VOICE_COMMUNICATION"))
        assertTrue(log(), line("source switched")!!.contains("attempt=1 previous=VOICE_RECOGNITION recording=true"))
        assertTrue(log(), line("first sound")!!.contains("source=VOICE_COMMUNICATION"))
        assertTrue(log(), line("first sound")!!.contains("switches=1"))
    }

    @Test fun theFirstSourceIsTriedAgainOnceTheOtherAppLetsGo() {
        Builder.behaviour = { _, index -> if (index < 4) Behaviour.REFUSED else Behaviour.SOUND }
        start(switchMillis = 20)

        await { line("first sound") != null }

        assertEquals(listOf(VOICE_RECOGNITION, VOICE_COMMUNICATION, VOICE_RECOGNITION, VOICE_COMMUNICATION,
            VOICE_RECOGNITION), sources())
        assertTrue(Builder.built.dropLast(1).all { it.released })
    }

    @Test fun aSourceThatRecordsOnlyZerosIsSwitched() {
        Builder.behaviour = { source, _ -> if (source == VOICE_RECOGNITION) Behaviour.ZEROS else Behaviour.SOUND }
        start(switchMillis = 50)

        await { line("first sound") != null }

        assertEquals(listOf(VOICE_RECOGNITION, VOICE_COMMUNICATION), sources())
    }

    @Test fun zerosAreGivenLongerThanARefusedStartAndNeverLeaveTheSecondSource() {
        Builder.behaviour = { _, _ -> Behaviour.ZEROS }
        start(switchMillis = 50)

        await { Builder.built.size == 2 }
        val waitedMillis = (Builder.built[1].builtNs - Builder.built[0].builtNs) / 1_000_000
        Thread.sleep(500)

        assertTrue("waited $waitedMillis ms", waitedMillis >= 200)
        assertEquals(listOf(VOICE_RECOGNITION, VOICE_COMMUNICATION), sources())
        assertEquals(AudioRecord.RECORDSTATE_RECORDING, Builder.built.last().recordingState)
    }

    @Test fun anEmptyReadAmongZerosDoesNotSwitchEarly() {
        Builder.behaviour = { source, _ ->
            if (source == VOICE_RECOGNITION) Behaviour.ZEROS_WITH_GAPS else Behaviour.SOUND
        }
        start(switchMillis = 100)

        await { Builder.built.size == 2 }

        val waitedMillis = (Builder.built[1].builtNs - Builder.built[0].builtNs) / 1_000_000
        assertTrue("waited $waitedMillis ms", waitedMillis >= 400)
    }

    @Test fun aReadErrorMovesOnToTheOtherSource() {
        Builder.behaviour = { source, _ -> if (source == VOICE_RECOGNITION) Behaviour.READ_ERROR else Behaviour.SOUND }
        start(switchMillis = 20)

        await { line("first sound") != null }

        assertEquals(listOf(VOICE_RECOGNITION, VOICE_COMMUNICATION), sources())
    }

    @Test fun aMicrophoneThatStopsAfterBeingHeardIsRestartedNotReplaced() {
        Builder.behaviour = { _, _ -> Behaviour.SOUND_THEN_NOTHING }
        start(switchMillis = 20)

        await { line("recording restarted") != null }

        assertTrue(log(), line("recording restarted")!!.contains("reason=no-audio"))
        assertEquals(listOf(VOICE_RECOGNITION), sources())
    }

    @Test fun aRecorderBuiltWhileTheStreamClosesIsReleasedAndNeverStarted() {
        val building = CountDownLatch(1)
        val finish = CountDownLatch(1)
        Builder.behaviour = { _, index -> if (index == 0) Behaviour.REFUSED else Behaviour.SOUND }
        Builder.beforeBuild = { index ->
            if (index == 1) {
                building.countDown()
                while (finish.count > 0) runCatching { finish.await() }
            }
        }
        start(switchMillis = 20)
        assertTrue(building.await(5, TimeUnit.SECONDS))

        requireNotNull(uplink).close()
        finish.countDown()

        await { Builder.built.size == 2 && Builder.built.last().released }
        assertEquals(0, Builder.built.last().starts)
    }

    @Test fun aWorkingMicrophoneIsKeptEvenWhenItLaterRecordsZeros() {
        Builder.behaviour = { _, _ -> Behaviour.SOUND_THEN_ZEROS }
        start(switchMillis = 30)

        await { line("first sound") != null }
        Thread.sleep(200)

        assertEquals(listOf(VOICE_RECOGNITION), sources())
        assertTrue(log(), line("first sound")!!.contains("switches=0"))
    }

    @Test fun aMicrophoneNobodyGivesIsNotTriedForever() {
        Builder.behaviour = { _, _ -> Behaviour.REFUSED }
        start(switchMillis = 5)

        await { Builder.built.size == 11 }
        Thread.sleep(100)

        assertEquals(11, Builder.built.size)
        assertTrue(Builder.built.last().reads < 200)
    }

    @Test fun aSourceThatCannotBeBuiltFallsBackToThePreviousOne() {
        Builder.behaviour = { source, index ->
            if (source == VOICE_COMMUNICATION) null else if (index == 0) Behaviour.REFUSED else Behaviour.SOUND
        }
        start(switchMillis = 60_000)

        await { line("first sound") != null }

        assertEquals(listOf(VOICE_RECOGNITION, VOICE_RECOGNITION), sources())
        assertTrue(log(), line("first sound")!!.contains("source=VOICE_RECOGNITION"))
    }

    @Test fun recordersThatCannotBeBuiltForAMomentAreTriedAgain() {
        val refusals = AtomicInteger()
        Builder.behaviour = { _, index ->
            if (index == 0) Behaviour.REFUSED else if (refusals.incrementAndGet() <= 4) null else Behaviour.SOUND
        }
        start(switchMillis = 20)

        await { line("first sound") != null }

        assertEquals(listOf(VOICE_RECOGNITION, VOICE_COMMUNICATION), sources())
        assertTrue(log(), line("first sound")!!.contains("switches=3"))
    }

    @Test fun recordersThatCanNeverBeBuiltEndTheCapture() {
        Builder.behaviour = { _, index -> if (index == 0) Behaviour.REFUSED else null }
        start(switchMillis = 5)

        await { line("stats")?.endsWith("ended=true") == true }

        assertTrue(Builder.built.single().released)
    }

    @Test fun closingWhileSearchingReleasesEveryRecorder() {
        Builder.behaviour = { _, _ -> Behaviour.REFUSED }
        start(switchMillis = 5)
        await { Builder.built.size >= 3 }

        requireNotNull(uplink).close()
        val count = Builder.built.size
        Thread.sleep(100)

        assertEquals(count, Builder.built.size)
        assertTrue(Builder.built.all { it.released })
    }

    @Test fun aCallNeverSwitchesItsSource() {
        Builder.behaviour = { _, _ -> Behaviour.REFUSED }
        start(switchMillis = 5, audioType = "telephony")

        Thread.sleep(300)

        assertEquals(1, Builder.built.size)
        assertEquals(null, line("source switched"))
    }

    private fun sources() = Builder.built.map { it.testSource }
    private fun line(kind: String) = diagnostics.firstOrNull { it.startsWith("Microphone: $kind ") }
    private fun log() = diagnostics.joinToString("\n")

    private fun await(done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            assertTrue("timed out\n${log()}", System.nanoTime() < end)
            Thread.sleep(5)
        }
    }

    private fun start(switchMillis: Long, audioType: String = "speechrecognition") {
        val config = MicrophoneConfig(audioType = audioType, sampleRate = 16_000, channels = 1, payloadType = 100,
            frameMillis = 20, host = InetAddress.getLoopbackAddress(), port = 9, key = ByteArray(32))
        val next = MicrophoneUplink(config, onDiagnostic = diagnostics::add, noAudioRestartMillis = 50,
            speechSwitchMillis = switchMillis)
        uplink = next
        assertTrue(next.start())
    }

    enum class Behaviour { REFUSED, READ_ERROR, ZEROS, ZEROS_WITH_GAPS, SOUND, SOUND_THEN_ZEROS, SOUND_THEN_NOTHING }

    /** Keeps Android's own behaviour for a refused start: no exception, still stopped, reads return 0 at once. */
    class TestRecorder(val testSource: Int, private val behaviour: Behaviour) : AudioRecord(testSource, 16_000,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 4096) {
        val builtNs: Long = System.nanoTime()
        @Volatile var released = false
            private set
        @Volatile var reads = 0
            private set
        @Volatile var starts = 0
            private set
        val misuse = CopyOnWriteArrayList<String>()
        @Volatile private var recording = false

        override fun startRecording() {
            if (released) throw IllegalStateException("startRecording() called on an uninitialized AudioRecord.")
            starts++
            // After a read error this head unit also refuses to start the same recorder again.
            recording = behaviour != Behaviour.REFUSED && !(behaviour == Behaviour.READ_ERROR && starts > 1)
        }
        override fun getRecordingState(): Int = if (recording) RECORDSTATE_RECORDING else RECORDSTATE_STOPPED
        override fun stop() {
            if (released) throw IllegalStateException("stop() called on an uninitialized AudioRecord.")
            recording = false
        }
        override fun release() {
            released = true
            recording = false
            super.release()
        }

        override fun read(audioData: ByteArray, offsetInBytes: Int, sizeInBytes: Int, readMode: Int): Int {
            // close() releases the last recorder under a running read; one that was replaced is never read again.
            if (released) {
                if (SiriMicrophoneSourceSwitchTest.Builder.built.last() !== this) misuse += "read"
                return ERROR_INVALID_OPERATION
            }
            reads++
            if (!recording) return 0
            if (behaviour == Behaviour.READ_ERROR) return ERROR_INVALID_OPERATION
            if (behaviour == Behaviour.SOUND_THEN_NOTHING && reads > 1) return 0
            if (behaviour == Behaviour.ZEROS_WITH_GAPS && reads % 5 == 0) return 0
            Thread.sleep(5)
            val sound = behaviour == Behaviour.SOUND || (reads == 1 && behaviour != Behaviour.ZEROS && behaviour != Behaviour.ZEROS_WITH_GAPS)
            audioData.fill(if (sound) 1 else 0, offsetInBytes, offsetInBytes + sizeInBytes)
            return sizeInBytes
        }
    }

    @Implements(AudioRecord.Builder::class)
    class Builder {
        @RealObject private lateinit var builder: AudioRecord.Builder

        @Implementation fun build(): AudioRecord {
            val source = ReflectionHelpers.callInstanceMethod<Int>(
                ReflectionHelpers.getField<AudioAttributes>(builder, "mAttributes"), "getCapturePreset")
            beforeBuild(built.size)
            val next = behaviour(source, built.size) ?: throw UnsupportedOperationException("Unsupported test source")
            return TestRecorder(source, next).also { built += it }
        }

        companion object {
            val built = CopyOnWriteArrayList<TestRecorder>()
            @Volatile var beforeBuild: (Int) -> Unit = {}
            @Volatile var behaviour: (Int, Int) -> Behaviour? = { _, _ -> Behaviour.SOUND }
        }
    }
}
