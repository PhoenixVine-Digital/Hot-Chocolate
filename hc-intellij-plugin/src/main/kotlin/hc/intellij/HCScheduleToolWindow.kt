package hc.intellij

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.psi.PsiFile
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.content.ContentFactory
import java.awt.Font

// The ECS schedule of the open program (the report `--explain-schedule` prints): which systems run in which order and which run in parallel.
// The compiler computes it while it checks, so showing it needs no build (`EcsSchedule.hotc` runs the analysis and returns the text).
object HcSchedule {
    private val FN: java.lang.reflect.Method by lazy {
        Class.forName("hc.intellij.front.HcFrontEnd").getMethod("es_schedule", Array<String>::class.java)
    }

    fun compute(file: PsiFile): String {
        val text = try {
            FN.invoke(null, HcFrontEndHost.sources(file)) as String
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
        return if (text.isEmpty()) "This program declares no `system`s." else text
    }
}

class HCScheduleToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val area = JBTextArea("Open a .hotc file and run Tools > Show ECS Schedule.").apply {
            isEditable = false
            font = Font(Font.MONOSPACED, Font.PLAIN, 13)
        }
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JBScrollPane(area), "", false))
        areas[project] = area
    }

    companion object {
        val areas = java.util.concurrent.ConcurrentHashMap<Project, JBTextArea>()
        const val ID = "HC Schedule"
    }
}

class HCShowScheduleAction : AnAction("Show ECS Schedule"), DumbAware {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(CommonDataKeys.PSI_FILE)?.language == HCLanguage
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.PSI_FILE) ?: return
        val text = HcSchedule.compute(file)
        val tw = ToolWindowManager.getInstance(project).getToolWindow(HCScheduleToolWindowFactory.ID) ?: return
        tw.show {
            HCScheduleToolWindowFactory.areas[project]?.text = text
        }
    }
}
