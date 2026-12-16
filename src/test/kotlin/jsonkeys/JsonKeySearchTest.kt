package jsonkeys

import com.intellij.ide.actions.searcheverywhere.PSIPresentationBgRendererWrapper
import com.intellij.ide.actions.searcheverywhere.SEResultsEqualityProvider.SEEqualElementsActionType.DoNothing
import com.intellij.ide.actions.searcheverywhere.SearchEverywhereFoundElementInfo
import com.intellij.ide.actions.searcheverywhere.SymbolSearchEverywhereContributor
import com.intellij.ide.actions.searcheverywhere.TrivialElementsEqualityProvider
import com.intellij.ide.util.gotoByName.ChooseByNameModelEx
import com.intellij.ide.util.gotoByName.LanguageRef
import com.intellij.json.JsonLanguage
import com.intellij.openapi.fileTypes.PlainTextLanguage
import com.intellij.psi.codeStyle.NameUtil
import com.intellij.usageView.UsageInfo
import com.intellij.util.text.matching.MatchingMode
import com.intellij.ide.util.gotoByName.ChooseByNameViewModel
import com.intellij.ide.util.gotoByName.DefaultChooseByNameItemProvider
import com.intellij.ide.util.gotoByName.GotoSymbolModel2
import com.intellij.navigation.NavigationItem
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.indexing.FindSymbolParameters

/** Searches through the IDE's own Go to Symbol model, the one behind the Symbols tab. */
class JsonKeySearchTest : BasePlatformTestCase() {

    fun testPartOfNameFindsKeyWithPosition() {
        val text = "{\n  \"customer\": {\n    \"customerName\": \"A\"\n  }\n}"
        myFixture.addFileToProject("payment.json", text)
        val item = search("custNa").single()
        assertEquals("customer.customerName", item.hit.path)
        assertEquals(text.indexOf("\"customerName\""), item.hit.offset)
        assertEquals(3, item.hit.line)
        assertEquals("payment.json:3", item.presentation.locationString)
    }

    fun testNavigatesToKey() {
        myFixture.addFileToProject("nav.json", "{\n  \"a\": 1,\n  \"targetKey\": 2\n}")
        search("targetKey").single().navigate(true)
        val editor = FileEditorManager.getInstance(project).selectedTextEditor!!
        assertEquals(2, editor.caretModel.logicalPosition.line)
    }

    fun testDottedPathFindsOnlyThatPath() {
        myFixture.addFileToProject(
            "addr.json",
            """{"customer": {"address": {"city": "X"}}, "office": {"address": {"city": "Y"}}}""",
        )
        assertEquals(listOf("customer.address.city"), paths("customer.address.city"))
        assertEquals(setOf("customer.address.city", "office.address.city"), paths("city").toSet())
        // straight from the contributor, where search()'s de-duplication cannot hide a repeat
        val raw = mutableListOf<NavigationItem>()
        JsonKeyContributor().processElementsWithName("city", raw::add, FindSymbolParameters.simple(project, false))
        assertSize(2, raw)
    }

    fun testArrayGivesOneResultPerPath() {
        myFixture.addFileToProject(
            "list.json",
            """{"data": [{"customerName": "A"}, {"customerName": "B"}, {"customerName": "C"}]}""",
        )
        assertEquals(listOf("data[].customerName"), paths("customerName"))
        assertEquals(listOf("data[].customerName"), paths("data.customerName"))
    }

    fun testRootAndNestedArrays() {
        myFixture.addFileToProject("root.json", """[{"rows": [[{"cellValue": 1}]]}]""")
        assertEquals(listOf("[].rows[][].cellValue"), paths("cellValue"))
        assertEquals(listOf("[].rows[][].cellValue"), paths("rows.cellValue"))
    }

    fun testDottedKeyDoesNotHideNestedKey() {
        myFixture.addFileToProject("mixed.json", """{"user.email": "x", "user": {"email": "y"}}""")
        val names = mutableListOf<NavigationItem>()
        JsonKeyContributor().processElementsWithName("email", names::add, FindSymbolParameters.simple(project, false))
        assertEquals(listOf("user.email"), names.map { (it as JsonKeyItem).hit.path })
    }

    fun testPathAsShownIsSearchable() {
        myFixture.addFileToProject("shown.json", """{"data": [{"shownKey": 1}]}""")
        assertEquals(listOf("data[].shownKey"), paths("data[].shownKey"))
    }

    fun testBrokenJsonKeepsEarlierKeys() {
        myFixture.addFileToProject("broken.json", """{"goodKey": 1, "bad": {"x": """)
        assertEquals(listOf("goodKey"), paths("goodKey"))
    }

    fun testPackageLockIsSkipped() {
        myFixture.addFileToProject("package-lock.json", """{"lockfileVersion": 3}""")
        assertEmpty(paths("lockfileVersion"))
    }

    fun testEditedKeyIsReindexed() {
        val file = myFixture.addFileToProject("edit.json", """{"oldKey": 1}""")
        assertEquals(listOf("oldKey"), paths("oldKey"))
        myFixture.saveText(file.virtualFile, """{"newKey": 1}""")
        assertEmpty(paths("oldKey"))
        assertEquals(listOf("newKey"), paths("newKey"))
    }

    /** The Symbols tab's contributor, wrapped the way Search Everywhere wraps it before drawing rows. */
    fun testSymbolsTabShowsPathAndLocationOnce() {
        myFixture.addFileToProject("tab.json", "{\n  \"outer\": {\n    \"innerKey\": 1\n  }\n}")
        val event = TestActionEvent.createTestEvent(SimpleDataContext.getProjectContext(project))
        val tab = PSIPresentationBgRendererWrapper.wrapIfNecessary(SymbolSearchEverywhereContributor(event))
        Disposer.register(testRootDisposable, tab)
        val rows = tab.search("outer.innerKey", EmptyProgressIndicator())
            .filterIsInstance<PSIPresentationBgRendererWrapper.ItemWithPresentation<*>>()
            .filter { it.item is JsonKeyItem }
        // file and line sit beside the path, the way a Java symbol shows its package; the module goes to the right
        val shown = rows.map { it.presentation.presentableText to it.presentation.containerText }
        assertEquals(setOf("outer.innerKey" to "tab.json:3"), shown.toSet())

        val found = rows.map { SearchEverywhereFoundElementInfo(it, 0, tab) }
        for (repeat in found.drop(1)) {
            assertFalse(TrivialElementsEqualityProvider().compareItems(repeat, found.take(1)) is DoNothing)
        }
    }

    fun testLanguageFilterHidesKeysWhenJsonIsUnticked() {
        myFixture.addFileToProject("filter.json", """{"filterKey": 1}""")
        assertEquals(listOf("filterKey"), paths("filterKey", LanguageRef.forLanguage(JsonLanguage.INSTANCE)))
        assertEmpty(paths("filterKey", LanguageRef.forLanguage(PlainTextLanguage.INSTANCE)))
    }

    fun testFindToolWindowKeepsKeyAndItsLine() {
        val text = "{\n  \"a\": 1,\n  \"findKey\": 2\n}"
        myFixture.addFileToProject("find.json", text)
        val row = symbolsTabRows("findKey").single()
        val usage = UsageInfo(PSIPresentationBgRendererWrapper.toPsi(row)!!)
        assertEquals("find.json", usage.virtualFile!!.name)
        assertEquals(text.indexOf("\"findKey\""), usage.navigationRange!!.startOffset)
    }

    /** Search Everywhere highlights matcher.matchingFragments(row text), the matcher built from "*" + typed text. */
    fun testRowHighlightsTypedText() {
        myFixture.addFileToProject("hl.json", """{"outer": {"innerKey": 1}, "list": [{"customerName": 1}]}""")
        assertEquals(listOf("innerKey"), highlighted("innerKey"))
        assertEquals(listOf("custom", "Na"), highlighted("customNa"))
    }

    private fun highlighted(pattern: String): List<String> {
        val text = symbolsTabRows(pattern).single().presentation.presentableText
        val matcher = NameUtil.buildMatcherWithFallback("*$pattern", "*$pattern", MatchingMode.IGNORE_CASE)
        return matcher.match(text)!!.map { text.substring(it.startOffset, it.endOffset) }
    }

    private fun symbolsTabRows(pattern: String): List<PSIPresentationBgRendererWrapper.ItemWithPresentation<*>> {
        val event = TestActionEvent.createTestEvent(SimpleDataContext.getProjectContext(project))
        val tab = PSIPresentationBgRendererWrapper.wrapIfNecessary(SymbolSearchEverywhereContributor(event))
        Disposer.register(testRootDisposable, tab)
        return tab.search(pattern, EmptyProgressIndicator())
            .filterIsInstance<PSIPresentationBgRendererWrapper.ItemWithPresentation<*>>()
            .filter { it.item is JsonKeyItem }
            .distinctBy { it.item }
    }

    private fun paths(pattern: String, language: LanguageRef? = null) = search(pattern, language).map { it.hit.path }

    private fun search(pattern: String, language: LanguageRef? = null): List<JsonKeyItem> {
        val model = GotoSymbolModel2(project, testRootDisposable)
        // the filter in the Symbols tab: only the ticked language is shown
        if (language != null) model.setFilterItems(listOf(language))
        val view = object : ChooseByNameViewModel {
            override fun getProject(): Project = this@JsonKeySearchTest.project
            override fun getModel(): ChooseByNameModelEx = model
            override fun isSearchInAnyPlace() = model.useMiddleMatching()
            override fun transformPattern(pattern: String) = pattern
            override fun canShowListForEmptyPattern() = false
            override fun getMaximumListSizeLimit() = 0
        }
        // a set: for dotted patterns the IDE's provider reports an item twice, and Search Everywhere drops equal items
        val found = linkedSetOf<JsonKeyItem>()
        DefaultChooseByNameItemProvider(null).filterElements(view, pattern, false, EmptyProgressIndicator()) {
            if (it is JsonKeyItem) found += it
            true
        }
        return found.toList()
    }
}
