package com.itsaky.androidide.appcoder.handoff

import com.itsaky.androidide.dialogs.ai.AppCoderSettingsStore
import com.itsaky.androidide.dialogs.ai.InMemorySharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalChatHandoffTest {

    @Test
    fun modificationDraftHandoff_persistsSlotAndBaseVersionAcrossMultipleResumes() {
        val store = AppCoderSettingsStore(InMemorySharedPreferences())
        store.setDraftBaseVersion("PhotoTetris", "_v1")
        store.markExternalChatHandoff(
            appName = "PhotoTetris",
            versionKey = AppCoderSettingsStore.VERSION_DRAFT,
            draftBaseVersionKey = "_v1"
        )

        // Multiple non-destructive reads (e.g., switching back & forth between Gemini and AppCoder) keep the handoff intact
        val firstRead = store.getPendingExternalChatHandoff()
        val secondRead = store.getPendingExternalChatHandoff()

        assertNotNull(firstRead)
        assertEquals(firstRead, secondRead)
        assertEquals("PhotoTetris", firstRead!!.appName)
        assertEquals(AppCoderSettingsStore.VERSION_DRAFT, firstRead.versionKey)
        assertEquals("_v1", firstRead.draftBaseVersionKey)
        assertTrue(firstRead.isModificationDraft)
        assertTrue(store.hasDraftContent("PhotoTetris"))

        val (isDraft, baseKey) = ExternalChatHandoffPolicy.resolveModificationDraft(firstRead, null)
        assertTrue(isDraft)
        assertEquals("_v1", baseKey)

        // Explicit clear (Apply Code or Back button) removes the handoff cleanly
        store.clearExternalChatHandoff("PhotoTetris", AppCoderSettingsStore.VERSION_DRAFT)
        assertNull(store.getPendingExternalChatHandoff())
        assertFalse(store.hasPendingExternalChatReturn())
    }

    @Test
    fun expiredHandoff_clearsAutomaticallyAndReturnsNull() {
        val store = AppCoderSettingsStore(InMemorySharedPreferences())
        store.markExternalChatHandoff("PhotoTetris", AppCoderSettingsStore.VERSION_DRAFT, "_v2")

        val initial = store.getPendingExternalChatHandoff()
        assertNotNull(initial)

        val afterTimeout = store.getPendingExternalChatHandoff(
            maxAgeMs = ExternalChatHandoffConfig.DEFAULT_MAX_AGE_MS,
            nowMs = initial!!.timestampMs + ExternalChatHandoffConfig.DEFAULT_MAX_AGE_MS + 1_000L
        )
        assertNull(afterTimeout)
        assertFalse(store.hasPendingExternalChatReturn())
    }

    @Test
    fun errorFixHandoff_resolvesToTempFailedWithoutModificationDraftMode() {
        val store = AppCoderSettingsStore(InMemorySharedPreferences())
        store.prepareForErrorFixPaste("PhotoTetris", AppCoderSettingsStore.VERSION_TEMP_FAILED)

        val handoff = store.getPendingExternalChatHandoff()
        assertNotNull(handoff)
        assertEquals(AppCoderSettingsStore.VERSION_TEMP_FAILED, handoff!!.versionKey)
        assertFalse(handoff.isModificationDraft)

        val (isDraft, baseKey) = ExternalChatHandoffPolicy.resolveModificationDraft(handoff, "_v1")
        assertFalse(isDraft)
        assertNull(baseKey)
    }
}