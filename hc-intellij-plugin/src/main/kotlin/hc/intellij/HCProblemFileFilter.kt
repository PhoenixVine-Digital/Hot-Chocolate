package hc.intellij

import com.intellij.openapi.util.Condition
import com.intellij.openapi.vfs.VirtualFile

// IntelliJ only treats a file as a "problem file" (red in the project tree, listed under Problems) when some filter
// accepts its type. The compiler-backed annotator flags sibling files that have errors (see
// `HcFrontEndHost.markProblems`), so Hot Chocolate files have to opt in.
class HCProblemFileFilter : Condition<VirtualFile> {
    override fun value(file: VirtualFile): Boolean = file.fileType == HCFileType
}
