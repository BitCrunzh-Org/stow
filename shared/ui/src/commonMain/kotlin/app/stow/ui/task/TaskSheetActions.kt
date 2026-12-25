package app.stow.ui.task

import app.stow.ui.next.PostponeActions

/** What the task sheet's questions report (AC-37a). */
interface SheetQuestionActions {
    fun ask(question: SheetQuestion)

    fun confirmQuestion()

    fun closeQuestion()
}

/** What the task sheet, its Postpone sheet and its Undo bar report; [TaskSheetFlow] does the work. */
interface TaskSheetActions :
    PostponeActions,
    SheetQuestionActions,
    SubtaskActions {
    fun done()

    fun postpone()

    fun edit()

    fun history()

    fun close()

    fun undo()

    fun undoGone()
}
