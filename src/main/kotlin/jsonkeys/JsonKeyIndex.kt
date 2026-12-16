package jsonkeys

import com.intellij.json.JsonFileType
import com.intellij.json.psi.JsonArray
import com.intellij.json.psi.JsonProperty
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.SyntaxTraverser
import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.DefaultFileTypeSpecificInputFilter
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.FileBasedIndexExtension
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.ID
import com.intellij.util.io.DataExternalizer
import com.intellij.util.io.DataInputOutputUtil
import com.intellij.util.io.EnumeratorStringDescriptor
import com.intellij.util.io.IOUtil
import java.io.DataInput
import java.io.DataOutput

/** Where a key first occurs in a file. [path] looks like `data[].customerName`, [line] is 1-based. */
data class KeyHit(val path: String, val offset: Int, val line: Int)

/** Key name -> its distinct paths in a file. A path repeated by array elements is stored once. */
class JsonKeyIndex : FileBasedIndexExtension<String, List<KeyHit>>() {

    override fun getName() = NAME
    override fun getVersion() = 2 // bump whenever the indexer or the stored format changes
    override fun dependsOnFileContent() = true
    override fun getKeyDescriptor(): EnumeratorStringDescriptor = EnumeratorStringDescriptor.INSTANCE
    override fun getValueExternalizer(): DataExternalizer<List<KeyHit>> = HitsExternalizer

    override fun getInputFilter(): FileBasedIndex.InputFilter =
        object : DefaultFileTypeSpecificInputFilter(JsonFileType.INSTANCE) {
            // its keys are package names by the thousand, which would bury real results
            override fun acceptInput(file: VirtualFile) = file.name != "package-lock.json"
        }

    override fun getIndexer() = DataIndexer<String, List<KeyHit>, FileContent> { input ->
        val text = input.contentAsText
        val seen = HashSet<Pair<String, String>>()
        val result = HashMap<String, MutableList<KeyHit>>()
        var line = 1
        var counted = 0
        // pre-order, so offsets only grow and newlines are counted once
        for (property in SyntaxTraverser.psiTraverser(input.psiFile).filter(JsonProperty::class.java)) {
            val path = pathOf(property)
            // by name too: the key "a.b" and the key b inside a share a path
            if (property.name.isEmpty() || !seen.add(property.name to path)) continue
            val offset = property.textRange.startOffset
            while (counted < offset) if (text[counted++] == '\n') line++
            result.getOrPut(property.name) { mutableListOf() } += KeyHit(path, offset, line)
        }
        result
    }

    private fun pathOf(property: JsonProperty): String {
        val parts = ArrayDeque<String>()
        var element: PsiElement? = property
        while (element != null) {
            val part = if (element is JsonProperty) element.name else if (element is JsonArray) "[]" else null
            if (part != null) {
                if (parts.isNotEmpty() && parts.first() != "[]") parts.addFirst(".")
                parts.addFirst(part)
            }
            element = element.parent
        }
        return parts.joinToString("")
    }

    private object HitsExternalizer : DataExternalizer<List<KeyHit>> {
        override fun save(out: DataOutput, value: List<KeyHit>) =
            DataInputOutputUtil.writeSeq(out, value) {
                IOUtil.writeUTF(out, it.path)
                DataInputOutputUtil.writeINT(out, it.offset)
                DataInputOutputUtil.writeINT(out, it.line)
            }

        override fun read(input: DataInput): List<KeyHit> =
            DataInputOutputUtil.readSeq(input) {
                KeyHit(IOUtil.readUTF(input), DataInputOutputUtil.readINT(input), DataInputOutputUtil.readINT(input))
            }
    }

    companion object {
        val NAME: ID<String, List<KeyHit>> = ID.create("jsonkeys.JsonKeyIndex")
    }
}
