package hc.intellij

import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.refactoring.RefactoringActionHandler

// Extract/Introduce Variable -- a plain DOCUMENT text edit (same established pattern as
// `HCQuickFixes.kt`), not a real PSI-tree construction: replace the selected/caret expression's
// own occurrence with a new variable name, and insert `let <name> = <expr>;` right before the
// expression's own enclosing statement. Deliberately no in-place rename template for the new
// name (unlike a "real" IDE's usual immediate-inline-edit UX) -- the inserted name is a plain,
// fixed `extracted`, editable afterward via Rename (already real and working); this keeps the
// whole operation deterministic and directly testable, matching this plugin's own established
// preference for a document edit over anything requiring live UI interaction to verify.
class HCIntroduceVariableHandler : RefactoringActionHandler {
    override fun invoke(project: Project, editor: Editor, file: PsiFile, dataContext: DataContext) {
        val expr = findTargetExpression(editor, file) ?: return
        val stmt = findEnclosingStatement(expr) ?: return
        val document = editor.document
        val varName = "extracted"
        val exprText = expr.text
        val indent = leadingWhitespaceOf(document, stmt.textRange.startOffset)
        val stmtStart = stmt.textRange.startOffset
        val exprRange = expr.textRange

        WriteCommandAction.runWriteCommandAction(project, "Introduce Variable", null, {
            // Replace the (higher-offset) expression occurrence FIRST, then insert the
            // (lower-offset) declaration -- inserting first would shift `exprRange` out from
            // under itself.
            document.replaceString(exprRange.startOffset, exprRange.endOffset, varName)
            document.insertString(stmtStart, "let $varName = $exprText;\n$indent")
            PsiDocumentManager.getInstance(project).commitDocument(document)
        })

        editor.caretModel.moveToOffset(stmtStart + "let $varName = $exprText;\n$indent".length)
    }

    // Invoked from a non-editor context (e.g. a project-view selection) -- not meaningfully
    // supported here, since introducing a variable always needs an in-source expression/caret.
    override fun invoke(project: Project, elements: Array<out PsiElement>, dataContext: DataContext?) {}
}

// Which node is the expression to extract, and which statement to insert before, is decided in Hot Chocolate (`Handlers.hotc`).
//
// A real editor selection is honored EXACTLY (extended up to the smallest real expression node whose own range matches it, same as a real IDE's own "Introduce Variable"
// selection handling); with no selection, the expression directly at the caret is used instead.
private fun findTargetExpression(editor: Editor, file: PsiFile): PsiElement? {
    if (editor.selectionModel.hasSelection()) {
        val start = editor.selectionModel.selectionStart
        val end = editor.selectionModel.selectionEnd
        val el = file.findElementAt(start) ?: return null
        return HcHandlers.exprForSelection(el, start, end)
    }
    val el = file.findElementAt(editor.caretModel.offset)
        ?: file.findElementAt(editor.caretModel.offset - 1)
        ?: return null
    return HcHandlers.exprAtCaret(el)
}

// The nearest ancestor whose own direct PARENT is a `BLOCK` -- the real statement-level node to insert the new `let` declaration right before.
private fun findEnclosingStatement(expr: PsiElement): PsiElement? = HcHandlers.enclosingStatement(expr)

private fun leadingWhitespaceOf(document: Document, offset: Int): String {
    val lineStart = document.getLineStartOffset(document.getLineNumber(offset))
    return document.charsSequence.subSequence(lineStart, offset).takeWhile { it == ' ' || it == '\t' }.toString()
}
