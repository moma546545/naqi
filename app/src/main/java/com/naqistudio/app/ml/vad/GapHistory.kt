package com.naqistudio.app.ml.vad

/**
 * Immutable Undo/Redo history stack for manual gap edits on the interactive Waveform.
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
