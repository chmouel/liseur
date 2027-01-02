package com.chmouel.liseur.companion

import com.chmouel.liseur.audiobook.Timeline
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** How much a listening recap says of each part of the chapter, chosen as it is asked for. */
enum class RecapSize(internal val sentences: String, internal val characters: Int) {
    LONG("two or three sentences", 1_200),
    NORMAL("one or two sentences", 500),
    SHORT("one sentence", 250),
}

/** A partial chapter for the player only. It must never enter the store as a finished chapter. */
class ListeningRecap private constructor(val chapter: Int, private val parts: List<String>) {
    val size get() = parts.size

    internal suspend fun summarize(
        from: Int,
        chat: CompanionChat,
        size: RecapSize,
        instructions: String = "",
        aside: suspend (suspend () -> Unit) -> Unit,
        onPart: (String) -> Unit,
    ) {
        if (from >= parts.size) return
        aside {
            for (index in from.coerceAtLeast(0) until parts.size) {
                onPart(summarize(index, chat, size, instructions))
            }
        }
    }

    internal suspend fun summarize(index: Int, chat: CompanionChat, size: RecapSize, instructions: String = ""): String {
        val context = currentCoroutineContext()
        val user = CompanionPrompt.block("P1", ChapterRange(chapter, chapter), parts[index])
        return Recaps.ask(chat, Recaps.listeningSystem(size, instructions), user, allowed = { context.isActive }) {
            StorySummaries.summary(it, size.characters)
        }
    }

    companion object {
        internal suspend fun <P> speech(
            scope: AskingScope,
            limit: Int,
            passagesOf: suspend (Int) -> List<Passage<P>>,
        ): ListeningRecap? {
            if (scope.lo != scope.hi) return null
            val chapter = ChapterRange(scope.lo, scope.hi)
            val text = passagesOf(scope.lo).asSequence()
                .filter { it.range == chapter && Eligibility.allows(scope, it) }
                .joinToString("\n") { it.text }
            return ListeningRecap(scope.lo, PassageText.split(text, limit))
        }

        internal fun recording(timeline: Timeline, starts: List<Long>, time: Long, limit: Int): ListeningRecap {
            val chapter = starts.indexOfLast { it <= time }.coerceAtLeast(0)
            val start = starts.getOrNull(chapter) ?: 0L
            val heard = timeline.passages.asSequence()
                .dropWhile { it.finish <= start }
                .takeWhile { it.begin < time }
                .filter { Eligibility.allows(start, time, it) }
            val passages = if (timeline.embedded) heard.distinctBy { it.path to it.fragment } else heard
            val text = passages.joinToString("\n") { it.quote }
            return ListeningRecap(chapter, PassageText.split(text, limit))
        }
    }
}
