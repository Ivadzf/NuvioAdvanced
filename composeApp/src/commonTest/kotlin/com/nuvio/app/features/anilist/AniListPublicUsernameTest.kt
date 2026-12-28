package com.nuvio.app.features.anilist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AniListPublicUsernameTest {
    private class FakePersistence : AniListAuthPersistence {
        val values = mutableMapOf<Int, String>()
        override fun read(profileId: Int): String? = values[profileId]
        override fun write(profileId: Int, value: String?) {
            if (value == null) values.remove(profileId) else values[profileId] = value
        }
        override fun clear() = values.clear()
    }

    @Test
    fun publicUsernameReadsWithoutAuthenticating() {
        val store = AniListAuthStore(FakePersistence(), initialProfileId = 1, now = { 1_000L })
        val viewer = AniListViewer(id = 42L, name = "davi")
        assertTrue(store.setPublicUsername(viewer, store.scope()))
        val state = store.state.value
        assertFalse(state.isAuthenticated)
        assertTrue(state.isPublicReadOnly)
        assertTrue(state.canRead)
        assertEquals("davi", state.publicUsername)
        assertEquals(42L, state.reader?.id)
        assertNull(store.accessToken())
    }

    @Test
    fun publicUsernameIsPerProfileAndClearable() {
        val persistence = FakePersistence()
        val store = AniListAuthStore(persistence, initialProfileId = 1, now = { 1_000L })
        assertTrue(store.setPublicUsername(AniListViewer(id = 42L, name = "davi"), store.scope()))
        store.selectProfile(2)
        assertFalse(store.state.value.canRead)
        assertNull(store.state.value.publicUsername)
        store.selectProfile(1)
        assertEquals("davi", store.state.value.publicUsername)
        assertTrue(store.clearPublicUsername())
        assertFalse(store.state.value.canRead)
    }

    @Test
    fun signInSupersedesPublicUsername() {
        val store = AniListAuthStore(FakePersistence(), initialProfileId = 1, now = { 1_000L })
        assertTrue(store.setPublicUsername(AniListViewer(id = 42L, name = "davi"), store.scope()))
        assertTrue(store.authorize("token", expiresAtEpochMs = null, scope = store.scope()))
        val state = store.state.value
        assertTrue(state.isAuthenticated)
        assertFalse(state.isPublicReadOnly)
        assertNull(state.publicUsername)
    }
}
