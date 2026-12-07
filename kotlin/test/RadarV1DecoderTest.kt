// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 JJ del Rio
package es.jjrh.bikeradar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarV1DecoderTest {

    private var clock = 0L
    private val decoder = RadarV1Decoder(nowMs = { clock })

    private fun packThreat(seq: Int, triplets: List<IntArray>): ByteArray {
        val out = ByteArray(1 + 3 * triplets.size)
        out[0] = seq.toByte()
        for ((i, t) in triplets.withIndex()) {
            require(t.size == 3) { "triplet must be 3 ints: vid,dist,flag" }
            out[1 + 3 * i] = t[0].toByte()
            out[1 + 3 * i + 1] = t[1].toByte()
            out[1 + 3 * i + 2] = t[2].toByte()
        }
        return out
    }

    private fun triplet(vid: Int, dist: Int, flag: Int) = intArrayOf(vid, dist, flag)

    @Test fun heartbeat_does_not_emit_state_on_empty_decoder() {
        clock = 1000
        assertNull(decoder.feed(byteArrayOf(0x02)))
    }

    @Test fun single_valid_vehicle_populates_state() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0x80, 25, 0))))
        assertNotNull(state)
        assertEquals(1, state!!.vehicles.size)
        val v = state.vehicles[0]
        assertEquals(0, v.id)
        assertEquals(25, v.distanceM)
        assertEquals(DataSource.V1, state.source)
    }

    @Test fun multi_vehicle_packet_populates_all_tracks() {
        clock = 1000
        val state = decoder.feed(packThreat(0x42, listOf(
            triplet(0x81, 50, 0),
            triplet(0x82, 45, 1),
            triplet(0x83, 40, 0),
        )))
        assertNotNull(state)
        assertEquals(3, state!!.vehicles.size)
        // Sorted by distance (closest first).
        assertEquals(listOf(3, 2, 1), state.vehicles.map { it.id })
        assertEquals(listOf(40, 45, 50), state.vehicles.map { it.distanceM })
    }

    @Test fun threat_shaped_packet_with_wrong_seq_nibble_is_ignored() {
        clock = 1000
        assertNull(decoder.feed(byteArrayOf(0x13, 0x80.toByte(), 0x10, 0x00)))
        assertNull(decoder.feed(byteArrayOf(0x10, 0x80.toByte(), 0x10, 0x00)))
    }

    @Test fun vid_without_bit7_is_filtered() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x7F, 10, 0),
            triplet(0x81, 20, 0),
        )))
        assertNotNull(state)
        assertEquals(1, state!!.vehicles.size)
        assertEquals(1, state.vehicles[0].id)
    }

    @Test fun vid_0xFD_first_at_zero_with_flag_zero_is_filtered() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0xFD, 0, 0),
            triplet(0x80, 30, 0),
        )))
        assertNotNull(state)
        assertEquals(1, state!!.vehicles.size)
        assertEquals(0, state.vehicles[0].id)
    }

    @Test fun vid_0xFD_not_first_is_track_125() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x80, 30, 0),
            triplet(0xFD, 0, 0),
        )))
        assertNotNull(state)
        assertEquals(listOf(125, 0), state!!.vehicles.map { it.id })
        assertEquals(listOf(0, 30), state.vehicles.map { it.distanceM })
    }

    @Test fun vid_0xFD_behind_a_skipped_record_is_track_125() {
        clock = 1000
        // "First" is the record's position in the packet, not the first kept.
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x00, 0, 0),
            triplet(0xFD, 0, 0),
        )))
        assertNotNull(state)
        assertEquals(125, state!!.vehicles.single().id)
        assertEquals(0, state.vehicles.single().distanceM)
    }

    @Test fun vid_0xFD_first_with_a_distance_is_track_125() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0xFD, 12, 0))))
        assertNotNull(state)
        assertEquals(125, state!!.vehicles.single().id)
        assertEquals(12, state.vehicles.single().distanceM)
    }

    @Test fun vid_0xFD_first_at_zero_with_flag_one_is_track_125() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0xFD, 0, 1))))
        assertNotNull(state)
        assertEquals(125, state!!.vehicles.single().id)
        assertEquals(0, state.vehicles.single().distanceM)
    }

    @Test fun vid_0xBD_first_at_zero_with_flag_zero_is_kept() {
        clock = 1000
        // The first-record skip matches the raw byte 0xFD, not its bit-6 sibling.
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0xBD, 0, 0))))
        assertNotNull(state)
        assertEquals(61, state!!.vehicles.single().id)
        assertEquals(0, state.vehicles.single().distanceM)
    }

    @Test fun other_vid_first_at_zero_with_flag_zero_is_kept() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0xFC, 0, 0))))
        assertNotNull(state)
        assertEquals(124, state!!.vehicles.single().id)
        assertEquals(0, state.vehicles.single().distanceM)
    }

    @Test fun vid_zero_is_filtered() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x00, 0, 0),
            triplet(0x81, 30, 0),
        )))
        assertNotNull(state)
        assertEquals(1, state!!.vehicles.size)
        assertEquals(1, state.vehicles[0].id)
    }

    @Test fun dist_0xFF_triplet_is_filtered() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x81, 0xFF, 0),
            triplet(0x80, 30, 0),
        )))
        assertNotNull(state)
        assertEquals(1, state!!.vehicles.size)
        assertEquals(30, state.vehicles[0].distanceM)
    }

    @Test fun vid_0xFF_is_track_127() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0xFF, 30, 0))))
        assertNotNull(state)
        assertEquals(127, state!!.vehicles.single().id)
        assertEquals(30, state.vehicles.single().distanceM)
    }

    @Test fun track_id_is_vid_and_0x7F() {
        clock = 1000
        // vid 0xE5 = bits 7 and 6 set -> track id 0x65 (101), bit 6 kept in the id
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0xE5, 10, 0))))
        assertNotNull(state)
        assertEquals(0x65, state!!.vehicles.single().id)
    }

    @Test fun a_bit6_change_across_packets_starts_a_new_id() {
        // Following a target across a bit-6 change is left to the client.
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(triplet(0x85, 20, 0))))
        clock = 1100
        val state = decoder.feed(packThreat(0x22, listOf(triplet(0xC5, 19, 0))))
        assertNotNull(state)
        assertEquals(listOf(0x45, 5), state!!.vehicles.map { it.id })
    }

    @Test fun sibling_records_within_2m_in_a_packet_keep_the_nearer_when_nearer_is_second() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x85, 20, 0),
            triplet(0xC5, 19, 0),
        )))
        assertNotNull(state)
        assertEquals(0x45, state!!.vehicles.single().id)
        assertEquals(19, state.vehicles.single().distanceM)
    }

    @Test fun sibling_records_within_2m_in_a_packet_keep_the_nearer_when_nearer_is_first() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0xC5, 19, 0),
            triplet(0x85, 20, 0),
        )))
        assertNotNull(state)
        assertEquals(0x45, state!!.vehicles.single().id)
        assertEquals(19, state.vehicles.single().distanceM)
    }

    @Test fun sibling_records_with_a_record_between_keep_the_nearer() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x85, 20, 0),
            triplet(0x81, 30, 0),
            triplet(0xC5, 19, 1),
        )))
        assertNotNull(state)
        assertEquals(listOf(0x45, 1), state!!.vehicles.map { it.id })
        assertEquals(listOf(19, 30), state.vehicles.map { it.distanceM })
    }

    @Test fun sibling_records_exactly_2m_apart_are_one_target() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x85, 22, 0),
            triplet(0xC5, 20, 0),
        )))
        assertNotNull(state)
        assertEquals(0x45, state!!.vehicles.single().id)
        assertEquals(20, state.vehicles.single().distanceM)
    }

    @Test fun sibling_records_at_equal_distance_keep_the_first() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x85, 15, 0),
            triplet(0xC5, 15, 0),
        )))
        assertNotNull(state)
        assertEquals(5, state!!.vehicles.single().id)
        assertEquals(15, state.vehicles.single().distanceM)
    }

    @Test fun sibling_records_3m_apart_are_two_targets() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x85, 23, 0),
            triplet(0xC5, 20, 0),
        )))
        assertNotNull(state)
        assertEquals(listOf(0x45, 5), state!!.vehicles.map { it.id })
        assertEquals(listOf(20, 23), state.vehicles.map { it.distanceM })
    }

    @Test fun non_sibling_records_within_2m_are_both_kept() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0x85, 20, 0),
            triplet(0x86, 21, 0),
        )))
        assertNotNull(state)
        assertEquals(listOf(5, 6), state!!.vehicles.map { it.id })
    }

    @Test fun a_dropped_sibling_does_not_refresh_its_own_track() {
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(triplet(0x85, 30, 0))))
        clock = 2500
        decoder.feed(packThreat(0x22, listOf(
            triplet(0x85, 20, 0),
            triplet(0xC5, 19, 0),
        )))
        // Track 5 was last kept at 1000, so it is stale past 3000.
        clock = 3001
        val state = decoder.feed(byteArrayOf(0x02))
        assertNotNull(state)
        assertEquals(listOf(0x45), state!!.vehicles.map { it.id })
    }

    @Test fun a_later_packet_at_a_greater_distance_updates_the_track() {
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(triplet(0x85, 20, 0))))
        clock = 1100
        val state = decoder.feed(packThreat(0x22, listOf(triplet(0x85, 25, 0))))
        assertNotNull(state)
        assertEquals(5, state!!.vehicles.single().id)
        assertEquals(25, state.vehicles.single().distanceM)
    }

    @Test fun v1_has_no_speed() {
        clock = 1000
        // The V1 flag byte is not a velocity; V1 tracks report unknown speed.
        val state = decoder.feed(packThreat(0x12, listOf(triplet(0x80, 10, 0x01))))
        assertNotNull(state)
        assertNull(state!!.vehicles[0].speedMs)
    }

    @Test fun re_feeding_same_vid_updates_lastSeen() {
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(triplet(0x80, 25, 0))))
        clock = 2500  // 1500 ms later, within 2000 ms stale window on re-feed
        val state = decoder.feed(packThreat(0x22, listOf(triplet(0x80, 20, 0))))
        assertNotNull(state)
        assertEquals(1, state!!.vehicles.size)
        assertEquals(20, state.vehicles[0].distanceM)
    }

    @Test fun stale_track_pruned_after_STALE_MS() {
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(triplet(0x80, 25, 0))))
        // Heartbeat past the stale window should drop the track.
        clock = 1000 + RadarV1Decoder.STALE_MS + 1
        val state = decoder.feed(byteArrayOf(0x02))
        assertNotNull(state)
        assertTrue(state!!.vehicles.isEmpty())
    }

    @Test fun sector_amplitude_packet_does_not_affect_tracks() {
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(triplet(0x80, 25, 0))))
        // 6-byte sector amp packet: byte[0] = 0x06
        val sectorAmp = byteArrayOf(0x06, 0x30, 0x00, 0x00, 0x00, 0xAA.toByte())
        // Well inside STALE_MS — returning null here means "no change", which is correct.
        clock = 1500
        val state = decoder.feed(sectorAmp)
        assertNull(state)
    }

    @Test fun reset_clears_all_tracks() {
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(
            triplet(0x80, 25, 0),
            triplet(0x81, 30, 0),
        )))
        decoder.reset()
        clock = 1500
        val state = decoder.feed(byteArrayOf(0x02))
        // No tracks to prune, no change, returns null.
        assertNull(state)
    }

    @Test fun heartbeat_low_nibble_is_always_0x2() {
        // Sanity: every observed heartbeat byte has low nibble 0x2.
        for (counter in 0..15) {
            val byte = ((counter shl 4) or 0x02).toByte()
            assertEquals(0x02, byte.toInt() and 0x0F)
        }
    }

    @Test fun empty_threat_after_filtering_emits_empty_state() {
        clock = 1000
        val state = decoder.feed(packThreat(0x12, listOf(
            triplet(0xFD, 0, 0),
            triplet(0x00, 0, 0),
            triplet(0x81, 0xFF, 0),
        )))
        // All three filtered. No changes to track map -> returns null on an
        // empty decoder.
        assertNull(state)
    }

    @Test fun max_six_vehicles_in_19_byte_packet() {
        clock = 1000
        val triplets = (0..5).map { triplet(0x80 + it, 10 + it, 0) }
        val payload = packThreat(0x12, triplets)
        assertEquals(19, payload.size)
        val state = decoder.feed(payload)
        assertNotNull(state)
        assertEquals(6, state!!.vehicles.size)
    }

    @Test fun null_returned_when_track_set_unchanged() {
        clock = 1000
        decoder.feed(packThreat(0x12, listOf(triplet(0x80, 25, 0))))
        // Feeding the same vid again at the same distance: the track object
        // changes (lastSeen updates) so the method still returns a state.
        clock = 1100
        val state = decoder.feed(packThreat(0x22, listOf(triplet(0x80, 25, 0))))
        assertNotNull(state)
        assertEquals(1, state!!.vehicles.size)
    }
}
