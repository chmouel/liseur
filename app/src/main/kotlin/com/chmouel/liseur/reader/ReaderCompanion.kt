package com.chmouel.liseur.reader

import androidx.compose.runtime.Composable
import com.chmouel.liseur.companion.Candidate
import com.chmouel.liseur.companion.CompanionChoice
import com.chmouel.liseur.companion.CompanionPanel
import com.chmouel.liseur.companion.ListeningRecap
import com.chmouel.liseur.companion.RecapSize
import com.chmouel.liseur.companion.CodexViewModel
import com.chmouel.liseur.companion.NoteTarget
import com.chmouel.liseur.companion.AskingScope
import com.chmouel.liseur.companion.RecapNote
import com.chmouel.liseur.companion.SavedRecap
import com.chmouel.liseur.companion.StoryActions
import com.chmouel.liseur.companion.StoryView
import kotlinx.coroutines.flow.StateFlow
import org.readium.r2.shared.publication.Locator

/**
 * What the reader needs to ask about a character and show its sources:
 * Codex, whose character pages show the lookups' profiles, and the peek
 * at a source from the reader's own view model, which keeps the asking
 * place saved meanwhile.
 */
class ReaderCompanion(
    val codex: CodexViewModel,
    val panel: StateFlow<CompanionPanel<Locator>?>,
    val peek: StateFlow<SourcePeek?>,
    /** Asks about a selection; [NoteTarget] is the passage selected and its mark, where a saved answer goes, or null for the book. */
    val open: (selection: String, place: Locator, translated: Boolean, note: NoteTarget<Locator>?) -> Unit,
    /** Saves a companion answer as a note: on the selected passage, or on the book without a target. */
    val saveNote: (text: String, target: NoteTarget<Locator>?) -> Unit,
    /** Asks about a name on a character page, in the chapters Codex froze; [NoteTarget] is the selection the page was opened from. */
    val ask: (name: String, scope: AskingScope?, note: NoteTarget<Locator>?) -> Unit,
    /** What [recaps] already say of a name, or of a pair, before a scope; writes and sends nothing. */
    val notes: suspend (name: String, other: String?, scope: AskingScope, saved: List<SavedRecap>) -> List<RecapNote<Locator>>,
    /** For the pairs on the relationships map, what [recaps] last say links each; writes and sends nothing. */
    val pairNotes: suspend (pairs: List<Pair<String, String>>, scope: AskingScope, saved: List<SavedRecap>) -> Map<Pair<String, String>, RecapNote<Locator>>,
    val retry: () -> Unit,
    val cancel: () -> Unit,
    val choose: (Candidate<Locator>) -> Unit,
    val close: () -> Unit,
    /** Codex's Story tab: whether it is there, what it shows while on screen, and what it can do. */
    val storyAvailable: StateFlow<Boolean>,
    val choice: StateFlow<CompanionChoice?>,
    val spokenChapter: suspend (Locator, Int) -> ListeningRecap?,
    val recap: suspend (CompanionChoice, ListeningRecap, Int, RecapSize, (String) -> Unit) -> Unit,
    /** This book's saved recaps as they change; what recap notes are read again on. */
    val recaps: StateFlow<List<SavedRecap>>,
    val story: StateFlow<StoryView?>,
    val showStory: (AskingScope) -> Unit,
    val hideStory: () -> Unit,
    val storyActions: StoryActions,
    /** Starts a peek, or restarts one under way; the place asked from and whether it is new. */
    val startPeek: (bookmark: SourcePeek.BookmarkVisit?, origin: Locator?) -> Pair<Locator, Boolean>?,
    val onUserTurn: () -> Unit,
    val onUserMovementConfirmed: () -> Unit,
    val endPeek: () -> Unit,
    val returnFromPeek: () -> Pair<Locator, Int>?,
    val returnAccepted: (Int) -> Unit,
    val returnArrived: (Int) -> Unit,
    val returnFailed: (Int) -> Unit,
    val showsPlace: (place: Locator, here: Locator) -> Boolean,
    val showsSameOccurrence: (place: Locator, here: Locator) -> Boolean,
    /** Whether this book is recapped in the background; null while the companion is not set up. */
    val recapsHere: StateFlow<Boolean?>,
    val setRecapsHere: (Boolean) -> Unit,
    /** The reading companion's settings, opened in place over the book. */
    val settings: @Composable (onBack: () -> Unit) -> Unit,
)
