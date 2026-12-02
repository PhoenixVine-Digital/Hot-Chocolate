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
// naturally excluded, but two top-level `fn`s that happened to share a name, if the checker even
// allowed that, would collide here).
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
        return Collector(editor, paramsByFn)
    }

    override fun createConfigurable(settings: NoSettings): ImmediateConfigurable = object : ImmediateConfigurable {
        override fun createComponent(listener: ChangeListener): JComponent = JPanel()
    }

    override val isVisibleInSettings: Boolean = true

    private class Collector(editor: Editor, private val paramsByFn: Map<String, List<String>>) : FactoryInlayHintsCollector(editor) {
        override fun collect(element: PsiElement, editor: Editor, sink: InlayHintsSink): Boolean {
            val callee = HcInlay.callee(element)
            if (callee.isEmpty()) return true
            val params = paramsByFn[callee] ?: return true
            HcInlay.argOffsets(element, params.size).forEachIndexed { index, offset ->
                sink.addInlineElement(offset, false, factory.smallText(params[index] + ":"), false)
            }
            return true
        }
    }
}
