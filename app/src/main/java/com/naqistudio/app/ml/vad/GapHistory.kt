package com.naqistudio.app.ml.vad

/**
 * Immutable Undo/Redo history stack for manual gap edits & edge trimming on the Waveform.
 */
class GapHistory(initial: List<KeepSegment>) {
    private val undoStack = ArrayDeque<List<KeepSegment>>()
    private val redoStack = ArrayDeque<List<KeepSegment>>()

    var current: List<KeepSegment> = initial
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun reset(segments: List<KeepSegment>) {
        undoStack.clear()
        redoStack.clear()
        current = segments
    }

    fun toggleSegmentAt(index: Int, gapAction: SegmentAction = SegmentAction.CUT): List<KeepSegment> {
        if (index !in current.indices) return current
        undoStack.addLast(current)
        redoStack.clear()
        val updated = current.toMutableList()
        val target = updated[index]
        val nextAction = if (target.action == SegmentAction.KEEP) gapAction else SegmentAction.KEEP
        updated[index] = target.copy(action = nextAction)
        current = updated
        return current
    }

    /** Adjusts the boundary between `index` and its neighbor while keeping timeline contiguous. */
    fun resizeSegmentEdge(
        index: Int,
        moveStart: Boolean,
        newMs: Long,
        minSegmentMs: Long = 120L,
        recordUndo: Boolean = true
    ): List<KeepSegment> {
        if (index !in current.indices) return current
        val updated = current.toMutableList()
        val target = updated[index]

        if (moveStart && index > 0) {
            val prev = updated[index - 1]
            val clamped = newMs.coerceIn(prev.startMs + minSegmentMs, target.endMs - minSegmentMs)
            if (clamped == target.startMs) return current
            if (recordUndo) { undoStack.addLast(current); redoStack.clear() }
            updated[index - 1] = prev.copy(endMs = clamped)
            updated[index] = target.copy(startMs = clamped)
        } else if (!moveStart && index < updated.lastIndex) {
            val next = updated[index + 1]
            val clamped = newMs.coerceIn(target.startMs + minSegmentMs, next.endMs - minSegmentMs)
            if (clamped == target.endMs) return current
            if (recordUndo) { undoStack.addLast(current); redoStack.clear() }
            updated[index] = target.copy(endMs = clamped)
            updated[index + 1] = next.copy(startMs = clamped)
        } else {
            return current
        }

        current = updated
        return current
    }

    fun undo(): List<KeepSegment> {
        if (undoStack.isEmpty()) return current
        redoStack.addLast(current)
        current = undoStack.removeLast()
        return current
    }

    fun redo(): List<KeepSegment> {
        if (redoStack.isEmpty()) return current
        undoStack.addLast(current)
        current = redoStack.removeLast()
        return current
    }
}
