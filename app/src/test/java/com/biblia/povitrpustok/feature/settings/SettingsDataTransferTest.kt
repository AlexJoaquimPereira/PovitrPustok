package com.biblia.povitrpustok.feature.settings

import androidx.test.platform.app.InstrumentationRegistry
import com.biblia.povitrpustok.data.app.AnnotationRepositoryImpl
import com.biblia.povitrpustok.data.app.AppDatabase
import com.biblia.povitrpustok.data.app.UserDataExporter
import com.biblia.povitrpustok.data.app.UserDataImportException
import com.biblia.povitrpustok.domain.model.UserDataImportResult
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.testutil.FakeReadingPreferencesRepository
import com.biblia.povitrpustok.testutil.FakeUserDataTransfer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * S1-13: the Settings DATA section's state machine and the real file round
 * trip, exercised through the ViewModel.
 *
 * The screen's only job is to open the user-picked file and hand the stream
 * over; these tests own everything after that: one transfer at a time, the
 * confirmation before a merge, the summary, the failure copy, and a full
 * export → wipe → import of the real Room database through real file
 * streams.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SettingsDataTransferTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        transfer: FakeUserDataTransfer = FakeUserDataTransfer()
    ): SettingsViewModel = SettingsViewModel(FakeReadingPreferencesRepository(), transfer)

    private fun emptyResult() = UserDataImportResult(
        rowsInserted = 0,
        rowsUpdated = 0,
        skippedDuplicates = 0,
        anchorCollisions = 0,
        joinsOffered = 0,
        joinsApplied = 0,
        joinsUpdated = 0
    )

    @Test
    fun export_writes_the_backup_and_announces_it() = runTest(dispatcher.scheduler) {
        val transfer = FakeUserDataTransfer()
        val viewModel = viewModel(transfer)
        val file = ByteArrayOutputStream()

        viewModel.exportTo(file)
        advanceUntilIdle()

        assertArrayEquals(transfer.exported, file.toByteArray())
        assertEquals(DataTransferEvent.EXPORT_SAVED, viewModel.events.first())
        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
    }

    @Test
    fun export_failure_is_announced_and_the_section_returns_to_idle() = runTest(dispatcher.scheduler) {
        val transfer = FakeUserDataTransfer().apply { exportFailure = IOException("disk full") }
        val viewModel = viewModel(transfer)

        viewModel.exportTo(ByteArrayOutputStream())
        advanceUntilIdle()

        assertEquals(DataTransferEvent.EXPORT_FAILED, viewModel.events.first())
        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
    }

    @Test
    fun opening_the_export_file_can_fail_without_stuck_state() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()

        viewModel.onExportOpenFailed()
        advanceUntilIdle()

        assertEquals(DataTransferEvent.EXPORT_FAILED, viewModel.events.first())
        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
    }

    @Test
    fun import_is_ignored_before_a_file_is_chosen() = runTest(dispatcher.scheduler) {
        val transfer = FakeUserDataTransfer()
        val viewModel = viewModel(transfer)

        // The screen can only reach importFrom through the confirmation, but
        // the state machine must not read a file in any other state.
        viewModel.importFrom(ByteArrayInputStream("{}".toByteArray()))
        advanceUntilIdle()

        assertNull(transfer.imported)
        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
    }

    @Test
    fun a_rejected_transfer_closes_the_stream_it_was_given() = runTest(dispatcher.scheduler) {
        val transfer = FakeUserDataTransfer()
        val viewModel = viewModel(transfer)

        // Export while the import confirmation is up: rejected and closed.
        viewModel.requestImport()
        var exportClosed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() {
                exportClosed = true
                super.close()
            }
        }
        viewModel.exportTo(output)
        assertTrue("a rejected export must close its stream", exportClosed)
        assertNull(transfer.exported)
        assertEquals(DataTransferUiState.AwaitingImportConfirmation, viewModel.dataTransferState.value)

        // Import without a confirmation: rejected and closed.
        viewModel.cancelImport()
        var importClosed = false
        val input = object : ByteArrayInputStream("{}".toByteArray()) {
            override fun close() {
                importClosed = true
                super.close()
            }
        }
        viewModel.importFrom(input)
        assertTrue("a rejected import must close its stream", importClosed)
        assertNull(transfer.imported)
        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
    }

    @Test
    fun cancelling_the_confirmation_reads_nothing() = runTest(dispatcher.scheduler) {
        val transfer = FakeUserDataTransfer()
        val viewModel = viewModel(transfer)

        viewModel.requestImport()
        assertEquals(DataTransferUiState.AwaitingImportConfirmation, viewModel.dataTransferState.value)

        viewModel.cancelImport()
        advanceUntilIdle()

        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
        assertNull(transfer.imported)
    }

    @Test
    fun confirming_the_merge_shows_the_result() = runTest(dispatcher.scheduler) {
        val result = emptyResult().copy(rowsInserted = 3, rowsUpdated = 1, skippedDuplicates = 2)
        val transfer = FakeUserDataTransfer().apply { importResult = result }
        val viewModel = viewModel(transfer)

        viewModel.requestImport()
        viewModel.importFrom(ByteArrayInputStream("""{"backup":1}""".toByteArray()))
        advanceUntilIdle()

        assertEquals("""{"backup":1}""", transfer.imported?.toString(Charsets.UTF_8))
        assertEquals(DataTransferUiState.Imported(result), viewModel.dataTransferState.value)

        viewModel.dismissImportResult()
        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
    }

    @Test
    fun invalid_backup_reports_the_parser_reason_and_keeps_the_data() = runTest(dispatcher.scheduler) {
        val detail = "formatVersion 2 is newer than this app understands (max 1)"
        val transfer = FakeUserDataTransfer().apply {
            importFailure = UserDataImportException(detail)
        }
        val viewModel = viewModel(transfer)

        viewModel.requestImport()
        viewModel.importFrom(ByteArrayInputStream("{}".toByteArray()))
        advanceUntilIdle()

        assertEquals(DataTransferUiState.ImportFailed(detail), viewModel.dataTransferState.value)

        viewModel.dismissImportFailure()
        assertEquals(DataTransferUiState.Idle, viewModel.dataTransferState.value)
    }

    @Test
    fun a_stream_that_cannot_be_opened_is_a_generic_import_failure() = runTest(dispatcher.scheduler) {
        val viewModel = viewModel()

        viewModel.requestImport()
        viewModel.onImportOpenFailed()
        advanceUntilIdle()

        assertEquals(DataTransferUiState.ImportFailed(detail = null), viewModel.dataTransferState.value)
    }

    /**
     * The exporter hops to `Dispatchers.IO` and Room uses its own executors,
     * so the virtual-time scheduler cannot drive this test; it waits on the
     * real state instead. Unconfined Main lets each resumed step update the
     * flow immediately, whichever thread finishes it.
     */
    @Test
    fun export_wipe_and_import_restores_notes_through_real_file_streams() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(AppDatabase.DATABASE_NAME)
        val database = AppDatabase.create(context)
        val file = File(context.cacheDir, "s1-13-round-trip.json")
        try {
            val annotations = AnnotationRepositoryImpl(database)
            val anchor = VerseAnchor(bookId = "jakob", chapterPosition = 1, verseStart = 1)
            val saved = annotations.saveNote(anchor, chapterNumber = 1, body = "Beloved from the start")

            val viewModel = SettingsViewModel(FakeReadingPreferencesRepository(), UserDataExporter(database))
            viewModel.exportTo(FileOutputStream(file))
            awaitState(viewModel) { it == DataTransferUiState.Idle }

            assertTrue("the export must contain the document", file.length() > 0)
            assertEquals(DataTransferEvent.EXPORT_SAVED, viewModel.events.first())

            // Wipe everything the user owns, exactly like clearing app data.
            // clearAllTables is blocking and refuses the main thread.
            withContext(Dispatchers.IO) { database.clearAllTables() }
            assertTrue(database.noteDao().observeActive().first().isEmpty())

            viewModel.requestImport()
            viewModel.importFrom(FileInputStream(file))
            val state = awaitState(viewModel) { it is DataTransferUiState.Imported }
            state as DataTransferUiState.Imported
            assertEquals(1, state.result.rowsInserted)
            assertEquals(0, state.result.anchorCollisions)

            val restored = database.noteDao().observeActive().first()
            assertEquals(1, restored.size)
            assertEquals(saved.id, restored.single().id)
            assertEquals("Beloved from the start", restored.single().body)
            assertEquals(anchor.bookId, restored.single().bookId)
            assertEquals(anchor.chapterPosition, restored.single().chapterPosition)
        } finally {
            database.close()
            context.deleteDatabase(AppDatabase.DATABASE_NAME)
            file.delete()
        }
    }

    private suspend fun awaitState(
        viewModel: SettingsViewModel,
        predicate: (DataTransferUiState) -> Boolean
    ): DataTransferUiState = withTimeout(10_000) {
        var state = viewModel.dataTransferState.value
        while (!predicate(state)) {
            delay(10)
            state = viewModel.dataTransferState.value
        }
        state
    }
}
