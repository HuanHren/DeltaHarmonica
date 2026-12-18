package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.message.*
import com.huanhren.deltaharmonica.online.OnlineLibraryException
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class BusinessMessagesTest {
    @Test fun errorsDoNotDependOnTheLanguageOfExceptionText() {
        for (text in listOf("保存失败", "permission denied", "irrelevant")) {
            val e = OnlineLibraryException(OnlineLibraryException.Kind.REFUSED, text)
            assertEquals(MessageCode.ONLINE_ERROR_REFUSED, e.asAppError().code)
            assertEquals(MessageCode.IO_PROBLEM, java.io.IOException(text).asAppError().code)
        }
        val reason = failure(MessageCode.SCORE_UNMAPPED, 7)
        val result = AppError.Context(MessageCode.PLAYER_ERROR_PREFLIGHT, reason)
        assertEquals(listOf(7), result.cause.arguments)
    }

    @Test fun bothLocalesDefineEveryBusinessMessageWithMatchingArguments() {
        val root = File("src/main/res")
        val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        fun messages(directory: String): Map<String, List<String>> = buildMap {
            root.resolve(directory).listFiles().orEmpty().filter { it.extension == "xml" }.forEach { file ->
                val nodes = builder.parse(file).documentElement.childNodes
                for (index in 0 until nodes.length) {
                    val node = nodes.item(index) as? Element ?: continue
                    val name = node.getAttribute("name")
                    when (node.tagName) {
                        "string" -> put(name, listOf(node.textContent))
                        "plurals" -> {
                            val items = node.getElementsByTagName("item")
                            val forms = (0 until items.length).map { items.item(it) as Element }
                            if (directory == "values-en" && name in MessageCode.entries.map { it.name.lowercase() }) {
                                assertTrue(name, forms.map { it.getAttribute("quantity") }.containsAll(listOf("one", "other")))
                            }
                            put(name, forms.map { it.textContent })
                        }
                    }
                }
            }
        }
        val zh = messages("values")
        val en = messages("values-en")
        val placeholders = Regex("%[0-9]+[$][dsf]")
        for (code in MessageCode.entries) {
            val name = code.name.lowercase()
            val forms = zh.getValue(name) + en.getValue(name)
            assertEquals(name, 1, forms.map { text -> placeholders.findAll(text).map { it.value }.toSet() }.distinct().size)
        }
    }
}
