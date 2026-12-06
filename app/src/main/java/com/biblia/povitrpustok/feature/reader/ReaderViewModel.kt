package com.biblia.povitrpustok.feature.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.biblia.povitrpustok.core.result.BibleBookNotFoundException
import com.biblia.povitrpustok.core.result.BibleChapterNotFoundException
import com.biblia.povitrpustok.core.result.BibleDataException
import com.biblia.povitrpustok.domain.model.BibleCatalog
import com.biblia.povitrpustok.domain.model.BibleEditions
import com.biblia.povitrpustok.domain.model.BibleBook
import com.biblia.povitrpustok.domain.model.Bookmark
import com.biblia.povitrpustok.domain.model.Chapter
import com.biblia.povitrpustok.domain.model.CrossReference
import com.biblia.povitrpustok.domain.model.Heading
import com.biblia.povitrpustok.domain.model.Highlight
import com.biblia.povitrpustok.domain.model.ReaderPassageSpec
import com.biblia.povitrpustok.domain.model.Verse
import com.biblia.povitrpustok.domain.model.VerseAnchor
import com.biblia.povitrpustok.domain.repository.BibleRepository
import com.biblia.povitrpustok.domain.repository.BookNameRepository
import com.biblia.povitrpustok.domain.repository.BookmarkRepository
import com.biblia.povitrpustok.domain.repository.CrossReferenceRepository
import com.biblia.povitrpustok.domain.repository.AnnotationRepository
import com.biblia.povitrpustok.domain.repository.ReadingPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Reader state holder (implementation plan §17).
 *
 * Loads only the requested chapter (plus the lightweight chapter list of
 * the selected book for the selector/boundaries). All navigation uses
 * [Chapter.position]; chapter numbers are never used for sequential
 * navigation because the corpus contains duplicate source chapter numbers
 * (Job is the mandatory regression case).
 *
 * Exposes immutable [ReaderUiState] via [StateFlow]; never exposes mutable
 * state.
 *
 * Also owns the English speech playback for this screen (F2-11): the
 * [ReaderSpeechController] lives exactly as long as this ViewModel, takes
 * audio focus only while speaking, and is shut down in [onCleared] so no
 * engine or focus request outlives the Reader.
 */
@HiltViewModel
class ReaderViewModel @Inject constructor(
    private val repository: BibleRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val bookNames: BookNameRepository,
    /** Resolves the edition when the caller does not name one explicitly. */
    private val readingPreferences: ReadingPreferencesRepository,
    /**
     * Cross-references for the related-verses panel (S1-09). Tests that do
     * not exercise the panel keep the default, which resolves to nothing;
     * production binds the real implementation in the DI module.
     */
    private val crossReferences: CrossReferenceRepository = CrossReferenceRepository.NONE,
    /**
     * User annotations for the reader's notes and highlights (S1-12). Tests
     * that do not exercise them keep the default, which stores nothing;
     * production binds the real implementation in the DI module.
     */
    private val annotations: AnnotationRepository = AnnotationRepository.NONE,
    /**
     * Playback is injected so the ViewModel owns its lifecycle. Tests that do
     * not exercise speech keep the default, which has no engine.
     */
    private val speech: ReaderSpeechController = ReaderSpeechController.withoutEngine()
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    /** Playback state for the reader's speech bar (F2-11). */
    val speechState: StateFlow<ReaderSpeechState> get() = speech.state

    init {
        speech.attach(viewModelScope)
        // The speaking verse keeps the target highlight, and loses it when
        // playback ends (stop, finish, or an unavailable notice).
        viewModelScope.launch {
            speech.state.collect { playback -> syncSpeechHighlight(playback) }
        }
        // Settings can change the reading edition while the Reader is on the
        // back stack: reload the same request so returning shows the new
        // edition. An explicit edition (bookmarks, passages) always wins.
        viewModelScope.launch {
            readingPreferences.preferences
                .map { it.readingEditionId }
                .distinctUntilChanged()
                .collect {
                    val request = lastRequest ?: return@collect
                    if (request.requestedEditionId.isBlank() &&
                        effectiveEdition(request.requestedEditionId) != request.editionId
                    ) {
                        reload(request)
                    }
                }
        }
    }

    /** One-shot confirmations (F-09); the screen shows them as snackbars. */
    private val _events = MutableSharedFlow<ReaderEvent>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<ReaderEvent> = _events.asSharedFlow()

    private var bookId: String? = null
    private var loadJob: Job? = null
    private var bookmarkObservation: Job? = null
    private var highlightObservation: Job? = null
    private var noteObservation: Job? = null
    private var noteDraftJob: Job? = null
    private var relatedJob: Job? = null
    private var parallelJob: Job? = null
    private var lastRequest: LoadRequest? = null

    /** READER-01: retry must replay the exact target/passage request. */
    private data class LoadRequest(
        val bookId: String,
        val chapterPosition: Int,
        val targetVerseId: Long?,
        val targetVerseNumber: Int?,
        val passageStart: Int?,
        val passageEnd: Int?,
        val passages: List<ReaderPassageSpec>,
        /** Caller-supplied edition; blank means "follow the preference". */
        val requestedEditionId: String,
        /** Edition that was actually loaded. */
        val editionId: String
    )

    /** Serializes bookmark toggles so rapid taps cannot act on a stale snapshot (READER-05). */
    private val bookmarkToggleMutex = Mutex()

    /**
     * Loads [chapterPosition] of [bookId]; replaces the current state.
     *
     * [passages] carries non-continuous / cross-chapter segments. When it is
     * non-empty, every distinct chapter is loaded once and each requested
     * range is kept separate, so gap verses are never rendered.
     */
    fun load(
        bookId: String,
        chapterPosition: Int,
        targetVerseId: Long? = null,
        passageStart: Int? = null,
        passageEnd: Int? = null,
        passages: List<ReaderPassageSpec> = emptyList(),
        targetVerseNumber: Int? = null,
        editionId: String = ""
    ) {
        this.bookId = bookId
        val resolvedEditionId = effectiveEdition(editionId)
        val request = LoadRequest(
            bookId,
            chapterPosition,
            targetVerseId,
            targetVerseNumber,
            passageStart,
            passageEnd,
            passages,
            requestedEditionId = editionId,
            editionId = resolvedEditionId
        )
        // S1-09 returning-entry guard: when the reader pops back from a
        // jumped cross-reference target, Navigation recreates the composable
        // and re-runs the load effect with the entry's own route arguments.
        // If this retained ViewModel already loaded exactly that request,
        // keep the state — selection, highlight and scroll — instead of
        // flashing a loading spinner and rebuilding (which would drop the
        // selection). A new back-stack entry has a fresh ViewModel with no
        // lastRequest and always loads.
        if (lastRequest == request) {
            val current = _uiState.value
            if (!current.isLoading && current.loadError == null && current.book != null) {
                return
            }
        }
        lastRequest = request
        // A new chapter or edition ends playback: the verse being read is no
        // longer on screen, and a stale utterance must not outlive it (F2-11).
        speech.stop()
        loadJob?.cancel()
        // F-06/audit: the previous chapter's bookmark ids must not stay live
        // while the next chapter loads (row ids can collide).
        bookmarkObservation?.cancel()
        // S1-12: same for the previous chapter's highlight colours and note
        // ids (row ids can collide).
        highlightObservation?.cancel()
        noteObservation?.cancel()
        // S1-09: an in-flight related-verses query belongs to the previous
        // verse; cancel it so its result never lands on the new chapter.
        relatedJob?.cancel()
        // S1-10: same for an in-flight parallel-passages query.
        parallelJob?.cancel()
        loadJob = viewModelScope.launch {
            // F-12: never a blank top-bar title, even when a first load
            // fails. Keep the resolved corpus name when the book is the
            // same one already displayed.
            val catalogName = BibleCatalog.displayNameFor(bookId, resolvedEditionId)
            _uiState.update { state ->
                if (state.book?.id == bookId) {
                    state.copy(
                        isLoading = true,
                        loadError = null,
                        relatedVerses = null,
                        parallelVerses = null,
                        parallelHeadingId = null,
                        // A draft belongs to the previous verse (S1-12).
                        noteDraft = null
                    )
                } else {
                    state.copy(
                        isLoading = true,
                        loadError = null,
                        bookDisplayName = catalogName,
                        // Never show the previous book's English name (or its
                        // chapter list) next to the new local name.
                        book = null,
                        chapters = emptyList(),
                        relatedVerses = null,
                        parallelVerses = null,
                        parallelHeadingId = null,
                        noteDraft = null
                    )
                }
            }
            try {
                val book = repository.getBook(bookId, resolvedEditionId)
                val displayName = bookNames.displayName(bookId, resolvedEditionId)
                val chapters = repository.getChapters(bookId, resolvedEditionId)

                if (passages.isNotEmpty()) {
                    val chapterContents = passages
                        .map { it.chapterPosition }
                        .distinct()
                        .associateWith { repository.getChapter(bookId, it, resolvedEditionId) }
                    val firstContent = chapterContents.getValue(passages.first().chapterPosition)
                    val passageChapters = passages
                        .groupBy { it.chapterPosition }
                        .map { (position, specs) ->
                            val content = chapterContents.getValue(position)
                            // Range defaults use the presentable list so a
                            // hidden (empty) edge verse never names its number.
                            val firstVerse = content.verses.presentable().firstOrNull()?.verseStart ?: 1
                            val lastVerse = content.verses.presentable().lastOrNull()?.verseEnd
                                ?: firstVerse
                            val ranges = specs.map { spec ->
                                (spec.verseStart ?: firstVerse)..(spec.verseEnd ?: lastVerse)
                            }
                            ReaderChapterPassage(
                                chapter = content.chapter,
                                headings = content.headings,
                                verses = content.verses.presentable(),
                                passage = ReaderPassage(
                                    verseStart = ranges.first().first,
                                    verseEnd = ranges.last().last,
                                    ranges = ranges
                                )
                            )
                        }
                    val target = chapterContents.values
                        .firstNotNullOfOrNull { content ->
                            content.verses.presentable().targetFor(targetVerseId, targetVerseNumber)
                        }
                    _uiState.value = ReaderUiState(
                        book = book,
                        bookDisplayName = displayName,
                        chapter = firstContent.chapter,
                        chapters = chapters,
                        headings = firstContent.headings,
                        verses = firstContent.verses.presentable(),
                        isLoading = false,
                        targetVerseId = target?.id,
                        targetMissing = (targetVerseId != null || targetVerseNumber != null) &&
                            target == null,
                        passageChapters = passageChapters,
                        editionId = resolvedEditionId
                    )
                    observePassageBookmarks(
                        bookId = bookId,
                        chapterPositions = chapterContents.values
                            .map { it.chapter.position }
                            .distinct()
                    )
                    observeAnnotations(
                        bookId = bookId,
                        chapterPositions = chapterContents.values
                            .map { it.chapter.position }
                            .distinct()
                    )
                    bookmarkRepository.updateReadingState(bookId, firstContent.chapter.position)
                    return@launch
                }

                val content = repository.getChapter(bookId, chapterPosition, resolvedEditionId)
                val target = content.verses.presentable().targetFor(targetVerseId, targetVerseNumber)
                val passage = if (passageStart != null && passageEnd != null && passageEnd >= passageStart) {
                    ReaderPassage(passageStart, passageEnd)
                } else {
                    null
                }
                _uiState.value = ReaderUiState(
                    book = book,
                    bookDisplayName = displayName,
                    chapter = content.chapter,
                    chapters = chapters,
                    headings = content.headings,
                    verses = content.verses.presentable(),
                    isLoading = false,
                    targetVerseId = if (target != null) target.id else null,
                    targetMissing = (targetVerseId != null || targetVerseNumber != null) &&
                        target == null,
                    passage = passage,
                    editionId = resolvedEditionId
                )
                observeChapterBookmarks(bookId, content.chapter.position)
                observeAnnotations(bookId, listOf(content.chapter.position))
                bookmarkRepository.updateReadingState(bookId, chapterPosition)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: BibleBookNotFoundException) {
                setLoadError(ReaderLoadError.BOOK_NOT_FOUND)
            } catch (e: BibleChapterNotFoundException) {
                setLoadError(ReaderLoadError.CHAPTER_NOT_FOUND)
            } catch (e: BibleDataException) {
                setLoadError(ReaderLoadError.UNKNOWN)
            } catch (e: Exception) {
                setLoadError(ReaderLoadError.UNKNOWN)
            }
        }
    }

    /**
     * READER-06: a failed navigation must not leave a target, highlight, or
     * passage from the previous chapter active over the retained content.
     */
    private fun setLoadError(error: ReaderLoadError) {
        highlightObservation?.cancel()
        noteObservation?.cancel()
        _uiState.update {
            it.copy(
                isLoading = false,
                loadError = error,
                targetVerseId = null,
                targetMissing = false,
                selectedVerseId = null,
                highlightedVerseId = null,
                passage = null,
                passageChapters = emptyList(),
                relatedVerses = null,
                parallelVerses = null,
                parallelHeadingId = null,
                // S1-12: no annotations belong to a failed load.
                highlightedVerseColors = emptyMap(),
                notedVerseIds = emptySet(),
                noteDraft = null,
                // A failed load of a different book must not keep the old
                // book's English secondary name next to the new title (F-12).
                book = it.book?.takeIf { book -> book.id == bookId }
            )
        }
    }

    /** READER-01: replay the last request (including target/passage) after an error. */
    fun retry() {
        lastRequest?.let(::reload)
    }

    /** Replays [request], preserving whether its edition was explicit. */
    private fun reload(request: LoadRequest) {
        load(
            bookId = request.bookId,
            chapterPosition = request.chapterPosition,
            targetVerseId = request.targetVerseId,
            targetVerseNumber = request.targetVerseNumber,
            passageStart = request.passageStart,
            passageEnd = request.passageEnd,
            passages = request.passages,
            editionId = request.requestedEditionId
        )
    }

    /**
     * Explicit caller editions are used verbatim (bookmarks/passages may pass
     * one); a blank request follows the persisted reading edition, defaulting
     * to Konkani for a missing or unknown stored value.
     */
    private fun effectiveEdition(requestedEditionId: String): String {
        if (requestedEditionId.isNotBlank()) return requestedEditionId
        return BibleEditions.byId(readingPreferences.preferences.value.readingEditionId)?.id
            ?: BibleEditions.KONKANI_ID
    }

    /**
     * Observes bookmarks across every chapter of a passage (Day 11 carry-over):
     * a verse in the second chapter of a cross-chapter reading must show its
     * bookmark tab too.
     */
    private fun observePassageBookmarks(bookId: String, chapterPositions: List<Int>) {
        bookmarkObservation?.cancel()
        bookmarkObservation = viewModelScope.launch {
            combine(
                chapterPositions.map {
                    bookmarkRepository.observeBookmarksForChapter(bookId, it)
                }
            ) { chapterLists ->
                chapterLists.flatMap { it }
            }.collect { bookmarks ->
                _uiState.update { state ->
                    state.copy(bookmarkedVerseIds = state.verseIdsForAnchors(bookmarks.map { it.anchor }))
                }
            }
        }
    }

    /** Observes the chapter-scoped bookmark set (Phase 9, no N+1). */
    private fun observeChapterBookmarks(bookId: String, chapterPosition: Int) {
        bookmarkObservation?.cancel()
        bookmarkObservation = viewModelScope.launch {
            bookmarkRepository.observeBookmarksForChapter(bookId, chapterPosition)
                .collect { bookmarks ->
                    _uiState.update { state ->
                        state.copy(bookmarkedVerseIds = state.verseIdsForAnchors(bookmarks.map { it.anchor }))
                    }
                }
        }
    }

    /**
     * Observes the chapter-scoped highlight colours and note ids (S1-12),
     * across one position per chapter in passage mode. Two collectors (one
     * per field) keep each update a single copy: neither flow depends on
     * the other, and a slow tag write can never stall colour updates.
     */
    private fun observeAnnotations(bookId: String, chapterPositions: List<Int>) {
        if (chapterPositions.isEmpty()) return
        highlightObservation?.cancel()
        noteObservation?.cancel()
        highlightObservation = viewModelScope.launch {
            combine(
                chapterPositions.map { annotations.observeHighlightsForChapter(bookId, it) }
            ) { chapterLists ->
                chapterLists.flatMap { it }
            }.collect { highlights ->
                _uiState.update { state ->
                    state.copy(highlightedVerseColors = state.highlightColorsFor(highlights))
                }
            }
        }
        noteObservation = viewModelScope.launch {
            combine(
                chapterPositions.map { annotations.observeNotesForChapter(bookId, it) }
            ) { chapterLists ->
                chapterLists.flatMap { it }
            }.collect { notes ->
                _uiState.update { state ->
                    state.copy(notedVerseIds = state.verseIdsForAnchors(notes.map { it.anchor }))
                }
            }
        }
    }

    /** The chapters (position → verses) an annotation lookup must match. */
    private fun ReaderUiState.chaptersForMatching(): List<Pair<Int, List<Verse>>> =
        if (passageChapters.isNotEmpty()) {
            passageChapters.map { part -> part.chapter.position to part.verses }
        } else {
            listOfNotNull(chapter?.let { it.position to verses })
        }

    /**
     * Maps stable annotation anchors to the row ids of the currently
     * rendered verses. The row id is presentation state only; the
     * annotation itself is never keyed by it.
     */
    private fun ReaderUiState.verseIdsForAnchors(
        anchors: List<VerseAnchor>
    ): Set<Long> {
        val chapters = chaptersForMatching()
        return anchors.mapNotNull { anchor ->
            val versesForChapter = chapters.firstOrNull {
                it.first == anchor.chapterPosition
            }?.second.orEmpty()
            versesForChapter.firstOrNull { verse ->
                verse.verseStart == anchor.verseStart &&
                    verse.verseEnd == anchor.verseEnd
            }?.id
        }.toSet()
    }

    /** Maps persisted highlights to verse row id → palette index (S1-12). */
    private fun ReaderUiState.highlightColorsFor(
        highlights: List<Highlight>
    ): Map<Long, Int> {
        val chapters = chaptersForMatching()
        return buildMap {
            highlights.forEach { highlight ->
                val versesForChapter = chapters.firstOrNull {
                    it.first == highlight.anchor.chapterPosition
                }?.second.orEmpty()
                versesForChapter.firstOrNull { verse ->
                    verse.verseStart == highlight.anchor.verseStart &&
                        verse.verseEnd == highlight.anchor.verseEnd
                }?.id?.let { verseId -> put(verseId, highlight.color) }
            }
        }
    }

    /**
     * Selects or deselects a verse by tapping it (corrective phase
     * Issue 6). The top-bar bookmark action then applies to this verse.
     * A new chapter load resets the selection.
     */
    fun onVerseSelected(verseId: Long) {
        _uiState.update { state ->
            state.copy(
                selectedVerseId = if (state.selectedVerseId == verseId) null else verseId
            )
        }
    }

    /**
     * Bookmarks or unbookmarks the currently selected (targeted) verse
     * using only ids already present in the loaded chapter.
     */
    fun toggleBookmark() {
        val verseId = _uiState.value.selectedVerseId ?: return
        toggleBookmarkFor(verseId)
    }

    /**
     * Long-press entry point (F-09): bookmarks or unbookmarks [verseId]
     * directly, without requiring a prior selection, and emits one
     * confirmation event for the snackbar. Undo is a separate, targeted
     * operation ([undoBookmarkChange]) that raises no confirmation.
     */
    fun toggleBookmarkFor(verseId: Long) {
        val state = _uiState.value
        val bookId = state.book?.id ?: return
        // Audit P1-1: in passage mode only the first chapter lives in
        // `verses`; a verse from a later passage chapter must still resolve,
        // together with the chapter it actually belongs to.
        val directVerse = state.verses.firstOrNull { it.id == verseId }
        val passagePart = if (directVerse == null) {
            state.passageChapters.firstOrNull { part -> part.verses.any { it.id == verseId } }
        } else {
            null
        }
        val chapter = if (directVerse != null) state.chapter else passagePart?.chapter
        val verse = directVerse ?: passagePart?.verses?.firstOrNull { it.id == verseId }
        if (chapter == null || verse == null) return
        viewModelScope.launch {
            // READER-05: decide inside the serialized critical section from
            // the persisted state, not the possibly-stale UI snapshot. Rapid
            // taps therefore alternate add/remove instead of duplicating.
            bookmarkToggleMutex.withLock {
                val anchor = VerseAnchor(
                    bookId = bookId,
                    chapterPosition = chapter.position,
                    verseStart = verse.verseStart,
                    verseEnd = verse.verseEnd
                )
                val bookmarked = bookmarkRepository.isBookmarked(anchor)
                if (bookmarked) {
                    bookmarkRepository.removeBookmark(anchor)
                } else {
                    bookmarkRepository.addBookmark(
                        anchor = anchor,
                        chapterNumber = chapter.number
                    )
                }
                _events.tryEmit(
                    ReaderEvent.BookmarkChanged(
                        anchor = anchor,
                        chapterNumber = chapter.number,
                        added = !bookmarked,
                        bookName = state.bookDisplayName
                    )
                )
            }
        }
    }

    /**
     * F-09 Undo: reverses the exact toggle carried by [event], using the ids
     * captured at that moment. It deliberately does not consult the current
     * chapter, so navigating away before the snackbar action cannot turn
     * Undo into a silent no-op.
     */
    fun undoBookmarkChange(event: ReaderEvent.BookmarkChanged) {
        viewModelScope.launch {
            bookmarkToggleMutex.withLock {
                if (event.added) {
                    bookmarkRepository.removeBookmark(event.anchor)
                } else {
                    bookmarkRepository.addBookmark(
                        anchor = event.anchor,
                        chapterNumber = event.chapterNumber
                    )
                }
            }
        }
    }

    /** A verse resolved for annotation writes (S1-12): chapter + verse pair. */
    private data class ResolvedVerse(val chapter: Chapter, val verse: Verse)

    /**
     * Resolves a reader row id to its chapter + verse, following the same
     * passage-mode rule as [toggleBookmarkFor]: only the first passage
     * chapter lives in [ReaderUiState.verses]; later chapters resolve
     * through [ReaderUiState.passageChapters].
     */
    private fun resolveAnnotatedVerse(verseId: Long): ResolvedVerse? {
        val state = _uiState.value
        val direct = state.verses.firstOrNull { it.id == verseId }
        val passagePart = if (direct == null) {
            state.passageChapters.firstOrNull { part -> part.verses.any { it.id == verseId } }
        } else {
            null
        }
        val chapter = if (direct != null) state.chapter else passagePart?.chapter
        val verse = direct ?: passagePart?.verses?.firstOrNull { it.id == verseId }
        return if (chapter == null || verse == null) null else ResolvedVerse(chapter, verse)
    }

    private fun ResolvedVerse.anchorFor(bookId: String): VerseAnchor = VerseAnchor(
        bookId = bookId,
        chapterPosition = chapter.position,
        verseStart = verse.verseStart,
        verseEnd = verse.verseEnd
    )

    /**
     * Loads the note editor's working state for [verseId] (S1-12): the
     * persisted note (or an empty draft) plus every active tag with its
     * attached flag. Tags become attachable only once the note row exists
     * (they join notes, never bare verses).
     */
    fun loadNoteDraft(verseId: Long) {
        val resolved = resolveAnnotatedVerse(verseId) ?: return
        val bookId = _uiState.value.book?.id ?: return
        // A double-tap on different verses must not let the slower load win.
        noteDraftJob?.cancel()
        noteDraftJob = viewModelScope.launch {
            val anchor = resolved.anchorFor(bookId)
            val note = annotations.noteFor(anchor)
            val allTags = annotations.observeTags().first()
            val attached = note?.let { existing ->
                annotations.tagsForNote(existing.id).map { it.id }.toSet()
            } ?: emptySet()
            _uiState.update { state ->
                state.copy(
                    noteDraft = NoteDraftUi(
                        verseId = verseId,
                        anchor = anchor,
                        chapterNumber = resolved.chapter.number,
                        noteId = note?.id,
                        body = note?.body ?: "",
                        tags = allTags.map { tag ->
                            NoteDraftTagUi(id = tag.id, name = tag.name, attached = tag.id in attached)
                        }
                    )
                )
            }
        }
    }

    /** Closes the editor without touching the database. */
    fun dismissNoteDraft() {
        _uiState.update { it.copy(noteDraft = null) }
    }

    /**
     * Creates or updates the draft's note (S1-12) and emits a confirmation.
     * Deliberately does NOT refresh the draft: the screen closes the editor
     * on save, and a late re-load would re-open it. Tags become attachable
     * when the editor is reopened on the persisted row.
     */
    fun saveNoteDraft(body: String) {
        val draft = _uiState.value.noteDraft ?: return
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            annotations.saveNote(draft.anchor, draft.chapterNumber, trimmed)
            _events.tryEmit(
                ReaderEvent.NoteSaved(
                    chapterNumber = draft.chapterNumber,
                    verseNumber = draft.anchor.verseStart,
                    bookName = _uiState.value.bookDisplayName
                )
            )
        }
    }

    /**
     * Tombstones the draft's note (S1-12) and emits a destructive event
     * whose undo re-saves the exact body through [undoNoteDelete].
     */
    fun deleteNoteDraft() {
        val draft = _uiState.value.noteDraft ?: return
        if (draft.noteId == null) {
            dismissNoteDraft()
            return
        }
        viewModelScope.launch {
            annotations.deleteNote(draft.anchor)
            // Clear the draft BEFORE the event: the sheet closes immediately
            // and the snackbar is never covered by its exit animation.
            _uiState.update { it.copy(noteDraft = null) }
            _events.tryEmit(
                ReaderEvent.NoteDeleted(
                    anchor = draft.anchor,
                    chapterNumber = draft.chapterNumber,
                    verseNumber = draft.anchor.verseStart,
                    body = draft.body,
                    bookName = _uiState.value.bookDisplayName
                )
            )
        }
    }

    /** F-09 for notes: re-saves the exact deleted body on the same anchor. */
    fun undoNoteDelete(event: ReaderEvent.NoteDeleted) {
        viewModelScope.launch {
            annotations.saveNote(event.anchor, event.chapterNumber, event.body)
        }
    }

    /**
     * Attaches or detaches [tagId] on the draft's note row (S1-12). A draft
     * without a persisted note row has nothing to join — the UI keeps the
     * chips disabled until the note is saved.
     */
    fun toggleNoteDraftTag(tagId: String) {
        val draft = _uiState.value.noteDraft ?: return
        val noteId = draft.noteId ?: return
        val tag = draft.tags.firstOrNull { it.id == tagId } ?: return
        viewModelScope.launch {
            if (tag.attached) {
                annotations.detachTag(noteId, tagId)
            } else {
                annotations.attachTag(noteId, tagId)
            }
            loadNoteDraft(draft.verseId)
        }
    }

    /**
     * Creates a tag (or resurrects a tombstoned one) and attaches it to the
     * draft's note (S1-12). A duplicate active name is a no-op refresh.
     */
    fun createNoteDraftTag(name: String) {
        val draft = _uiState.value.noteDraft ?: return
        val noteId = draft.noteId ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val tag = annotations.createTag(trimmed)
            if (tag != null) {
                annotations.attachTag(noteId, tag.id)
            }
            loadNoteDraft(draft.verseId)
        }
    }

    /**
     * Sets (or recolours/resurrects) the highlight on [verseId]'s anchor
     * (S1-12). Not destructive — the verse surface itself is the feedback.
     */
    fun setHighlightFor(verseId: Long, color: Int) {
        val resolved = resolveAnnotatedVerse(verseId) ?: return
        val bookId = _uiState.value.book?.id ?: return
        viewModelScope.launch {
            annotations.setHighlight(resolved.anchorFor(bookId), resolved.chapter.number, color)
        }
    }

    /**
     * Removes the highlight on [verseId]'s anchor (S1-12) and emits a
     * destructive event whose undo re-sets the exact previous colour
     * through [undoHighlightRemove].
     */
    fun removeHighlightFor(verseId: Long) {
        val resolved = resolveAnnotatedVerse(verseId) ?: return
        val bookId = _uiState.value.book?.id ?: return
        viewModelScope.launch {
            val anchor = resolved.anchorFor(bookId)
            val previous = annotations.highlightFor(anchor)
            annotations.removeHighlight(anchor)
            if (previous != null) {
                _events.tryEmit(
                    ReaderEvent.HighlightRemoved(
                        anchor = anchor,
                        chapterNumber = resolved.chapter.number,
                        verseNumber = resolved.verse.verseStart,
                        previousColor = previous.color,
                        bookName = _uiState.value.bookDisplayName
                    )
                )
            }
        }
    }

    /** F-09 for highlights: re-sets the exact removed colour on the same anchor. */
    fun undoHighlightRemove(event: ReaderEvent.HighlightRemoved) {
        viewModelScope.launch {
            annotations.setHighlight(event.anchor, event.chapterNumber, event.previousColor)
        }
    }

    /**
     * Consumes the one-shot target: promotes [ReaderUiState.targetVerseId]
     * to [ReaderUiState.highlightedVerseId] and [ReaderUiState.selectedVerseId]
     * (the verse the bookmark action operates on). Called once by the scroll
     * effect so the reader never re-scrolls on recomposition.
     */
    fun onTargetApplied() {
        _uiState.update { state ->
            val target = state.targetVerseId
            if (target == null) {
                state
            } else {
                state.copy(targetVerseId = null, highlightedVerseId = target, selectedVerseId = target)
            }
        }
    }

    /** Ends the temporary highlight (e.g. after the highlight duration). */
    fun clearHighlight() {
        // The verse being read keeps its highlight: the two-second target
        // fade must not dim the verse that is currently spoken (F2-11).
        if (speechState.value.isActive) return
        _uiState.update { it.copy(highlightedVerseId = null) }
    }

    /**
     * Loads the cross-references outgoing from [verse] for the related-verses
     * panel (S1-09), in the edition the reader actually loaded
     * ([ReaderUiState.editionId]). Results carry edition-aware display
     * labels and a cross-testament flag for the panel's emphasis filter.
     *
     * A missing or unreadable xref asset degrades to an empty panel — the
     * reader must not fail because a study aid has no data. Null in the
     * state means "loading or not loaded yet"; empty means no references.
     */
    fun loadRelated(verse: Verse) {
        val state = _uiState.value
        val book = state.book ?: return
        val chapter = state.chapter ?: return
        val editionId = state.editionId.ifBlank { effectiveEdition("") }
        // Cancel first so an already-completed query cannot re-land after
        // the reset (S1-09 review).
        relatedJob?.cancel()
        _uiState.update { it.copy(relatedVerses = null) }
        relatedJob = viewModelScope.launch {
            val anchor = VerseAnchor(
                bookId = book.id,
                chapterPosition = chapter.position,
                verseStart = verse.verseStart,
                verseEnd = verse.verseEnd
            )
            try {
                val refs = crossReferences.refsFrom(anchor, editionId)
                _uiState.update { it.copy(relatedVerses = toRelatedUi(refs, editionId, book)) }
            } catch (e: BibleDataException) {
                // The panel is a study aid: an unreadable xref asset degrades
                // to an empty panel instead of failing the reader.
                _uiState.update { it.copy(relatedVerses = emptyList()) }
            }
        }
    }

    /**
     * Loads parallel passages for a SECTION (S1-10): the cross-references
     * outgoing from the heading's verse span, deduplicated by target and
     * ranked by votes. The span is the heading's verse through the next
     * heading's verse minus one (chapter end for the last heading); a
     * heading mark of 0 clamps to the first verse. Same empty/loading
     * semantics as [loadRelated].
     */
    fun loadParallel(heading: Heading) {
        val state = _uiState.value
        val book = state.book ?: return
        val chapter = state.chapter ?: return
        val editionId = state.editionId.ifBlank { effectiveEdition("") }
        val span = sectionVerseSpan(state, heading)
        if (span == null) {
            // A section without verses shows the empty panel rather than
            // spinning forever (the screen opens the sheet unconditionally).
            _uiState.update {
                it.copy(parallelHeadingId = heading.id, parallelVerses = emptyList())
            }
            return
        }
        // Cancel first so an already-completed query cannot re-land after
        // the reset.
        parallelJob?.cancel()
        _uiState.update {
            it.copy(parallelHeadingId = heading.id, parallelVerses = null)
        }
        parallelJob = viewModelScope.launch {
            try {
                val refs = crossReferences.refsFromRange(
                    bookId = book.id,
                    chapterPosition = chapter.position,
                    verseStart = span.first,
                    verseEnd = span.last,
                    editionId = editionId
                )
                _uiState.update { it.copy(parallelVerses = toRelatedUi(refs, editionId, book)) }
            } catch (e: BibleDataException) {
                _uiState.update { it.copy(parallelVerses = emptyList()) }
            }
        }
    }

    /** The verse span of [heading]'s section within the loaded chapter. */
    private fun sectionVerseSpan(state: ReaderUiState, heading: Heading): IntRange? {
        val verses = state.verses
        if (verses.isEmpty()) return null
        val start = heading.beforeVerse.coerceIn(1, verses.last().verseEnd)
        val next = state.headings
            .filter { it.beforeVerse > heading.beforeVerse }
            .minByOrNull { it.beforeVerse }
        val end = next?.beforeVerse?.minus(1)
            ?.coerceAtMost(verses.last().verseEnd)
            ?.coerceAtLeast(start)
            ?: verses.last().verseEnd
        return start..end
    }

    /** Shared related/parallel row mapping: labels + testament flags. */
    private suspend fun toRelatedUi(
        refs: List<CrossReference>,
        editionId: String,
        book: BibleBook
    ): List<RelatedVerseUi> {
        val targetBookIds = refs.flatMap { it.segments }.map { it.bookId }.toSet()
        val names = bookNames.displayNames(targetBookIds, editionId)
        return refs.map { ref ->
            RelatedVerseUi(
                display = relatedLabel(ref, names),
                crossTestament = ref.segments.firstOrNull()?.let { segment ->
                    BibleCatalog.byId(segment.bookId, editionId)?.testament != book.testament
                } ?: false,
                reference = ref
            )
        }
    }

    /** "Isaiah 45:18-20", "Ephesians 4:32; 5:1" — segments joined in order. */
    private fun relatedLabel(ref: CrossReference, names: Map<String, String>): String =
        ref.segments.mapIndexed { index, segment ->
            val chapterNumber = ref.chapterNumbers.getOrNull(index) ?: segment.chapterPosition
            buildString {
                val name = names[segment.bookId] ?: segment.bookId
                append(name).append(' ').append(chapterNumber).append(':').append(segment.verseStart)
                if (segment.verseEnd > segment.verseStart) {
                    append('-').append(segment.verseEnd)
                }
            }
        }.joinToString("; ")

    /**
     * F-05: leave passage mode and show the whole chapter at the same
     * position. It deliberately goes through [load], so [retry] afterwards
     * replays the full chapter rather than the previous passage.
     */
    fun showFullChapter() {
        val bookId = this.bookId ?: return
        val position = _uiState.value.chapter?.position ?: return
        // Leave passage mode optimistically: the banner must not hover over
        // the reload spinner while the whole chapter is being fetched.
        _uiState.update { it.copy(passage = null, passageChapters = emptyList()) }
        load(bookId, position)
    }

    /** Dismisses the "verse not found" inline notice. */
    fun dismissTargetMissing() {
        _uiState.update { it.copy(targetMissing = false) }
    }

    /**
     * Reads [verseId] aloud (F2-11).
     *
     * The verse scrolls into view through the same one-shot target the reader
     * uses for navigation, so the reader always has a verse-level position
     * even when the engine cannot report `onRangeStart`. Whether anything is
     * actually spoken is decided by [ReaderSpeechController] from the loaded
     * edition's language: Romi Konkani never reaches the English voice (F2-12)
     * and produces the honest "no Konkani voice" notice instead.
     */
    fun readVerse(verseId: Long) {
        val verse = _uiState.value.findVerse(verseId) ?: return
        val languageTag = BibleEditions.byId(lastRequest?.editionId)?.languageTag.orEmpty()
        _uiState.update { it.copy(targetVerseId = verseId) }
        speech.speak(verseId = verseId, text = verse.plainText, languageTag = languageTag)
    }

    /** Pause while speaking, resume while paused; no-op otherwise. */
    fun toggleSpeechPause() {
        speech.togglePause()
    }

    /** Stop reading and hide the speech bar. */
    fun stopSpeech() {
        speech.stop()
    }

    /** Dismiss an "unavailable" notice (no Konkani voice, missing voice data…). */
    fun dismissSpeechIssue() {
        speech.dismissIssue()
    }

    /**
     * Keeps the reader's verse highlight in step with playback: the spoken
     * verse stays highlighted, and the highlight is released as soon as
     * playback ends or becomes unavailable.
     */
    private fun syncSpeechHighlight(playback: ReaderSpeechState) {
        val verseId = playback.verseId
        _uiState.update { state ->
            when {
                playback.isActive && verseId != null ->
                    if (state.highlightedVerseId == verseId) {
                        state
                    } else {
                        state.copy(highlightedVerseId = verseId)
                    }
                else -> state.copy(highlightedVerseId = null)
            }
        }
    }

    /** Resolves a verse id against the rendered verses, including passage chapters. */
    private fun ReaderUiState.findVerse(verseId: Long): Verse? =
        verses.firstOrNull { it.id == verseId }
            ?: passageChapters
                .asSequence()
                .flatMap { it.verses.asSequence() }
                .firstOrNull { it.id == verseId }

    private fun List<Verse>.targetFor(
        targetVerseId: Long?,
        targetVerseNumber: Int?
    ): Verse? = when {
        targetVerseId != null -> firstOrNull { it.id == targetVerseId }
        targetVerseNumber != null -> firstOrNull { verse ->
            verse.verseStart <= targetVerseNumber &&
                (verse.verseEnd ?: verse.verseStart) >= targetVerseNumber
        }
        else -> null
    }

    /**
     * Verses the reader renders. The WEBC edition keeps a handful of
     * note-only verses with no text (numbering placeholders from the
     * source); rendering them would show empty rows, so the reader skips
     * them everywhere a verse list is displayed, selected or spoken.
     */
    private fun List<Verse>.presentable(): List<Verse> = filter { it.html.isNotBlank() }

    /** Sequential previous chapter by position (stays inside the book). */
    fun previous() {
        val state = _uiState.value
        val current = state.chapter ?: return
        if (!state.canGoPrevious) return
        bookId?.let { load(it, current.position - 1) }
    }

    /** Sequential next chapter by position (stays inside the book). */
    fun next() {
        val state = _uiState.value
        val current = state.chapter ?: return
        if (!state.canGoNext) return
        bookId?.let { load(it, current.position + 1) }
    }

    /** Chapter selector: select a chapter by its source position. */
    fun selectChapter(position: Int) {
        bookId?.let { load(it, position) }
    }

    override fun onCleared() {
        // F2-11: the engine and the audio-focus request die with the screen.
        speech.shutdown()
        super.onCleared()
    }
}
