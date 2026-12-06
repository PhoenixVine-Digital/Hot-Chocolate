package hc.intellij

import com.intellij.application.options.IndentOptionsEditor
import com.intellij.lang.Language
import com.intellij.psi.codeStyle.CommonCodeStyleSettings
import com.intellij.psi.codeStyle.LanguageCodeStyleSettingsProvider

// Settings > Editor > Code Style > HotChocolate: the indent size, tab size and "use tab character" options. The formatter's block
// indent (`Indent.getNormalIndent()`) already follows them, so this page is all that was missing for them to be changeable.
class HCCodeStyleSettingsProvider : LanguageCodeStyleSettingsProvider() {
    override fun getLanguage(): Language = HCLanguage

    override fun customizeDefaults(commonSettings: CommonCodeStyleSettings, indentOptions: CommonCodeStyleSettings.IndentOptions) {
        indentOptions.INDENT_SIZE = 4
        indentOptions.TAB_SIZE = 4
        indentOptions.USE_TAB_CHARACTER = false
    }

    override fun customizeSettings(consumer: com.intellij.psi.codeStyle.CodeStyleSettingsCustomizable, settingsType: SettingsType) {
        if (settingsType == SettingsType.INDENT_SETTINGS) {
            consumer.showStandardOptions("INDENT_SIZE", "TAB_SIZE", "USE_TAB_CHARACTER")
        }
    }

    override fun getIndentOptionsEditor(): IndentOptionsEditor = IndentOptionsEditor(this)

    override fun getCodeSample(settingsType: SettingsType): String = """
        /// Adds two numbers.
        fn add(a: Int, b: Int) -> Int {
            if a > b {
                return a + b;
            }
            return b + a;
        }

        struct Point { x: Int, y: Int }
    """.trimIndent()
}
