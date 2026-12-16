package jsonkeys

import com.intellij.icons.AllIcons
import com.intellij.json.JsonLanguage
import com.intellij.json.psi.JsonProperty
import com.intellij.lang.Language
import com.intellij.navigation.ChooseByNameContributorEx
import com.intellij.navigation.GotoClassContributor
import com.intellij.navigation.ItemPresentation
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.FakePsiElement
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.Processor
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.FindSymbolParameters
import com.intellij.util.indexing.IdFilter

/** Feeds JSON keys to the Symbols tab; the IDE does the matching, by key name and by dotted path. */
class JsonKeyContributor : ChooseByNameContributorEx, GotoClassContributor {

    override fun processNames(processor: Processor<in String>, scope: GlobalSearchScope, filter: IdFilter?) {
        FileBasedIndex.getInstance().processAllKeys(JsonKeyIndex.NAME, processor, scope, filter)
    }

    override fun processElementsWithName(
        name: String,
        processor: Processor<in NavigationItem>,
        parameters: FindSymbolParameters,
    ) {
        // collected first: the processor may use other indexes, which is not allowed inside processValues
        val items = mutableListOf<JsonKeyItem>()
        FileBasedIndex.getInstance().processValues(JsonKeyIndex.NAME, name, null, { file, hits ->
            hits.mapTo(items) { JsonKeyItem(parameters.project, file, name, it) }
            true
        }, parameters.searchScope, parameters.idFilter)
        for (item in items) if (!processor.process(item)) return
    }

    override fun getQualifiedName(item: NavigationItem): String? = (item as? JsonKeyItem)?.hit?.path

    override fun getQualifiedNameSeparator() = "."
}

/**
 * A key found by the index. It is a PSI element in the JSON language so that the Symbols tab's
 * language filter recognises it and "Open in Find Tool Window" keeps it, while rows still show
 * the item's own path and line.
 */
data class JsonKeyItem(
    private val project: Project,
    private val file: VirtualFile,
    private val key: String,
    val hit: KeyHit,
) : FakePsiElement() {

    override fun getName() = key
    override fun getProject() = project
    override fun getLanguage(): Language = JsonLanguage.INSTANCE
    override fun getContainingFile(): PsiFile? = if (file.isValid) PsiManager.getInstance(project).findFile(file) else null
    override fun getParent(): PsiElement? = containingFile
    override fun isValid() = file.isValid
    override fun getTextOffset() = hit.offset

    // the key as written, quotes included; the Find tool window needs a range to show the line
    override fun getTextRange(): TextRange? =
        PsiTreeUtil.getParentOfType(containingFile?.findElementAt(hit.offset), JsonProperty::class.java, false)
            ?.nameElement?.textRange

    override fun getPresentation() = object : ItemPresentation {
        override fun getPresentableText() = hit.path
        override fun getLocationString() = "${relativePath()}:${hit.line}"
        override fun getIcon(unused: Boolean) = AllIcons.FileTypes.Json
    }

    override fun navigate(requestFocus: Boolean) = OpenFileDescriptor(project, file, hit.offset).navigate(requestFocus)
    override fun canNavigate() = file.isValid
    override fun canNavigateToSource() = canNavigate()

    private fun relativePath(): String =
        sequenceOf(project.guessProjectDir(), ProjectFileIndex.getInstance(project).getContentRootForFile(file))
            .filterNotNull()
            .firstNotNullOfOrNull { VfsUtilCore.getRelativePath(file, it) }
            ?: file.name
}
