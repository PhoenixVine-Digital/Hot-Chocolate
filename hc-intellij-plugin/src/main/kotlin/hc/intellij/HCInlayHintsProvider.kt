package hc.intellij

import com.intellij.codeInsight.hints.ChangeListener
import com.intellij.codeInsight.hints.FactoryInlayHintsCollector
import com.intellij.codeInsight.hints.ImmediateConfigurable
import com.intellij.codeInsight.hints.InlayHintsCollector
import com.intellij.codeInsight.hints.InlayHintsProvider
import com.intellij.codeInsight.hints.InlayHintsSink
import com.intellij.codeInsight.hints.NoSettings
import com.intellij.codeInsight.hints.SettingsKey
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import javax.swing.JComponent
import javax.swing.JPanel

// Argument-name inlay hints at call sites (`greet(/* name: */ "world")`). Where the hints go and what they say is worked out in Hot Chocolate (`src/main/hotc/InlayHints.hotc`,
// asked through `HcInlay`); this file is the editor side. Declared signatures still come from a whole-file scan rather than real symbol resolution -- a real, disclosed limitation: this fires for ANY `fn` in the file by this
// exact name, with no receiver-aware overload resolution (a struct's own `impl` method called via
// `recv.method(...)` isn't even a `CALL_EXPR` at all -- see `METHOD_CALL_EXPR` -- so it's
// naturally excluded). A name declared more than once in the file is overloaded: its hints come from the declaration the call
// resolves to.
@Suppress("UnstableApiUsage")
class HCInlayHintsProvider : InlayHintsProvider<NoSettings> {
    override val key: SettingsKey<NoSettings> = SettingsKey("hc.parameter.hints")
    override val name: String = "Parameter hints"
    override val previewText: String = "fn greet(name: String) {\n}\n\ngreet(\"world\")"

    override fun createSettings(): NoSettings = NoSettings()

    override fun getCollectorFor(file: PsiFile, editor: Editor, settings: NoSettings, sink: InlayHintsSink): InlayHintsCollector? {
        if (file.language != HCLanguage) return null
        val paramsByFn = HcInlay.signatures(file.text)
        if (paramsByFn.isEmpty()) return null
        return Collector(editor, paramsByFn, HcInlay.overloaded(file.text))
    }

    override fun createConfigurable(settings: NoSettings): ImmediateConfigurable = object : ImmediateConfigurable {
        override fun createComponent(listener: ChangeListener): JComponent = JPanel()
    }

    override val isVisibleInSettings: Boolean = true

    private class Collector(editor: Editor, private val paramsByFn: Map<String, List<String>>, private val overloaded: Set<String>) :
        FactoryInlayHintsCollector(editor) {
        // an overloaded name: the parameters of the one the call resolves to, and no hints when it is undecided
        private fun paramsOfChosen(call: PsiElement): List<String>? {
            val target = call.firstChild?.references?.firstNotNullOfOrNull { it.resolve() } ?: return null
            val decl = target.parent?.takeIf { it.node?.elementType == HCElementTypes.FN_DECL } ?: return null
            return HcEditorAids.paramTexts(decl).map { it.substringBefore(":") }
        }

        override fun collect(element: PsiElement, editor: Editor, sink: InlayHintsSink): Boolean {
            val callee = HcInlay.callee(element)
            if (callee.isEmpty()) return true
            val params = (if (callee in overloaded) paramsOfChosen(element) else paramsByFn[callee]) ?: return true
            HcInlay.argOffsets(element, params.size).forEachIndexed { index, offset ->
                sink.addInlineElement(offset, false, factory.smallText(params[index] + ":"), false)
            }
            return true
        }
    }
}
