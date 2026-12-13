package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.iap2.message.Iap2Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarPlayPlaybackStatusTest {
    private fun update(block: com.shilapi.xcertplay.iap2.body.Iap2BodyBuilder.() -> Unit) =
        Iap2Messages.buildRaw(CarPlayPlaybackStatus.NOW_PLAYING_UPDATE, block)

    @Test
    fun reportsOnlyChangesOfThePlaybackStatus() {
        val status = CarPlayPlaybackStatus()

        assertEquals(true, status.accept(update { group(1) { u8(0, 1) } }))
        assertNull(status.accept(update { group(1) { u8(0, 1) } }))
        // Elapsed time alone, as the iPhone sends it every half second: no status, no change.
        assertNull(status.accept(update { group(1) { u32(1, 120_706L) } }))
        assertEquals(false, status.accept(update { group(1) { u8(0, 2) } }))
    }

    @Test
    fun otherMessagesAndSessionEnd() {
        val status = CarPlayPlaybackStatus()
        assertNull(status.accept(Iap2Messages.buildRaw(0x5201) { group(1) { u8(0, 1) } }))
        assertNull(status.clear())

        status.accept(update { group(1) { u8(0, 1) } })
        assertEquals(false, status.clear())
    }

    @Test
    fun retainsIncrementalNowPlayingMetadata() {
        val status = CarPlayPlaybackStatus()

        assertEquals(
            CarPlayNowPlaying(
                title = "Dreams",
                album = "Rumours",
                artist = "Fleetwood Mac",
                durationMillis = 257_000,
            ),
            status.acceptUpdate(update {
                group(0) {
                    string(1, "Dreams")
                    u32(4, 257_000)
                    string(6, "Rumours")
                    string(12, "Fleetwood Mac")
                }
            }),
        )
        assertEquals(
            CarPlayNowPlaying(
                title = "Dreams",
                album = "Rumours",
                artist = "Fleetwood Mac",
                sourceApp = "Music",
                durationMillis = 257_000,
                elapsedMillis = 12_500,
                playing = true,
            ),
            status.acceptUpdate(update {
                group(1) {
                    u8(0, 1)
                    u32(1, 12_500)
                    string(7, "Music")
                }
            }),
        )
    }

    @Test
    fun emptyStringsClearFieldsAndArtworkIdIsRetained() {
        val status = CarPlayPlaybackStatus()
        status.acceptUpdate(update { group(0) { string(1, "Song") } })

        val updated = status.acceptUpdate(update {
            group(0) {
                string(1, "")
                u8(26, 0x81)
            }
        })

        assertNull(updated?.title)
        assertEquals(0x81, updated?.artworkTransferId)
        assertEquals(CarPlayNowPlaying(), status.clearAll())
    }

    // 2026-12-13 Monjaro: the car's screensaver showed a cover with no title. An empty title for the
    // same track (same duration, artist and album) keeps the one the iPhone sent before.
    @Test
    fun emptyTitleForTheSameTrackKeepsTheTitle() {
        val status = CarPlayPlaybackStatus()
        status.acceptUpdate(update {
            group(0) {
                string(1, "Dreams")
                u32(4, 257_000)
                string(6, "Rumours")
                string(12, "Fleetwood Mac")
            }
        })

        assertNull(status.acceptUpdate(update { group(0) { string(1, "") } }))
        assertNull(status.acceptUpdate(update { group(0) { string(1, ""); u32(4, 257_000) } }))
        assertEquals("Dreams", status.nowPlaying.title)
        assertEquals("Dreams", status.acceptUpdate(update { group(0) { string(1, ""); u8(26, 3) } })?.title)
    }

    @Test
    fun aNewTrackStillReplacesOrClearsTheTitle() {
        val status = CarPlayPlaybackStatus()
        status.acceptUpdate(update {
            group(0) {
                string(1, "Dreams")
                u32(4, 257_000)
                string(6, "Rumours")
                string(12, "Fleetwood Mac")
            }
        })

        assertEquals("Go Your Own Way", status.acceptUpdate(update { group(0) { string(1, "Go Your Own Way") } })?.title)
        // A new duration is another track: its empty title clears the old one.
        assertNull(status.acceptUpdate(update { group(0) { string(1, ""); u32(4, 223_000) } })?.title)

        status.acceptUpdate(update { group(0) { string(1, "Songbird") } })
        // The iPhone empties every field when nothing is queued.
        val emptied = status.acceptUpdate(update {
            group(0) {
                string(1, "")
                string(6, "")
                string(12, "")
            }
        })
        assertNull(emptied?.title)
    }

    @Test
    fun titleIsKeptOnlyWhenTheTrackIsKnownToBeTheSame() {
        val song = CarPlayNowPlaying(title = "Dreams", artist = "Fleetwood Mac", album = "Rumours", durationMillis = 257_000)
        assertEquals(true, CarPlayPlaybackStatus.keepsTitle(song, song.copy(title = null)))
        assertEquals(false, CarPlayPlaybackStatus.keepsTitle(song, song.copy(title = null, durationMillis = 1)))
        assertEquals(false, CarPlayPlaybackStatus.keepsTitle(song, song.copy(title = null, artist = null)))
        assertEquals(false, CarPlayPlaybackStatus.keepsTitle(song, song.copy(title = null, album = "Tusk")))
        // Without a known duration there is nothing to tell the track by.
        assertEquals(false, CarPlayPlaybackStatus.keepsTitle(song.copy(durationMillis = null),
            song.copy(title = null, durationMillis = null)))
        assertEquals(false, CarPlayPlaybackStatus.keepsTitle(song, song.copy(title = "Next")))
        // Without artist and album an iPhone "nothing playing" clear looks the same: the title clears.
        val bare = CarPlayNowPlaying(title = "Voice memo", durationMillis = 60_000)
        assertEquals(false, CarPlayPlaybackStatus.keepsTitle(bare, bare.copy(title = null)))
    }
}
